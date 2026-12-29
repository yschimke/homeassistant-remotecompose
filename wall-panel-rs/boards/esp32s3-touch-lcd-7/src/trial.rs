//! Trying this firmware once, on a panel that got it over the network.
use esp_bootloader_esp_idf::partitions::FlashStorage;
use esp_hal::peripherals::FLASH;
use terrazzo_wall_slots::Fault;

/// Makes the next restart start the firmware in the other slot. Call it before the second core
/// runs, which would need the flash too, and before PSRAM is mapped.
pub(crate) fn select_previous(flash: FLASH<'static>) -> Result<(), Fault> {
    let mut flash = FlashStorage::new(flash);
    let result = terrazzo_wall_slots::select_previous(&mut flash, |table| table.booted_partition());
    match result {
        Ok(_) => defmt::info!("trial: the next restart starts the other slot"),
        Err(_) => defmt::warn!("trial: the next restart starts this firmware again"),
    }
    result.map(drop)
}
