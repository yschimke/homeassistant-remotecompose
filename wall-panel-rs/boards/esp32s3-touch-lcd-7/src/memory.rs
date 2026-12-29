//! The heap: internal memory, then PSRAM, then internal memory that only the radio gets.
//!
//! An ordinary allocation goes to the first region with room, so designs spill from the first into
//! PSRAM and never reach the third. The radio and the scheduler ask for internal memory by name,
//! and find the third when designs have filled the first.
use esp_hal::peripherals::PSRAM;
use esp_hal::psram::{PsramConfig, PsramMode, SpiRamFreq};

/// Sets up the heap. Call it once, first.
pub(crate) fn init(psram: PSRAM<'static>) {
    esp_alloc::heap_allocator!(#[esp_hal::ram(reclaimed)] size: 72 * 1024);
    // The board's chip: eight data lines, and 80 MHz to refresh the panel and draw.
    let config = PsramConfig {
        mode: PsramMode::OctalSpi,
        ram_frequency: SpiRamFreq::Freq80m,
        ..Default::default()
    };
    esp_alloc::psram_allocator!(psram, esp_hal::psram, config);
    esp_alloc::heap_allocator!(size: 64 * 1024);
}
