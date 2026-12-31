//! What is kept for the next start, on flash in memory.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::unwrap_used
)]

use std::sync::{Mutex, MutexGuard, PoisonError};

use esp_bootloader_esp_idf::partitions::FlashStorage;
use md5::{Digest, Md5};
use terrazzo_wall_slots::Fault;
use terrazzo_wall_slots::shelf::{Kept, Shelf};

const NVS: u32 = 0x1_0000;
const SIZE: u32 = 0x2_4000;
const SHORT: usize = 28 * 1024;
const LONG: usize = 40 * 1024;
const HEAD: usize = 48;
/// From the first place of the short one to the second, with a choice after each.
const PLACE: u32 = 32 * 1024;

struct Flash {
    flash: FlashStorage<'static>,
    /// The mock's memory is one for the whole process.
    _alone: MutexGuard<'static, ()>,
}

impl Flash {
    /// A partition that something else has written all over, with others around it.
    fn new(subtype: u8, size: u32) -> Self {
        static ALONE: Mutex<()> = Mutex::new(());
        let alone = ALONE.lock().unwrap_or_else(PoisonError::into_inner);
        let mut flash = FlashStorage::new();
        flash.erase(0, 0x4_0000).unwrap();
        flash.write(0x9000, &[0x5A; 0x3_7000]).unwrap();
        let mut table = Vec::new();
        for (kind, subtype, offset, size) in [
            (1_u8, 0_u8, 0x9000_u32, 0x2000_u32),
            (1, subtype, NVS, size),
            (0, 0x10, NVS + size, 0x1000),
        ] {
            table.extend([0xAA, 0x50, kind, subtype]);
            table.extend(offset.to_le_bytes());
            table.extend(size.to_le_bytes());
            table.extend([0; 20]);
        }
        let hash = Md5::digest(&table);
        table.extend([0xEB, 0xEB]);
        table.extend([0xFF; 14]);
        table.extend(hash);
        flash.write(0x8000, &table).unwrap();
        Self {
            flash,
            _alone: alone,
        }
    }

    fn shelf(&mut self) -> Shelf {
        Shelf::find(&mut self.flash).unwrap().unwrap()
    }

    /// The short one and the long one.
    fn read(&mut self) -> Option<(Vec<u8>, Vec<u8>)> {
        self.shelf().read(&mut self.flash).unwrap()
    }

    /// Writes it, but for the power going after this many sectors. Its number, once it's all there.
    fn write(
        &mut self,
        kept: Kept,
        bytes: &[u8],
        about: Option<u32>,
        sectors: usize,
    ) -> Option<u32> {
        let shelf = self.shelf();
        let mut writing = shelf.write(&mut self.flash, kept, bytes, about).unwrap();
        let is_done = (0..sectors).any(|_| writing.step(&mut self.flash).unwrap());
        is_done.then(|| writing.number())
    }

    fn write_both(&mut self, short: &[u8], long: &[u8]) {
        let about = self.write(Kept::Long, long, None, 99);
        assert!(about.is_some());
        assert!(self.write(Kept::Short, short, about, 99).is_some());
    }

    fn choice(&mut self) -> Option<Vec<u8>> {
        self.shelf().choice(&mut self.flash).unwrap()
    }

    /// What is outside the partition.
    fn around(&mut self) -> (Vec<u8>, Vec<u8>) {
        let (mut before, mut after) = (vec![0; 0x8000], vec![0; 0x4_0000 - (NVS + SIZE) as usize]);
        self.flash.read(0x8000, &mut before).unwrap();
        self.flash.read(NVS + SIZE, &mut after).unwrap();
        (before, after)
    }
}

fn some(length: usize, version: u8) -> Vec<u8> {
    let bytes = (0..length).map(|i| (i as u8).wrapping_mul(31) ^ (i >> 8) as u8 ^ version);
    bytes.collect()
}

#[test]
fn the_last_two_written_are_read() {
    let mut flash = Flash::new(2, SIZE);
    let around = flash.around();
    assert_eq!(flash.read(), None);
    for (version, length) in [0, 1, 4096 - HEAD, 4096, SHORT - HEAD, 9]
        .into_iter()
        .enumerate()
    {
        let version = version as u8;
        let (short, long) = (some(length, version), some(LONG - HEAD, version));
        flash.write_both(&short, &long);
        assert_eq!(flash.read(), Some((short, long.clone())));
        // Another text about the same ones.
        let short = some(length, version + 100);
        assert!(flash.write(Kept::Short, &short, None, 99).is_some());
        assert_eq!(flash.read(), Some((short, long)));
    }
    assert!(around == flash.around(), "it wrote outside its partition");
}

#[test]
fn a_power_cut_leaves_the_two_before() {
    let mut flash = Flash::new(2, SIZE);
    let mut before = None;
    for version in 0..4 {
        let (short, long) = (some(9000, version), some(LONG - HEAD, version));
        for sectors in 0..LONG / 4096 {
            assert_eq!(flash.write(Kept::Long, &long, None, sectors), None);
            assert_eq!(flash.read(), before, "after {sectors} sectors");
        }
        // Twice, as the start after a power cut writes a new long one again.
        for _ in 0..2 {
            let about = flash.write(Kept::Long, &long, None, 99);
            assert_eq!(flash.read(), before, "with only the long one");
            for sectors in 0..3 {
                assert_eq!(flash.write(Kept::Short, &short, about, sectors), None);
                assert_eq!(
                    flash.read(),
                    before,
                    "after {sectors} sectors of the short one"
                );
            }
        }
        // Another text about the old one still goes with it.
        if let Some((text, designs)) = &mut before {
            text.push(1);
            assert!(flash.write(Kept::Short, text, None, 99).is_some());
            assert_eq!(flash.read(), Some((text.clone(), designs.clone())));
        }
        flash.write_both(&short, &long);
        before = Some((short, long));
    }
}

#[test]
fn a_damaged_one_does_not_count() {
    let mut flash = Flash::new(2, SIZE);
    let (old, new, long) = (some(5000, 1), some(5000, 2), some(5000, 3));
    flash.write_both(&old, &long);
    flash.write(Kept::Short, &new, None, 99);
    let second = NVS + PLACE;
    flash.flash.write(second + 4500, &[0]).unwrap();
    assert_eq!(flash.read(), Some((old, long)));
    flash.flash.write(NVS + 100, &[0; 4]).unwrap();
    assert_eq!(flash.read(), None);
}

#[test]
fn a_damaged_last_one_is_written_over_first() {
    let mut flash = Flash::new(2, SIZE);
    let both = [1, 2].map(|version| (some(5000, version), some(LONG - HEAD, version)));
    for (short, long) in &both {
        flash.write_both(short, long);
    }
    // The power went while the last short one's first sector was written: its head is there.
    flash.flash.write(NVS + PLACE + 2000, &[0; 64]).unwrap();
    let before = Some(both[0].clone());
    assert_eq!(flash.read(), before);
    let (short, long) = (some(6000, 3), some(LONG - HEAD, 3));
    let about = flash.write(Kept::Long, &long, None, 99);
    assert_eq!(flash.read(), before);
    assert_eq!(flash.write(Kept::Short, &short, about, 1), None);
    assert_eq!(flash.read(), before);
    assert!(flash.write(Kept::Short, &short, about, 99).is_some());
    assert_eq!(flash.read(), Some((short, long)));
}

#[test]
fn what_is_too_long_is_refused() {
    let mut flash = Flash::new(2, SIZE);
    let shelf = flash.shelf();
    for (kept, room) in [(Kept::Short, SHORT), (Kept::Long, LONG)] {
        assert_eq!(shelf.most(kept), room - HEAD);
        let bytes = some(room - HEAD + 1, 0);
        let refused = shelf.write(&mut flash.flash, kept, &bytes, None).err();
        assert_eq!(refused, Some(Fault::WrongSize));
    }
}

#[test]
fn flash_without_room_has_no_shelf() {
    for (subtype, size) in [(1, SIZE), (0x82, SIZE), (2, 0x6000), (2, 0x1_8000)] {
        let mut flash = Flash::new(subtype, size);
        assert!(Shelf::find(&mut flash.flash).unwrap().is_none());
    }
}

#[test]
fn a_choice_is_kept_beside_the_pages() {
    let mut flash = Flash::new(2, SIZE);
    let around = flash.around();
    assert_eq!(
        flash.choice(),
        None,
        "what something else wrote is no choice"
    );
    let mut expected = None;
    for version in 0..5 {
        let (short, long) = (some(SHORT - HEAD, version), some(LONG - HEAD, version));
        flash.write_both(&short, &long);
        assert_eq!(flash.choice(), expected);
        let choice = some(9, version);
        assert!(flash.write(Kept::Choice, &choice, None, 1).is_some());
        expected = Some(choice);
        assert_eq!(flash.choice(), expected);
        assert_eq!(flash.read(), Some((short, long)));
    }
    assert!(flash.around() == around);
}

#[test]
fn a_damaged_choice_leaves_the_one_before() {
    let mut flash = Flash::new(2, SIZE);
    let places = [0, PLACE].map(|place| NVS + place + SHORT as u32);
    for choice in [&b"first"[..], b"second"] {
        assert!(flash.write(Kept::Choice, choice, None, 1).is_some());
    }
    // A bit of the second one's text, then of the first one's.
    for (at, left) in places
        .into_iter()
        .rev()
        .zip([Some(b"first".to_vec()), None])
    {
        flash.flash.write(at + HEAD as u32, &[0; 4]).unwrap();
        assert_eq!(flash.choice(), left);
    }
    // The next one is whole again, and the one after that keeps it until it is written.
    for choice in [&b"third"[..], b"fourth", b"fifth"] {
        assert!(flash.write(Kept::Choice, choice, None, 1).is_some());
        assert_eq!(flash.choice().as_deref(), Some(choice));
    }
}

#[test]
fn the_smallest_partition_has_room_for_all() {
    let mut flash = Flash::new(2, 0x2_2000);
    let (short, long) = (some(SHORT - HEAD, 1), some(36 * 1024 - HEAD, 1));
    assert!(flash.write(Kept::Choice, b"ikea", None, 1).is_some());
    flash.write_both(&short, &long);
    flash.write_both(&short, &long);
    assert_eq!(flash.choice().as_deref(), Some(&b"ikea"[..]));
    assert_eq!(flash.read(), Some((short, long)));
}

#[test]
fn a_firmware_can_write_the_sectors_itself() {
    let mut flash = Flash::new(2, SIZE);
    let (short, long) = (some(5_000, 1), some(9_000, 2));
    let around = flash.around();
    let shelf = flash.shelf();
    let mut about = None;
    for (kept, bytes) in [(Kept::Long, &long), (Kept::Short, &short)] {
        let mut writing = shelf.write(&mut flash.flash, kept, bytes, about).unwrap();
        let mut is_done = false;
        while !is_done {
            let step = writing.step_with(|sector| {
                assert!(sector.at.is_multiple_of(4096));
                assert!((NVS..NVS + SIZE).contains(&sector.at));
                flash.flash.erase(sector.at, sector.at + 4096).unwrap();
                flash.flash.write(sector.at, &sector.bytes).unwrap();
                Ok(())
            });
            is_done = step.unwrap();
        }
        about = Some(writing.number());
    }
    assert_eq!(flash.read(), Some((short, long)));
    assert_eq!(flash.around(), around);
}
