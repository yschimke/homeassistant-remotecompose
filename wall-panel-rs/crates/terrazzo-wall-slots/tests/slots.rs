//! The way back, on flash in memory and with the bootloader's choice of a slot.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::unwrap_used
)]

use std::sync::{Mutex, MutexGuard, PoisonError};

use esp_bootloader_esp_idf::partitions::{
    AppPartitionSubType, Error, FlashStorage, PartitionEntry, PartitionTable,
};
use md5::{Digest, Md5};
use terrazzo_wall_slots::{Fault, select_previous};

const TABLE: u32 = 0x8000;
const OTADATA: u32 = 0x9000;
const SLOTS: [u32; 2] = [0x1_0000, 0x2_0000];
const SLOT_SIZE: u32 = 0x1_0000;

const BLANK: u32 = u32::MAX;
const NEW: u32 = 0;
const PENDING: u32 = 1;
const VALID: u32 = 2;
const ABORTED: u32 = 4;
const UNDEFINED: u32 = u32::MAX;

/// Type, subtype, offset and size.
type Partition = (u8, u8, u32, u32);

/// What a panel that takes updates has, with a subtype that ESP-IDF doesn't know.
const PARTITIONS: [Partition; 5] = [
    (1, 0, OTADATA, 0x2000),
    (1, 1, 0xB000, 0x1000),
    (0, 0x10, SLOTS[0], SLOT_SIZE),
    (0, 0x11, SLOTS[1], SLOT_SIZE),
    (1, 0x99, 0x3_0000, 0x1000),
];

struct Panel {
    flash: FlashStorage<'static>,
    /// The mock's memory is one for the whole process.
    _alone: MutexGuard<'static, ()>,
}

impl Panel {
    /// Both slots hold an app, and `otadata` these sequence numbers and states.
    fn new(partitions: &[Partition], otadata: [(u32, u32); 2]) -> Self {
        static ALONE: Mutex<()> = Mutex::new(());
        let alone = ALONE.lock().unwrap_or_else(PoisonError::into_inner);
        let mut panel = Panel {
            flash: FlashStorage::new(),
            _alone: alone,
        };
        panel.flash.erase(0, 0x4_0000).unwrap();
        let mut table = Vec::new();
        for &(kind, subtype, offset, size) in partitions {
            table.extend([0xAA, 0x50, kind, subtype]);
            table.extend(offset.to_le_bytes());
            table.extend(size.to_le_bytes());
            table.extend([0; 20]);
        }
        let hash = Md5::digest(&table);
        table.extend([0xEB, 0xEB]);
        table.extend([0xFF; 14]);
        table.extend(hash);
        panel.flash.write(TABLE, &table).unwrap();
        for (i, (sequence, state)) in otadata.into_iter().enumerate() {
            panel.set_entry(i, sequence, state);
        }
        for slot in 0..2 {
            panel.install(slot, &app(&[0x100, 0x2000]));
        }
        panel
    }

    fn install(&mut self, slot: usize, app: &[u8]) {
        self.flash.write(SLOTS[slot], app).unwrap();
    }

    fn entry(&mut self, i: usize) -> [u8; 32] {
        let mut entry = [0; 32];
        let at = OTADATA + 0x1000 * i as u32;
        self.flash.read(at, &mut entry).unwrap();
        entry
    }

    fn set_entry(&mut self, i: usize, sequence: u32, state: u32) {
        let mut entry = [0xFF; 32];
        if sequence != BLANK {
            entry[..4].copy_from_slice(&sequence.to_le_bytes());
            entry[24..28].copy_from_slice(&state.to_le_bytes());
            entry[28..].copy_from_slice(&crc(sequence).to_le_bytes());
        }
        let at = OTADATA + 0x1000 * i as u32;
        self.flash.write(at, &entry).unwrap();
    }

    fn state(&mut self, i: usize) -> u32 {
        word(&self.entry(i)[24..28])
    }

    /// The entry ESP-IDF's bootloader goes by, if any.
    fn active(&mut self) -> Option<usize> {
        let usable = |entry: [u8; 32]| {
            let sequence = word(&entry[..4]);
            let failed = [3, ABORTED].contains(&word(&entry[24..28]));
            (sequence != BLANK && !failed && word(&entry[28..]) == crc(sequence))
                .then_some(sequence)
        };
        let sequences = [self.entry(0), self.entry(1)].map(usable);
        let newest = sequences.into_iter().flatten().max()?;
        sequences.iter().position(|&s| s == Some(newest))
    }

    /// Starts ESP-IDF's bootloader and returns the slot it picks. `rollback` is
    /// `CONFIG_BOOTLOADER_APP_ROLLBACK_ENABLE`: an app that didn't call itself good on its first
    /// boot gets no second.
    fn boot(&mut self, rollback: bool) -> usize {
        for i in 0..2 {
            if rollback && self.state(i) == PENDING {
                let sequence = word(&self.entry(i)[..4]);
                self.set_entry(i, sequence, ABORTED);
            }
        }
        let Some(active) = self.active() else {
            return 0;
        };
        let sequence = word(&self.entry(active)[..4]);
        if rollback && self.state(active) == NEW {
            self.set_entry(active, sequence, PENDING);
        }
        (sequence as usize - 1) % 2
    }

    /// An update over the network, from the firmware in the other slot.
    fn update(&mut self, slot: usize) {
        let active = self.active();
        let last = active.map_or(0, |i| word(&self.entry(i)[..4]));
        let next = (last + 1..).find(|s| (*s as usize - 1) % 2 == slot);
        let entry = active.map_or(0, |i| 1 - i);
        self.set_entry(entry, next.unwrap(), NEW);
    }

    fn select_previous(&mut self, booted: usize) -> Result<AppPartitionSubType, Fault> {
        let find = |table: &PartitionTable<'_>| -> Result<Option<PartitionEntry>, Error> {
            Ok(table.iter().find(|p| p.offset() == SLOTS[booted]))
        };
        select_previous(&mut self.flash, find)
    }
}

fn word(bytes: &[u8]) -> u32 {
    u32::from_le_bytes(bytes.try_into().unwrap())
}

/// `bootloader_common_ota_select_crc`.
fn crc(sequence: u32) -> u32 {
    !sequence.to_le_bytes().iter().fold(0, |crc, &byte| {
        (0..8).fold(crc ^ u32::from(byte), |crc, _| {
            (crc >> 1) ^ (0xEDB8_8320 * (crc & 1))
        })
    })
}

/// An ESP32-S3 app with segments of these lengths.
fn app(segments: &[u32]) -> Vec<u8> {
    let mut app = vec![0; 24];
    app[0] = 0xE9;
    app[1] = segments.len() as u8;
    app[12] = 9;
    for &length in segments {
        app.extend(0x3C00_0020_u32.to_le_bytes());
        app.extend(length.to_le_bytes());
        let data = app.len();
        app.resize(data + length.min(SLOT_SIZE / 4) as usize, 0);
    }
    app[32..36].copy_from_slice(&0xABCD_5432_u32.to_le_bytes());
    app
}

#[test]
fn the_checksum_is_the_bootloaders() {
    // From the bootloader crate's own tests.
    assert_eq!(crc(1).to_le_bytes(), [154, 152, 67, 71]);
    assert_eq!(crc(2).to_le_bytes(), [116, 55, 246, 85]);
}

#[test]
fn the_boot_after_a_trial_is_the_old_firmware() {
    let histories = [
        // Fresh from USB, never updated.
        [(BLANK, 0), (BLANK, 0)],
        [(1, UNDEFINED), (BLANK, 0)],
        [(1, VALID), (2, VALID)],
        [(3, UNDEFINED), (2, UNDEFINED)],
        [(8, VALID), (7, ABORTED)],
        // The old firmware runs because an update before failed.
        [(8, ABORTED), (7, VALID)],
    ];
    for history in histories {
        for rollback in [false, true] {
            let mut panel = Panel::new(&PARTITIONS, history);
            let old = panel.boot(rollback);
            // More than once: a trial leaves the panel ready for the next.
            for _ in 0..3 {
                let trial = 1 - old;
                panel.update(trial);
                assert_eq!(panel.boot(rollback), trial, "{history:?}");
                assert!(panel.select_previous(trial).is_ok(), "{history:?}");
                for _ in 0..3 {
                    assert_eq!(panel.boot(rollback), old, "{history:?} {rollback}");
                }
            }
        }
    }
}

#[test]
fn a_bootloader_with_rollback_goes_back_by_itself() {
    let mut panel = Panel::new(&PARTITIONS, [(1, VALID), (BLANK, 0)]);
    panel.update(1);
    // The trial stopped before it did anything.
    assert_eq!([panel.boot(true), panel.boot(true)], [1, 0]);
    drop(panel);
    // Without it, the same slot comes up again: only USB helps then.
    let mut panel = Panel::new(&PARTITIONS, [(1, VALID), (BLANK, 0)]);
    panel.update(1);
    assert_eq!([panel.boot(false), panel.boot(false)], [1, 1]);
}

/// ESP-IDF skips a firmware whose entry says it failed, and one that runs without having called
/// itself good can't install another.
#[test]
fn with_rollback_a_trial_can_be_repeated() {
    let mut panel = Panel::new(&PARTITIONS, [(1, VALID), (BLANK, 0)]);
    // The first one stopped before it selected anything.
    panel.update(1);
    assert_eq!([panel.boot(true), panel.boot(true)], [1, 0]);
    assert_eq!([panel.state(0), panel.state(1)], [VALID, ABORTED]);
    for _ in 0..4 {
        panel.update(1);
        assert_eq!(panel.boot(true), 1);
        let trial = panel.active().unwrap();
        assert_eq!(panel.state(trial), PENDING);

        assert_eq!(panel.select_previous(1), Ok(AppPartitionSubType::Ota0));
        let old = panel.active().unwrap();
        assert_ne!(old, trial);
        assert_eq!([panel.state(old), panel.state(trial)], [VALID, PENDING]);
        for _ in 0..3 {
            assert_eq!(panel.boot(true), 0);
            // The trial's entry is the one that the next update writes.
            assert_eq!([panel.state(old), panel.state(trial)], [VALID, ABORTED]);
        }
    }
}

#[test]
fn an_old_firmware_marked_as_failed_still_starts() {
    let mut panel = Panel::new(&PARTITIONS, [(1, ABORTED), (2, NEW)]);
    assert_eq!(panel.boot(true), 1);
    assert_eq!(panel.select_previous(1), Ok(AppPartitionSubType::Ota0));
    assert_eq!(panel.boot(true), 0);
}

#[test]
fn doing_it_twice_changes_nothing() {
    let mut panel = Panel::new(&PARTITIONS, [(1, VALID), (2, NEW)]);
    assert!(panel.select_previous(1).is_ok());
    let entries = [panel.entry(0), panel.entry(1)];
    assert!(panel.select_previous(1).is_ok());
    assert_eq!([panel.entry(0), panel.entry(1)], entries);
}

#[test]
fn a_slot_without_an_app_is_not_selected() {
    let good = app(&[0x100, 0x2000]);
    let with = |at: usize, byte: u8| {
        let mut app = good.clone();
        app[at] = byte;
        app
    };
    let bad = [
        ("blank", vec![0xFF; 64]),
        ("zeroed", vec![0; 64]),
        ("no segments", with(1, 0)),
        ("too many segments", with(1, 17)),
        ("another chip", with(12, 5)),
        ("no description", with(32, 0)),
        ("longer than the slot", app(&[0x100, SLOT_SIZE])),
        ("length overflows", app(&[0x100, u32::MAX - 3])),
    ];
    for (what, app) in bad {
        let mut panel = Panel::new(&PARTITIONS, [(1, VALID), (2, NEW)]);
        panel.install(0, &app);
        let entries = [panel.entry(0), panel.entry(1)];
        assert_eq!(panel.select_previous(1), Err(Fault::NotAnApp), "{what}");
        assert_eq!([panel.entry(0), panel.entry(1)], entries, "{what}");
    }
}

#[test]
fn it_takes_two_slots_and_otadata() {
    let without = |i: usize| {
        let mut partitions = PARTITIONS.to_vec();
        partitions.remove(i);
        partitions
    };
    let cases = [
        (without(2), Fault::NoOtherSlot),
        (without(3), Fault::NoOtherSlot),
        (without(0), Fault::Flash(Error::Invalid)),
        (
            [&PARTITIONS[..], &[(0, 0x12, 0x3_1000, 0x1000)]].concat(),
            Fault::NoOtherSlot,
        ),
    ];
    for (partitions, fault) in cases {
        let mut panel = Panel::new(&partitions, [(1, VALID), (2, NEW)]);
        assert_eq!(panel.select_previous(1), Err(fault), "{partitions:x?}");
    }
}
