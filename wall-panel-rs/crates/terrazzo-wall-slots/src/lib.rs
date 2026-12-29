//! A way back from a firmware that is only being tried out.
//!
//! Flash with room for updates has two app slots, and `otadata` says which one the bootloader
//! starts. An update over the network writes the slot that isn't running and switches to it.
//! [`select_previous`] switches back at once, so the next restart, for whatever reason, starts the
//! firmware that was there before. [`record`] keeps why.
#![no_std]

pub mod record;

use esp_bootloader_esp_idf::ota::{Ota, OtaImageState};
use esp_bootloader_esp_idf::partitions::{
    AppPartitionSubType, Error, FlashRegion, FlashStorage, PARTITION_TABLE_MAX_LEN, PartitionEntry,
    PartitionTable, read_partition_table,
};

/// Why the next boot wasn't changed.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Fault {
    /// There aren't exactly two app slots, with this firmware in one of them.
    NoOtherSlot,
    /// The other slot doesn't hold an app for this chip.
    NotAnApp,
    /// The flash, its partition table or `otadata` can't be used.
    Flash(Error),
}

impl From<Error> for Fault {
    fn from(error: Error) -> Self {
        Self::Flash(error)
    }
}

/// Makes the bootloader start the slot this firmware isn't in from now on, if that holds an app.
///
/// `booted` finds this firmware's partition: [`PartitionTable::booted_partition`] on a chip.
///
/// # Errors
///
/// If there is nothing to go back to, or the flash fails. Unless it fails while writing, the next
/// boot is the same as before.
pub fn select_previous(
    flash: &mut FlashStorage<'_>,
    booted: impl FnOnce(&PartitionTable<'_>) -> Result<Option<PartitionEntry>, Error>,
) -> Result<AppPartitionSubType, Fault> {
    let mut buffer = [0; PARTITION_TABLE_MAX_LEN];
    let table = read_partition_table(flash, &mut buffer)?;
    let booted = booted(&table)?.ok_or(Fault::NoOtherSlot)?;

    // By number: `partition_type` panics at the subtypes it doesn't know, which are allowed.
    let mut slots = table
        .iter()
        .filter(|p| p.raw_type() == APP && OTA_SLOTS.contains(&p.raw_subtype()));
    let (Some(a), Some(b), None) = (slots.next(), slots.next(), slots.next()) else {
        return Err(Fault::NoOtherSlot);
    };
    let other = match booted.offset() {
        offset if offset == a.offset() => b,
        offset if offset == b.offset() => a,
        _ => return Err(Fault::NoOtherSlot),
    };
    let slot = AppPartitionSubType::try_from(other.raw_subtype())?;
    if !holds_app(&mut other.as_flash_region(flash))? {
        return Err(Fault::NotAnApp);
    }

    let otadata = table
        .iter()
        .find(|p| p.raw_type() == DATA && p.raw_subtype() == OTADATA)
        .ok_or(Error::Invalid)?;
    let mut ota = Ota::new(otadata.as_flash_region(flash), 2)?;
    ota.set_current_app_partition(slot)?;
    // The slot takes over a state from its last update. The bootloader skips one that failed then.
    if ota.current_ota_state()? != OtaImageState::Valid {
        ota.set_current_ota_state(OtaImageState::Undefined)?;
    }
    if ota.current_app_partition()? != slot {
        return Err(Error::InvalidState.into());
    }
    Ok(slot)
}

const APP: u8 = 0;
const DATA: u8 = 1;
const OTA_SLOTS: core::ops::Range<u8> = 0x10..0x20;
const OTADATA: u8 = 0;

/// The start of an app: `esp_image_header_t`, the first segment's address and length, and the
/// magic word of its `esp_app_desc_t`.
const START: usize = 36;
const IMAGE_MAGIC: u8 = 0xE9;
const DESCRIPTION_MAGIC: [u8; 4] = 0xABCD_5432_u32.to_le_bytes();
const HEADER: u32 = 24;
const SEGMENTS_MAX: u8 = 16;
/// `ESP_CHIP_ID_ESP32S3`.
const CHIP: [u8; 2] = [9, 0];

/// Whether a slot starts like an app for this chip, whose segments all fit in it. The bootloader
/// checks the rest, its checksum and hash, before it starts one.
fn holds_app(slot: &mut FlashRegion<'_, '_>) -> Result<bool, Error> {
    let mut start = [0; START];
    slot.read(0, &mut start)?;
    let [magic, segments, ..] = start;
    if magic != IMAGE_MAGIC
        || !(1..=SEGMENTS_MAX).contains(&segments)
        || start.get(12..14) != Some(&CHIP)
        || start.get(32..) != Some(&DESCRIPTION_MAGIC)
    {
        return Ok(false);
    }
    let size = u32::try_from(slot.capacity()).unwrap_or(u32::MAX);
    let mut at = HEADER;
    for _ in 0..segments {
        let mut segment = [0; 8];
        if at > size.saturating_sub(8) {
            return Ok(false);
        }
        slot.read(at, &mut segment)?;
        let [_, _, _, _, length @ ..] = segment;
        at = at
            .saturating_add(8)
            .saturating_add(u32::from_le_bytes(length));
    }
    // The checksum follows.
    Ok(at < size)
}
