//! The heap: internal memory, then PSRAM. Which of them an allocation gets depends on the core.
//!
//! The first core runs the radio. Its driver keeps locks in ordinary allocations, which PSRAM may
//! not be fit for: ESP-IDF doesn't use the processor's compare-and-swap there. So that core gets
//! internal memory for as long as there is any. Only something large gets PSRAM, such as an update
//! being unpacked, or an answer. The driver's own buffers don't come through here: it asks the heap
//! for internal memory itself. TLS has none of those locks, and gets PSRAM only.
//!
//! The second core draws, and designs would fill internal memory. So it gets PSRAM, which takes
//! longer to draw from. Once the radio is up, it gets internal memory too, down to [`RESERVE`].
//!
//! `census.rs` counts what is in use, whoever asked for it.
#![expect(unsafe_code, reason = "an allocator can't be written without")]
use core::alloc::{GlobalAlloc, Layout};
use core::ffi::c_void;

use esp_alloc::export::enumset::EnumSet;
use esp_alloc::{EspHeap, HEAP, MemoryCapability};
use esp_hal::peripherals::PSRAM;
use esp_hal::psram::{PsramConfig, PsramMode, SpiRamFreq};
use esp_hal::system::Cpu;
use mbedtls_rs::sys::mbedtls_platform_set_calloc_free;
use portable_atomic::{AtomicBool, Ordering::Relaxed};

use crate::census;

/// What the radio needs at its busiest, about, on top of what it has when it's up.
const RESERVE: usize = 32 * 1024;
/// More than any lock or queue of the radio's takes, while it starts and afterwards.
const LARGE: usize = 8 * 1024;
pub(crate) const LARGE_LATER: usize = 4 * 1024;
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

/// Whether this much is better taken from PSRAM, on the core that asks.
fn is_for_psram(size: usize) -> bool {
    if Cpu::current() == Cpu::ProCpu {
        return if is_shared() {
            size > LARGE_LATER
        } else {
            size >= LARGE
        };
    }
    // Drawing gets what the radio won't miss.
    !is_shared() || free() <= size.saturating_add(RESERVE)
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
        if is_for_psram(layout.size()) {
            // SAFETY: as the caller promises.
            let place = unsafe { HEAP.alloc_caps(MemoryCapability::External.into(), layout) };
            if !place.is_null() {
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
    esp_alloc::heap_allocator!(#[esp_hal::ram(reclaimed)] size: 72 * 1024);
    esp_alloc::heap_allocator!(size: 64 * 1024);
    if let Some(psram) = psram {
        // The board's chip: eight data lines, and 80 MHz to refresh the panel and draw.
        let config = PsramConfig {
            mode: PsramMode::OctalSpi,
            ram_frequency: SpiRamFreq::Freq80m,
            ..Default::default()
        };
        esp_alloc::psram_allocator!(psram, esp_hal::psram, config);
    }
}
