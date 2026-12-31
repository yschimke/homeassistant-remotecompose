//! Updates for a firmware that nobody wants to reach with a cable.
//!
//! Flash with room for updates has two app slots, and `otadata` says which one the bootloader
//! starts. [`Slots::update`] writes a new firmware to the slot that isn't running, and selects it
//! once all of it is there. The bootloader then starts it on trial: unless it calls itself good with
//! [`Slots::confirm`], the next restart, for whatever reason, starts the firmware from before. That
//! takes a bootloader with ESP-IDF's rollback.
//!
//! [`record`] keeps what a restart shouldn't clear: why the last run ended, and how often in a row
//! one ended badly. [`log`] keeps what it printed. [`screen`] tells whether a screen still works, which
//! is part of being good.
#![no_std]
extern crate alloc;

pub mod inflate;
pub mod log;
mod otadata;
pub mod record;
pub mod screen;
pub mod shelf;
mod update;

use esp_bootloader_esp_idf::partitions::{
    Error, FlashStorage, PARTITION_TABLE_MAX_LEN, PartitionEntry, PartitionTable,
    read_partition_table,
};

pub use update::{SECTOR, Update};

/// Why the slots can't be used, or an update isn't taken.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Fault {
    /// There aren't exactly two app slots.
    NoOtherSlot,
    /// This firmware can't tell which of the two it is in.
    Lost,
    /// This firmware is on trial itself: the other slot is its way back.
    OnTrial,
    /// The update is larger than the slot, or too small to be one.
    WrongSize,
    /// It isn't this firmware, for this chip.
    NotThisFirmware,
    /// Fewer or more bytes came than were promised.
    WrongLength,
    /// What came packed can't be unpacked.
    WrongPacking,
    /// The bytes that came, or those in flash, don't have the promised hash.
    WrongHash,
    /// The flash, its partition table or `otadata` can't be used.
    Flash(Error),
}

impl From<Error> for Fault {
    fn from(error: Error) -> Self {
        Self::Flash(error)
    }
}

/// The two app slots, and what says which one starts.
#[derive(Clone, Copy)]
pub struct Slots {
    running: Slot,
    other: Slot,
    otadata: PartitionEntry,
}

#[derive(Clone, Copy)]
struct Slot {
    /// 0 or 1.
    number: u32,
    partition: PartitionEntry,
}

/// Whether this firmware still has to prove itself. It also has to if that can't be read: a trial
/// that nobody ends would leave a panel out of reach. Without two slots, there are no trials.
pub fn has_to_prove_itself(slots: Result<Slots, Fault>, flash: &mut FlashStorage<'_>) -> bool {
    match slots.and_then(|slots| slots.is_on_trial(flash)) {
        Ok(is_on_trial) => is_on_trial,
        Err(fault) => fault != Fault::NoOtherSlot,
    }
}

impl Slots {
    /// Reads the partition table. `booted` finds this firmware in it:
    /// [`PartitionTable::booted_partition`] on a chip.
    ///
    /// # Errors
    ///
    /// If there aren't two slots, or the flash can't be read.
    pub fn find(
        flash: &mut FlashStorage<'_>,
        booted: impl FnOnce(&PartitionTable<'_>) -> Result<Option<PartitionEntry>, Error>,
    ) -> Result<Self, Fault> {
        let mut buffer = [0; PARTITION_TABLE_MAX_LEN];
        let table = read_partition_table(flash, &mut buffer)?;

        // By number: `partition_type` panics at the subtypes it doesn't know, which are allowed.
        let slot = |number: u32| {
            let subtype = OTA_SLOTS.start.checked_add(u8::try_from(number).ok()?)?;
            let partition = table
                .iter()
                .find(|p| p.raw_type() == APP && p.raw_subtype() == subtype)?;
            Some(Slot { number, partition })
        };
        let count = table
            .iter()
            .filter(|p| p.raw_type() == APP && OTA_SLOTS.contains(&p.raw_subtype()))
            .count();
        let (Some(a), Some(b), 2) = (slot(0), slot(1), count) else {
            return Err(Fault::NoOtherSlot);
        };
        let booted = booted(&table)?.ok_or(Fault::Lost)?;
        let (running, other) = match booted.offset() {
            offset if offset == a.partition.offset() => (a, b),
            offset if offset == b.partition.offset() => (b, a),
            _ => return Err(Fault::Lost),
        };
        let otadata = table
            .iter()
            .find(|p| p.raw_type() == DATA && p.raw_subtype() == OTADATA)
            .filter(|p| p.len() == OTADATA_BYTES)
            .ok_or(Error::Invalid)?;
        Ok(Self {
            running,
            other,
            otadata,
        })
    }

    /// The slot this firmware runs from, 0 or 1.
    pub fn running(&self) -> u32 {
        self.running.number
    }

    /// Whether the next restart goes back, because this firmware hasn't been confirmed.
    ///
    /// # Errors
    ///
    /// If the flash fails.
    pub fn is_on_trial(&self, flash: &mut FlashStorage<'_>) -> Result<bool, Fault> {
        let entries = otadata::read(&mut self.otadata.as_flash_region(flash)?)?;
        Ok(otadata::of_slot(&entries, self.running.number)
            .is_some_and(|(_, entry)| !entry.is_settled()))
    }

    /// Calls this firmware good, so that it starts from now on.
    ///
    /// # Errors
    ///
    /// If the flash fails.
    pub fn confirm(&self, flash: &mut FlashStorage<'_>) -> Result<(), Fault> {
        let mut region = self.otadata.as_flash_region(flash)?;
        let entries = otadata::read(&mut region)?;
        match otadata::of_slot(&entries, self.running.number) {
            Some((at, entry)) if !entry.is_settled() => {
                otadata::write(&mut region, at, entry.confirmed())?;
                Ok(())
            }
            _ => Ok(()),
        }
    }

    /// Starts taking an update of `length` bytes with this SHA-256, which calls itself `name` as
    /// this firmware does. A rehearsal checks what comes without writing it.
    ///
    /// # Errors
    ///
    /// If it can't fit, or, unless it's a rehearsal, this firmware is on trial.
    pub fn update(
        &self,
        flash: &mut FlashStorage<'_>,
        length: u32,
        sha256: [u8; 32],
        name: &'static str,
        is_rehearsal: bool,
    ) -> Result<Update, Fault> {
        if !is_rehearsal && self.is_on_trial(flash)? {
            return Err(Fault::OnTrial);
        }
        Update::new(*self, length, sha256, name, is_rehearsal)
    }

    /// Makes the bootloader start the other slot next, on trial.
    fn select_other(&self, flash: &mut FlashStorage<'_>) -> Result<(), Fault> {
        let mut region = self.otadata.as_flash_region(flash)?;
        let entries = otadata::read(&mut region)?;
        let kept = otadata::of_slot(&entries, self.running.number);
        // Never the entry this firmware starts by. The new one is written whole, in one go.
        let at = kept.map_or(0, |(at, _)| at ^ 1);
        let last = kept.map_or(0, |(_, entry)| entry.sequence);
        let entry = otadata::Entry::on_trial(last, self.other.number).ok_or(Error::InvalidState)?;
        otadata::write(&mut region, at, entry)?;
        Ok(())
    }
}

const APP: u8 = 0;
const DATA: u8 = 1;
const OTA_SLOTS: core::ops::Range<u8> = 0x10..0x20;
const OTADATA: u8 = 0;
const OTADATA_BYTES: u32 = 0x2000;
