//! The heap: internal memory, then PSRAM. Which of them an allocation gets depends on the core.
//!
//! The first core runs the radio. Its driver keeps locks in ordinary allocations, which PSRAM may
//! not be fit for: ESP-IDF doesn't use the processor's compare-and-swap there. So that core gets
//! internal memory for as long as there is any.
//!
//! The second core draws, and designs would fill internal memory. So it gets PSRAM.
#![expect(unsafe_code, reason = "an allocator can't be written without")]
use core::alloc::{GlobalAlloc, Layout};

use esp_alloc::{HEAP, MemoryCapability};
use esp_hal::peripherals::PSRAM;
use esp_hal::psram::{PsramConfig, PsramMode, SpiRamFreq};
use esp_hal::system::Cpu;

#[global_allocator]
static BY_CORE: ByCore = ByCore;

/// Not inlined: in every place that allocates, it takes 180 KB of flash.
struct ByCore;

// SAFETY: it only passes on to the heap, which is an allocator, and knows what it handed out
// whichever memory that is in.
unsafe impl GlobalAlloc for ByCore {
    #[inline(never)]
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        if Cpu::current() == Cpu::AppCpu {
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
