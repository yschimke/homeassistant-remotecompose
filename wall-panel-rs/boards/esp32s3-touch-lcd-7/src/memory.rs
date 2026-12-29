//! The heap: internal memory, then PSRAM. Which of them an allocation gets depends on the core.
//!
//! The first core runs the radio. Its driver keeps locks in ordinary allocations, which PSRAM may
//! not be fit for: ESP-IDF doesn't use the processor's compare-and-swap there. So that core gets
//! internal memory for as long as there is any. Only something large gets PSRAM, such as an update
//! being unpacked, or the answers that come in while the radio starts. The driver's own buffers don't
//! come through here: it asks the heap for internal memory itself.
//!
//! The second core draws, and designs would fill internal memory. So it gets PSRAM, which takes
//! longer to draw from. Once the radio is up, it gets internal memory too, down to [`RESERVE`].
#![expect(unsafe_code, reason = "an allocator can't be written without")]
use core::alloc::{GlobalAlloc, Layout};

use esp_alloc::{HEAP, MemoryCapability};
use esp_hal::peripherals::PSRAM;
use esp_hal::psram::{PsramConfig, PsramMode, SpiRamFreq};
use esp_hal::system::Cpu;
use portable_atomic::{AtomicBool, AtomicUsize, Ordering::Relaxed};

/// What the radio needs at its busiest, about, on top of what it has when it's up.
const RESERVE: usize = 32 * 1024;
/// More than any lock or queue of the radio's takes.
const LARGE: usize = 8 * 1024;
static IS_SHARED: AtomicBool = AtomicBool::new(false);
static LOWEST: AtomicUsize = AtomicUsize::new(usize::MAX);

/// Lets drawing have internal memory too.
pub(crate) fn share() {
    IS_SHARED.store(true, Relaxed);
}

/// The least internal memory that was free since the start, as far as this code's own allocations
/// tell. The radio's driver has some of its own.
pub(crate) fn lowest() -> usize {
    free().min(LOWEST.load(Relaxed))
}

fn free() -> usize {
    let free = HEAP.free_caps(MemoryCapability::Internal.into());
    LOWEST.fetch_min(free, Relaxed);
    free
}

/// Whether this much is better taken from PSRAM, on the core that asks.
fn is_for_psram(size: usize) -> bool {
    let is_shared = IS_SHARED.load(Relaxed);
    let free = free();
    if Cpu::current() == Cpu::ProCpu {
        return size >= LARGE;
    }
    // Drawing gets what the radio won't miss.
    !is_shared || free <= size.saturating_add(RESERVE)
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
