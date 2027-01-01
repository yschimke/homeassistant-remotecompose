//! The heap: internal memory, then PSRAM. Which of them an allocation gets depends on the core, and
//! on what it is for. The rules are `terrazzo-wall-memory`'s.
//!
//! The first core runs the radio. Its driver keeps locks in ordinary allocations, which PSRAM may
//! not be fit for: ESP-IDF doesn't use the processor's compare-and-swap there. So that core gets
//! internal memory for as long as there is any. Only something large gets PSRAM, such as an update
//! being unpacked, or an answer. The driver's own buffers don't come through here: it asks the heap
//! for internal memory itself. TLS has none of those locks, and gets PSRAM only.
//!
//! The second core draws, and designs would fill internal memory. So it gets PSRAM, which takes
//! longer to draw from. Once the radio is up, it gets internal memory too, down to a reserve.
//!
//! What belongs to a home gets PSRAM on either core: see [`as_home`]. On the first one it is
//! allocated between the radio's own, by a thread that the radio's may interrupt.
//!
//! `census.rs` counts what is in use, whoever asked for it.
#![expect(unsafe_code, reason = "an allocator can't be written without")]
use core::alloc::{GlobalAlloc, Layout};
use core::arch::asm;
use core::ffi::c_void;
use core::future::poll_fn;
use core::pin::pin;

use esp_alloc::export::enumset::EnumSet;
use esp_alloc::{EspHeap, HEAP, HeapRegion, MemoryCapability};
use esp_hal::peripherals::PSRAM;
use esp_hal::psram::{Psram, PsramConfig, PsramMode, SpiRamFreq};
use esp_hal::system::Cpu;
use mbedtls_rs::sys::mbedtls_platform_set_calloc_free;
use portable_atomic::{AtomicBool, AtomicUsize, Ordering::Relaxed};
use terrazzo_wall_memory::{Asker, Internal};

use crate::census;

/// Where the stack was when each core began with something for the home, or 0.
static HOME_FROM: [AtomicUsize; 2] = [const { AtomicUsize::new(0) }; 2];
static IS_SHARED: AtomicBool = AtomicBool::new(false);

/// Lets drawing have internal memory too.
pub(crate) fn share() {
    IS_SHARED.store(true, Relaxed);
}

/// Whether the radio is up, so that it has what it starts with.
pub(crate) fn is_shared() -> bool {
    IS_SHARED.load(Relaxed)
}

/// How much internal memory is free.
pub(crate) fn free() -> usize {
    HEAP.free_caps(MemoryCapability::Internal.into())
}

/// How much PSRAM is free.
pub(crate) fn free_psram() -> usize {
    HEAP.free_caps(MemoryCapability::External.into())
}

/// Whether so much of it is.
pub(crate) fn has_psram(bytes: usize) -> bool {
    free_psram() >= bytes
}

/// Takes internal memory for good, in pieces of what a frame that waits takes, until only
/// `BENCH_LEAVES` bytes are left. The radio has about as much of it when it's up.
#[cfg(feature = "bench-at-start")]
pub(crate) fn crowd() {
    let leaves = option_env!("BENCH_LEAVES").and_then(|bytes| bytes.parse().ok());
    let Ok(layout) = Layout::from_size_align(1704, 4) else {
        return;
    };
    while leaves.is_some_and(|leaves: usize| free() > leaves) {
        // SAFETY: the layout has a size.
        if unsafe { HEAP.alloc_caps(MemoryCapability::Internal.into(), layout) }.is_null() {
            return;
        }
    }
}

/// Does something for the home: what it allocates meanwhile gets PSRAM.
pub(crate) fn home<T>(work: impl FnOnce() -> T) -> T {
    let Some(from) = HOME_FROM.get(Cpu::current() as usize) else {
        return work();
    };
    let before = from.swap(stack_pointer(), Relaxed);
    let done = work();
    from.store(before, Relaxed);
    done
}

/// The same for a task, or a part of one.
pub(crate) async fn as_home<F: Future>(work: F) -> F::Output {
    let mut work = pin!(work);
    poll_fn(|context| home(|| work.as_mut().poll(context))).await
}

/// Who asks for memory now.
fn asker() -> Asker {
    let core = Cpu::current();
    let from = HOME_FROM.get(core as usize).map_or(0, |f| f.load(Relaxed));
    match core {
        // The radio's threads and interrupts come in between. A thread of its own has its stack in
        // the heap, and an interrupt says so in the processor's state.
        Cpu::ProCpu if from > 0 && is_main_thread(from) && !is_interrupt() => Asker::Home,
        Cpu::ProCpu => Asker::System,
        Cpu::AppCpu if from > 0 => Asker::Home,
        Cpu::AppCpu => Asker::Drawing,
    }
}

/// Whether this runs on the main stack, in what was called from `from`.
fn is_main_thread(from: usize) -> bool {
    unsafe extern "C" {
        /// The main stack's lowest address, from the linker.
        static _stack_end_cpu0: u32;
    }
    let lowest = &raw const _stack_end_cpu0 as usize;
    (lowest..=from).contains(&stack_pointer())
}

#[inline(always)]
fn stack_pointer() -> usize {
    let pointer: usize;
    // SAFETY: it only reads a register.
    unsafe { asm!("mov {0}, a1", out(reg) pointer, options(nomem, nostack, preserves_flags)) };
    pointer
}

/// Whether interrupts are held off, as they are in one. So they are in a critical section too: what
/// little is allocated there goes where the radio's does.
fn is_interrupt() -> bool {
    let state: usize;
    // SAFETY: it only reads a register.
    unsafe { asm!("rsr.ps {0}", out(reg) state, options(nomem, nostack, preserves_flags)) };
    const LEVEL: usize = 0xF;
    const IS_EXCEPTION: usize = 0x10;
    state & (LEVEL | IS_EXCEPTION) != 0
}

#[global_allocator]
static BY_CORE: ByCore = ByCore;

/// Not inlined: in every place that allocates, it takes 180 KB of flash.
struct ByCore;

// SAFETY: it only passes on to the heap, which is an allocator, and knows what it handed out
// whichever memory that is in.
unsafe impl GlobalAlloc for ByCore {
    #[inline(never)]
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        let (asker, size) = (asker(), layout.size());
        let internal = Internal {
            free: free(),
            is_radio_up: is_shared(),
        };
        if internal.is_for_psram(asker, size) {
            // SAFETY: as the caller promises.
            let place = unsafe { HEAP.alloc_caps(MemoryCapability::External.into(), layout) };
            if !place.is_null() {
                return place;
            }
            if !internal.may_help_out(asker, size) {
                return place;
            }
        }
        // SAFETY: as the caller promises.
        unsafe { GlobalAlloc::alloc(&HEAP, layout) }
    }

    #[inline(never)]
    unsafe fn dealloc(&self, place: *mut u8, layout: Layout) {
        // SAFETY: as the caller promises.
        unsafe { GlobalAlloc::dealloc(&HEAP, place, layout) }
    }
}

// SAFETY: the heap declares this with the same name and signature, and calls it.
#[unsafe(no_mangle)]
fn _esp_alloc_alloc(_: &EspHeap, _: EnumSet<MemoryCapability>, place: usize, size: usize) {
    census::taken(place, size);
}

// SAFETY: as above.
#[unsafe(no_mangle)]
fn _esp_alloc_dealloc(_: &EspHeap, place: usize, size: usize) {
    census::given_back(place, size);
}

unsafe extern "C" {
    /// The heap's, which finds the size in the 4 bytes before the place.
    #[link_name = "free"]
    fn free_c(place: *mut c_void);
}

/// Has the TLS library take PSRAM, or nothing when there is none left: a connection needs some 40 KB,
/// which the radio can't spare. Says whether it will.
pub(crate) fn give_tls_psram() -> bool {
    // SAFETY: the two go together, and nothing has allocated with the ones before.
    unsafe { mbedtls_platform_set_calloc_free(Some(calloc_psram), Some(free_c)) == 0 }
}

/// Zeroed PSRAM, with its size before it, as the heap's own `calloc` has it.
unsafe extern "C" fn calloc_psram(count: usize, size: usize) -> *mut c_void {
    const HEAD: usize = size_of::<usize>();
    let whole = count
        .checked_mul(size)
        .and_then(|size| size.checked_add(HEAD));
    let layout = whole.and_then(|whole| Layout::from_size_align(whole, HEAD).ok());
    let Some(layout) = layout else {
        return core::ptr::null_mut();
    };
    // SAFETY: the size isn't zero.
    let place = unsafe { HEAP.alloc_caps(MemoryCapability::External.into(), layout) };
    if place.is_null() {
        return core::ptr::null_mut();
    }
    // SAFETY: there are as many bytes, for this only, and they are aligned for the size.
    unsafe {
        place.write_bytes(0, layout.size());
        place.cast::<usize>().write(layout.size());
        place.add(HEAD).cast()
    }
}

/// Sets up the heap. Call it once, first. Safe mode goes without PSRAM.
pub(crate) fn init(psram: Option<PSRAM<'static>>) {
    // What the bootloader leaves. Starting the second core writes over the 8 KB after it.
    esp_alloc::heap_allocator!(#[esp_hal::ram(reclaimed)] size: 64 * 1024);
    esp_alloc::heap_allocator!(size: 72 * 1024);
    if let Some(psram) = psram {
        // The board's chip: eight data lines, and 80 MHz to refresh the panel and draw.
        let config = PsramConfig {
            mode: PsramMode::OctalSpi,
            ram_frequency: SpiRamFreq::Freq80m,
            ..Default::default()
        };
        let (start, size) = Psram::new(psram, config).raw_parts();
        // SAFETY: the second core is off, and the heap has none of PSRAM yet.
        #[cfg(feature = "code-in-psram")]
        let size = unsafe { crate::code::move_to(start.addr(), size) };
        // SAFETY: this is all there for good, and nothing else uses it.
        unsafe {
            HEAP.add_region(HeapRegion::new(
                start,
                size,
                MemoryCapability::External.into(),
            ));
        }
    }
}
