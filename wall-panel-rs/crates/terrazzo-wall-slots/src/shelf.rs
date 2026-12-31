//! Things kept in flash for the next start: a short text that changes, and what it is about, which is
//! longer and seldom does. And by itself, what someone chose on the panel.
//!
//! They are in the data partition that ESP-IDF has its settings in (`nvs`). This firmware has none,
//! and neither firmware slot is touched. Each thing has two places in it, written in turn, and
//! counts only with the right hash: after a power cut on the way, the one from before is still there.
//! The short one says which long one it is about, so they are only ever read as they were saved.
use alloc::vec::Vec;

use esp_bootloader_esp_idf::partitions::{
    Error, FlashStorage, PARTITION_TABLE_MAX_LEN, PartitionEntry, read_partition_table,
};
use sha2::{Digest, Sha256};

use crate::{DATA, Fault, SECTOR};

const NVS: u8 = 2;
/// How much room each place for the short one has, with the sector at its end for a choice.
const SHORT: u32 = 32 * 1024;
const CHOICE: u32 = SECTOR as u32;
/// A sector in each place.
const PAIR: u32 = 2 * SECTOR as u32;
const MAGIC: [u8; 4] = *b"TZs1";
/// The magic, the number of the save, the long one it is about, the length and the hash.
const HEAD: usize = 4 + 4 + 4 + 4 + 32;

/// Which of the two.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kept {
    /// At most 28 KB, with a few bytes for the hash.
    Short,
    /// As much as half of the rest.
    Long,
    /// A few words, about nothing else. Each of its places is the sector after a short one's.
    Choice,
}

/// The short one and the long one.
pub type Both = (Vec<u8>, Vec<u8>);

/// The partition they are in.
#[derive(Clone, Copy)]
pub struct Shelf {
    partition: PartitionEntry,
}

#[derive(Clone, Copy)]
struct Head {
    number: u32,
    /// A short one's: the number of the long one. A long one's own.
    about: u32,
    length: u32,
    sha256: [u8; 32],
}

/// Whether it is in the second place, and its head.
type Placed = (bool, Head);

impl Head {
    fn to_bytes(self) -> [u8; HEAD] {
        let mut bytes = [0; HEAD];
        let [number, about, length] = [self.number, self.about, self.length].map(u32::to_le_bytes);
        let parts = [&MAGIC[..], &number, &about, &length, &self.sha256];
        for (to, from) in bytes.iter_mut().zip(parts.into_iter().flatten()) {
            *to = *from;
        }
        bytes
    }

    fn from_bytes(bytes: &[u8]) -> Option<Self> {
        let (magic, rest) = bytes.split_first_chunk::<4>()?;
        let (number, rest) = rest.split_first_chunk::<4>()?;
        let (about, rest) = rest.split_first_chunk::<4>()?;
        let (length, rest) = rest.split_first_chunk::<4>()?;
        (*magic == MAGIC).then_some(Self {
            number: u32::from_le_bytes(*number),
            about: u32::from_le_bytes(*about),
            length: u32::from_le_bytes(*length),
            sha256: *rest.first_chunk::<32>()?,
        })
    }
}

impl Shelf {
    /// Finds room for them. `None` if this flash has none.
    ///
    /// # Errors
    ///
    /// If the flash or its partition table can't be read.
    pub fn find(flash: &mut FlashStorage<'_>) -> Result<Option<Self>, Fault> {
        let mut buffer = [0; PARTITION_TABLE_MAX_LEN];
        let table = read_partition_table(flash, &mut buffer)?;
        let partition = table
            .iter()
            .find(|p| p.raw_type() == DATA && p.raw_subtype() == NVS);
        Ok(partition
            .map(|partition| Self { partition })
            .filter(|shelf| shelf.room(Kept::Long) > SHORT))
    }

    /// The most bytes there is room for.
    pub fn most(&self, kept: Kept) -> usize {
        (self.room(kept) as usize).saturating_sub(HEAD)
    }

    /// How long it may be, with its head.
    fn room(&self, kept: Kept) -> u32 {
        match kept {
            Kept::Short => SHORT.saturating_sub(CHOICE),
            Kept::Long => {
                let rest = self.partition.len().saturating_sub(2 * SHORT);
                (rest / PAIR).saturating_mul(PAIR / 2)
            }
            Kept::Choice => CHOICE,
        }
    }

    /// Where one of its two places starts.
    fn place(&self, kept: Kept, second: bool) -> u32 {
        let (first, next) = match kept {
            Kept::Short => (0, SHORT),
            Kept::Long => (2 * SHORT, self.room(kept)),
            Kept::Choice => (SHORT.saturating_sub(CHOICE), SHORT),
        };
        if second {
            first.saturating_add(next)
        } else {
            first
        }
    }

    fn head(&self, flash: &mut FlashStorage<'_>, at: u32) -> Result<Option<Head>, Error> {
        let mut bytes = [0; HEAD];
        self.partition
            .as_flash_region(flash)?
            .read(at, &mut bytes)?;
        Ok(Head::from_bytes(&bytes))
    }

    /// The heads of both places, the newer one first, each with whether it is in the second.
    fn heads(
        &self,
        flash: &mut FlashStorage<'_>,
        kept: Kept,
    ) -> Result<[Option<(bool, Head)>; 2], Error> {
        let mut heads = [None; 2];
        for (to, second) in heads.iter_mut().zip([false, true]) {
            let head = self.head(flash, self.place(kept, second))?;
            *to = head.map(|head| (second, head));
        }
        heads.sort_by_key(|head| core::cmp::Reverse(head.map(|(_, head)| head.number)));
        Ok(heads)
    }

    /// The short one written last, and the long one it is about. `None` if no two whole ones are
    /// there that belong together.
    ///
    /// # Errors
    ///
    /// If the flash fails.
    pub fn read(&self, flash: &mut FlashStorage<'_>) -> Result<Option<Both>, Fault> {
        let longs = self.heads(flash, Kept::Long)?;
        for short in self.heads(flash, Kept::Short)?.into_iter().flatten() {
            let about = short.1.about;
            let long = longs.into_iter().flatten().find(|(_, h)| h.number == about);
            let Some(long) = long else {
                continue;
            };
            if let Some(short) = self.read_one(flash, Kept::Short, short)?
                && let Some(long) = self.read_one(flash, Kept::Long, long)?
            {
                return Ok(Some((short, long)));
            }
        }
        Ok(None)
    }

    /// What was chosen last. `None` if nothing whole is there.
    ///
    /// # Errors
    ///
    /// If the flash fails.
    pub fn choice(&self, flash: &mut FlashStorage<'_>) -> Result<Option<Vec<u8>>, Fault> {
        Ok(self.choice_in_use(flash)?.map(|(_, choice)| choice))
    }

    /// The newest whole choice, with its place and head.
    fn choice_in_use(
        &self,
        flash: &mut FlashStorage<'_>,
    ) -> Result<Option<(Placed, Vec<u8>)>, Error> {
        for placed in self.heads(flash, Kept::Choice)?.into_iter().flatten() {
            if let Some(choice) = self.read_one(flash, Kept::Choice, placed)? {
                return Ok(Some((placed, choice)));
            }
        }
        Ok(None)
    }

    /// The places and heads of the newest whole short one and of the long one it is about.
    fn in_use(&self, flash: &mut FlashStorage<'_>) -> Result<Option<(Placed, Placed)>, Error> {
        let longs = self.heads(flash, Kept::Long)?;
        for short in self.heads(flash, Kept::Short)?.into_iter().flatten() {
            let about = short.1.about;
            let long = longs.into_iter().flatten().find(|(_, h)| h.number == about);
            if let Some(long) = long
                && self.read_one(flash, Kept::Short, short)?.is_some()
            {
                return Ok(Some((short, long)));
            }
        }
        Ok(None)
    }

    fn read_one(
        &self,
        flash: &mut FlashStorage<'_>,
        kept: Kept,
        (second, head): Placed,
    ) -> Result<Option<Vec<u8>>, Error> {
        self.read_at(flash, self.place(kept, second), head, self.room(kept))
    }

    fn read_at(
        &self,
        flash: &mut FlashStorage<'_>,
        from: u32,
        head: Head,
        room: u32,
    ) -> Result<Option<Vec<u8>>, Error> {
        let mut bytes = Vec::new();
        let length = head.length as usize;
        if length.saturating_add(HEAD) > room as usize || bytes.try_reserve_exact(length).is_err() {
            return Ok(None);
        }
        // On the stack: the heap may be in PSRAM, which can't be used while flash is.
        let mut some = [0; 1024];
        let mut region = self.partition.as_flash_region(flash)?;
        while bytes.len() < length {
            let count = some.len().min(length.saturating_sub(bytes.len()));
            let some = some.get_mut(..count).unwrap_or_default();
            let at = HEAD.saturating_add(bytes.len()) as u32;
            region.read(from.saturating_add(at), some)?;
            bytes.extend_from_slice(some);
        }
        let is_whole = <[u8; 32]>::from(Sha256::digest(&bytes)) == head.sha256;
        Ok(is_whole.then_some(bytes))
    }

    /// Starts writing it, in place of the older of the two, or for a long one, of the one that the
    /// last short one isn't about. `about` is for a short one: the [number](Writing::number) of the
    /// long one just written. Without it, it is about the same one as the short one before it.
    ///
    /// # Errors
    ///
    /// If it is too long, or the flash fails.
    pub fn write<'a>(
        &self,
        flash: &mut FlashStorage<'_>,
        kept: Kept,
        bytes: &'a [u8],
        about: Option<u32>,
    ) -> Result<Writing<'a>, Fault> {
        let length = bytes.len().saturating_add(HEAD);
        if length > self.room(kept) as usize {
            return Err(Fault::WrongSize);
        }
        let [newest, _] = self.heads(flash, kept)?;
        let number = newest.map_or(0, |(_, head)| head.number.wrapping_add(1));
        // What a start would show now stays until the new one is whole.
        let in_use = self.in_use(flash)?;
        let last_about = in_use.map(|(_, (_, long))| long.number);
        let (about, keep) = match kept {
            Kept::Short => (
                about.or(last_about).unwrap_or(0),
                in_use.map(|(short, _)| short),
            ),
            Kept::Long => (number, in_use.map(|(_, long)| long)),
            Kept::Choice => (number, self.choice_in_use(flash)?.map(|(placed, _)| placed)),
        };
        let keep = keep.or(newest);
        let head = Head {
            number,
            about,
            length: bytes.len() as u32,
            sha256: Sha256::digest(bytes).into(),
        };
        Ok(Writing {
            partition: self.partition,
            at: self.place(kept, keep.is_some_and(|(second, _)| !second)),
            number,
            head: head.to_bytes(),
            bytes,
            sectors: length.div_ceil(SECTOR),
        })
    }
}

/// What to write next.
#[repr(align(4))]
pub struct Sector {
    /// Where, from the start of the flash. It's within the partition that ESP-IDF has its settings in.
    pub at: u32,
    /// All of it.
    pub bytes: [u8; SECTOR],
}

/// Something on its way into flash, a sector at a time: all else waits while one is written.
pub struct Writing<'a> {
    partition: PartitionEntry,
    at: u32,
    number: u32,
    head: [u8; HEAD],
    bytes: &'a [u8],
    /// Still to write. The first one is the last, as it says that all of it is there.
    sectors: usize,
}

impl Writing<'_> {
    /// Which one this is, for the short one that is about it.
    #[must_use]
    pub fn number(&self) -> u32 {
        self.number
    }

    /// Writes the next sector. True once that was the last.
    ///
    /// # Errors
    ///
    /// If the flash fails.
    pub fn step(&mut self, flash: &mut FlashStorage<'_>) -> Result<bool, Fault> {
        let partition = self.partition;
        self.step_with(|sector| {
            let at = sector.at.saturating_sub(partition.offset());
            let mut region = partition.as_flash_region(flash)?;
            region.erase(at, at.saturating_add(SECTOR as u32))?;
            region.write(at, &sector.bytes)
        })
    }

    /// The same, for a firmware with a way of its own to erase a sector and write it.
    ///
    /// # Errors
    ///
    /// If `write` fails.
    pub fn step_with(
        &mut self,
        write: impl FnOnce(&Sector) -> Result<(), Error>,
    ) -> Result<bool, Fault> {
        let Some(sector) = self.sectors.checked_sub(1) else {
            return Ok(true);
        };
        let from = sector.saturating_mul(SECTOR);
        let all = self.head.iter().chain(self.bytes);
        // On the stack, for the same reason as above.
        let mut next = Sector {
            at: self
                .partition
                .offset()
                .saturating_add(self.at)
                .saturating_add(from as u32),
            bytes: [0xFF; SECTOR],
        };
        for (to, byte) in next.bytes.iter_mut().zip(all.skip(from)) {
            *to = *byte;
        }
        write(&next)?;
        self.sectors = sector;
        Ok(sector == 0)
    }
}
