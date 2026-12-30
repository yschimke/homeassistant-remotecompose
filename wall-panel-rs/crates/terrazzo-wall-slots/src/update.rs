//! Taking an update, a sector at a time.
use esp_bootloader_esp_idf::partitions::FlashStorage;
use sha2::{Digest, Sha256};

use crate::{Fault, Slots};

/// What flash is erased by.
pub const SECTOR: usize = 4096;

/// The start of an app: `esp_image_header_t`, the first segment's address and length, and its
/// `esp_app_desc_t` up to the end of the project's name.
const START: usize = 112;
const IMAGE_MAGIC: u8 = 0xE9;
const DESCRIPTION_MAGIC: [u8; 4] = 0xABCD_5432_u32.to_le_bytes();
/// `ESP_CHIP_ID_ESP32S3`.
const CHIP: [u8; 2] = [9, 0];

/// An update on its way in. Until [`finish`](Self::finish) says it is all there, the firmware that
/// runs stays the one that starts, so dropping this at any point is safe.
pub struct Update {
    slots: Slots,
    length: u32,
    sha256: [u8; 32],
    name: &'static str,
    is_rehearsal: bool,
    came: Sha256,
    /// Whole sectors so far.
    done: u32,
    sector: [u8; SECTOR],
    filled: usize,
}

impl Update {
    pub(crate) fn new(
        slots: Slots,
        length: u32,
        sha256: [u8; 32],
        name: &'static str,
        is_rehearsal: bool,
    ) -> Result<Self, Fault> {
        if length < START as u32 || length > slots.other.partition.len() {
            return Err(Fault::WrongSize);
        }
        Ok(Self {
            slots,
            length,
            sha256,
            name,
            is_rehearsal,
            came: Sha256::new(),
            done: 0,
            sector: [0xFF; SECTOR],
            filled: 0,
        })
    }

    /// How many bytes are still to come.
    pub fn missing(&self) -> u32 {
        let came = self.done.saturating_add(self.filled as u32);
        self.length.saturating_sub(came)
    }

    /// Takes the next bytes.
    ///
    /// # Errors
    ///
    /// If there are too many, they aren't a firmware for this panel, or the flash fails.
    pub fn write(&mut self, flash: &mut FlashStorage<'_>, mut bytes: &[u8]) -> Result<(), Fault> {
        if bytes.len() > self.missing() as usize {
            return Err(Fault::WrongLength);
        }
        while !bytes.is_empty() {
            let room = self.sector.get_mut(self.filled..).unwrap_or_default();
            let count = room.len().min(bytes.len());
            let (now, later) = bytes.split_at_checked(count).unwrap_or((bytes, &[]));
            if let Some(room) = room.get_mut(..count) {
                room.copy_from_slice(now);
            }
            bytes = later;
            self.filled = self.filled.saturating_add(count);
            if self.filled == SECTOR {
                self.flush(flash)?;
            }
        }
        Ok(())
    }

    fn flush(&mut self, flash: &mut FlashStorage<'_>) -> Result<(), Fault> {
        let sector = self.sector.get(..self.filled).unwrap_or_default();
        if self.done == 0 && !is_ours(sector, self.name) {
            return Err(Fault::NotThisFirmware);
        }
        self.came.update(sector);
        if !self.is_rehearsal {
            // All of it, so that nothing old is left behind the end.
            let mut region = self.slots.other.partition.as_flash_region(flash)?;
            region.erase(self.done, self.done.saturating_add(SECTOR as u32))?;
            region.write(self.done, &self.sector)?;
        }
        self.done = self.done.saturating_add(self.filled as u32);
        self.filled = 0;
        self.sector.fill(0xFF);
        Ok(())
    }

    /// Checks what came, reads it back from flash, and makes the bootloader start it next.
    ///
    /// # Errors
    ///
    /// If anything is wrong with it. Then the next restart starts the same firmware as before.
    pub fn finish(mut self, flash: &mut FlashStorage<'_>) -> Result<(), Fault> {
        if self.missing() > 0 {
            return Err(Fault::WrongLength);
        }
        if self.filled > 0 {
            self.flush(flash)?;
        }
        if <[u8; 32]>::from(self.came.clone().finalize()) != self.sha256 {
            return Err(Fault::WrongHash);
        }
        if self.is_rehearsal {
            return Ok(());
        }
        let mut written = Sha256::new();
        let mut at = 0;
        let mut region = self.slots.other.partition.as_flash_region(flash)?;
        while at < self.length {
            let count = (self.length.saturating_sub(at) as usize).min(SECTOR);
            let sector = self.sector.get_mut(..count).unwrap_or_default();
            region.read(at, sector)?;
            written.update(sector);
            at = at.saturating_add(count as u32);
        }
        if <[u8; 32]>::from(written.finalize()) != self.sha256 {
            return Err(Fault::WrongHash);
        }
        self.slots.select_other(flash)
    }
}

/// Whether a first sector is that of an app for this chip with this name. The bootloader checks its
/// segments, checksum and hash before it starts one, and starts the other slot if they're wrong.
fn is_ours(sector: &[u8], name: &str) -> bool {
    let Some(start) = sector.first_chunk::<START>() else {
        return false;
    };
    let project = start.get(80..).unwrap_or_default();
    let project = project.split(|&byte| byte == 0).next();
    start.first() == Some(&IMAGE_MAGIC)
        && start.get(12..14) == Some(&CHIP)
        && start.get(32..36) == Some(&DESCRIPTION_MAGIC)
        && project == Some(name.as_bytes())
}
