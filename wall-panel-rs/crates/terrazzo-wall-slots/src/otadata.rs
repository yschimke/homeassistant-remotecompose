//! The two entries that tell the bootloader what to start, `esp_ota_select_entry_t`, each in a
//! sector of its own: the one with the higher sequence number counts, unless its app has failed.
use esp_bootloader_esp_idf::partitions::{Error, FlashRegion};

use crate::SECTOR;

/// How the bootloader treats a slot, `esp_ota_img_states_t`. `PENDING` (1) is what it makes of
/// `NEW` as it starts one, and `ABORTED` (4) of `PENDING` at the next start.
const NEW: u32 = 0;
const VALID: u32 = 2;
const UNDEFINED: u32 = u32::MAX;

#[derive(Clone, Copy)]
pub(crate) struct Entry {
    pub(crate) sequence: u32,
    state: u32,
}

impl Entry {
    /// The entry after `last` for this slot, for a firmware the bootloader is to try.
    pub(crate) fn on_trial(last: u32, slot: u32) -> Option<Self> {
        let next = last.checked_add(1)?;
        let sequence = if slot_of(next) == slot {
            next
        } else {
            next.checked_add(1)?
        };
        (sequence < u32::MAX).then_some(Self {
            sequence,
            state: NEW,
        })
    }

    pub(crate) fn confirmed(self) -> Self {
        Self {
            state: VALID,
            ..self
        }
    }

    /// Whether the slot will start again. A firmware that didn't come from an update has no state.
    pub(crate) fn is_settled(self) -> bool {
        self.state == VALID || self.state == UNDEFINED
    }

    fn from_bytes(bytes: [u8; BYTES]) -> Option<Self> {
        let words = bytes.as_chunks::<4>().0;
        let word = |i: usize| words.get(i).map(|word| u32::from_le_bytes(*word));
        let (sequence, state) = (word(0)?, word(6)?);
        let is_written = sequence != 0 && sequence != u32::MAX && word(7)? == crc(sequence);
        is_written.then_some(Self { sequence, state })
    }

    fn to_bytes(self) -> [u8; BYTES] {
        let mut bytes = [0xFF; BYTES];
        let words = bytes.as_chunks_mut::<4>().0;
        for (i, word) in [(0, self.sequence), (6, self.state), (7, crc(self.sequence))] {
            if let Some(bytes) = words.get_mut(i) {
                *bytes = word.to_le_bytes();
            }
        }
        bytes
    }
}

const BYTES: usize = 32;

fn slot_of(sequence: u32) -> u32 {
    sequence.wrapping_sub(1) % 2
}

/// The newest entry for a slot, and which of the two it is.
pub(crate) fn of_slot(entries: &[Option<Entry>; 2], slot: u32) -> Option<(u32, Entry)> {
    (0..)
        .zip(entries)
        .filter_map(|(at, entry)| Some((at, (*entry)?)))
        .filter(|(_, entry)| slot_of(entry.sequence) == slot)
        .max_by_key(|(_, entry)| entry.sequence)
}

pub(crate) fn read(otadata: &mut FlashRegion<'_, '_>) -> Result<[Option<Entry>; 2], Error> {
    let mut entries = [None; 2];
    for (at, entry) in [0, SECTOR as u32].into_iter().zip(&mut entries) {
        let mut bytes = [0; BYTES];
        otadata.read(at, &mut bytes)?;
        *entry = Entry::from_bytes(bytes);
    }
    Ok(entries)
}

pub(crate) fn write(otadata: &mut FlashRegion<'_, '_>, at: u32, entry: Entry) -> Result<(), Error> {
    let from = at.saturating_mul(SECTOR as u32);
    otadata.erase(from, from.saturating_add(SECTOR as u32))?;
    otadata.write(from, &entry.to_bytes())
}

/// `bootloader_common_ota_select_crc`.
fn crc(sequence: u32) -> u32 {
    !sequence.to_le_bytes().iter().fold(0, |crc, &byte| {
        (0..8).fold(crc ^ u32::from(byte), |crc, _| {
            (crc >> 1) ^ (0xEDB8_8320 & (crc & 1).wrapping_neg())
        })
    })
}
