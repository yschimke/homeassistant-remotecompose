//! Updates and the way back, on flash in memory and with the bootloader's choice of a slot.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::unwrap_used
)]

use std::sync::{Mutex, MutexGuard, PoisonError};

use esp_bootloader_esp_idf::partitions::{Error, FlashStorage, PartitionEntry, PartitionTable};
use md5::Md5;
use sha2::{Digest, Sha256};
use terrazzo_wall_slots::{Fault, Slots, Update, has_to_prove_itself};

const NAME: &str = "wall-panel";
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

/// Ways to have got to the firmware that runs now.
const HISTORIES: [[(u32, u32); 2]; 6] = [
    // Fresh from USB, never updated.
    [(BLANK, 0), (BLANK, 0)],
    [(1, UNDEFINED), (BLANK, 0)],
    [(1, VALID), (2, VALID)],
    [(3, UNDEFINED), (2, UNDEFINED)],
    [(8, VALID), (7, ABORTED)],
    // The old firmware runs because an update before failed.
    [(8, ABORTED), (7, VALID)],
];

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
            panel.install(slot, &app(0x2345, slot as u8));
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

    fn slots(&mut self, booted: usize) -> Result<Slots, Fault> {
        let find = |table: &PartitionTable<'_>| -> Result<Option<PartitionEntry>, Error> {
            Ok(table.iter().find(|p| p.offset() == SLOTS[booted]))
        };
        Slots::find(&mut self.flash, find)
    }

    /// Sends an update from the firmware in `booted`, in uneven pieces.
    fn send(&mut self, booted: usize, app: &[u8]) -> Result<(), Fault> {
        let mut update = self.begin(booted, app, false)?;
        for piece in app.chunks(1460) {
            update.write(&mut self.flash, piece)?;
        }
        update.finish(&mut self.flash)
    }

    fn begin(&mut self, booted: usize, app: &[u8], rehearse: bool) -> Result<Update, Fault> {
        let (length, hash) = (app.len() as u32, Sha256::digest(app).into());
        self.slots(booted)?
            .update(&mut self.flash, length, hash, NAME, rehearse)
    }

    fn confirm(&mut self, booted: usize) {
        let slots = self.slots(booted).unwrap();
        slots.confirm(&mut self.flash).unwrap();
    }

    fn is_on_trial(&mut self, booted: usize) -> bool {
        let slots = self.slots(booted).unwrap();
        slots.is_on_trial(&mut self.flash).unwrap()
    }

    fn otadata(&mut self) -> [[u8; 32]; 2] {
        [self.entry(0), self.entry(1)]
    }

    fn holds(&mut self, slot: usize, app: &[u8]) -> bool {
        let mut held = vec![0; app.len()];
        self.flash.read(SLOTS[slot], &mut held).unwrap();
        held == app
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

/// An ESP32-S3 app of this many bytes, each version with other contents.
fn app(length: usize, version: u8) -> Vec<u8> {
    let mut app: Vec<u8> = (0..length)
        .map(|i| (i as u8).wrapping_mul(31) ^ (i >> 8) as u8 ^ version)
        .collect();
    app[0] = 0xE9;
    app[12..14].copy_from_slice(&[9, 0]);
    app[32..36].copy_from_slice(&0xABCD_5432_u32.to_le_bytes());
    app[80..112].fill(0);
    app[80..80 + NAME.len()].copy_from_slice(NAME.as_bytes());
    app
}

#[test]
fn the_checksum_is_the_bootloaders() {
    // From the bootloader crate's own tests.
    assert_eq!(crc(1).to_le_bytes(), [154, 152, 67, 71]);
    assert_eq!(crc(2).to_le_bytes(), [116, 55, 246, 85]);
}

#[test]
fn a_confirmed_update_stays() {
    for history in HISTORIES {
        let mut panel = Panel::new(&PARTITIONS, history);
        let mut now = panel.boot(true);
        // Again and again, so in both slots.
        for version in 0..5 {
            let app = app(0x5000 + 777 * usize::from(version), version);
            panel.send(now, &app).unwrap();
            assert!(panel.holds(1 - now, &app));
            now = 1 - now;
            assert_eq!(panel.boot(true), now, "{history:?}");
            assert!(panel.is_on_trial(now));
            panel.confirm(now);
            assert!(!panel.is_on_trial(now));
            let settled = panel.otadata();
            panel.confirm(now);
            assert_eq!(panel.otadata(), settled);
            for _ in 0..3 {
                assert_eq!(panel.boot(true), now, "{history:?}");
            }
        }
    }
}

#[test]
fn an_update_that_isnt_confirmed_is_undone_and_can_be_repeated() {
    for history in HISTORIES {
        let mut panel = Panel::new(&PARTITIONS, history);
        let old = panel.boot(true);
        for version in 0..5 {
            panel.send(old, &app(0x3000, version)).unwrap();
            assert_eq!(panel.boot(true), 1 - old, "{history:?}");
            // It crashes, hangs, or is switched off.
            for _ in 0..3 {
                assert_eq!(panel.boot(true), old, "{history:?}");
                assert!(!panel.is_on_trial(old));
            }
        }
        panel.send(old, &app(0x3000, 9)).unwrap();
        assert_eq!(panel.boot(true), 1 - old);
        panel.confirm(1 - old);
        assert_eq!(panel.boot(true), 1 - old);
    }
}

/// What the panel has gone through: another firmware put this one in a slot whose first try failed.
#[test]
fn the_firmware_that_installed_the_first_one_stays_until_that_is_confirmed() {
    let mut panel = Panel::new(&PARTITIONS, [(1, VALID), (2, ABORTED)]);
    let other = app(0x2345, 0);
    assert_eq!(panel.boot(true), 0);
    panel.update(1);
    assert_eq!(panel.boot(true), 1);

    // On trial, it takes no update: that would overwrite the way back.
    let entries = panel.otadata();
    assert_eq!(panel.send(1, &app(0x3000, 1)), Err(Fault::OnTrial));
    assert_eq!(panel.otadata(), entries);
    assert!(panel.holds(0, &other));
    // A rehearsal is fine.
    let next = app(0x3000, 1);
    let mut rehearsal = panel.begin(1, &next, true).unwrap();
    rehearsal.write(&mut panel.flash, &next).unwrap();
    rehearsal.finish(&mut panel.flash).unwrap();
    assert_eq!(panel.otadata(), entries);
    assert!(panel.holds(0, &other));

    panel.confirm(1);
    panel.send(1, &next).unwrap();
    assert_eq!(panel.boot(true), 0);
    // The second one fails: back to the first.
    assert_eq!(panel.boot(true), 1);
}

#[test]
fn an_update_that_is_cut_off_changes_nothing() {
    let new = app(0x5432, 1);
    for came in [0, 1, 4095, 4096, 0x5000, new.len() - 1] {
        let mut panel = Panel::new(&PARTITIONS, [(1, VALID), (2, ABORTED)]);
        let entries = panel.otadata();
        let mut update = panel.begin(0, &new, false).unwrap();
        update.write(&mut panel.flash, &new[..came]).unwrap();
        assert_eq!(update.missing() as usize, new.len() - came);
        // The connection closes, or the power goes.
        if came % 2 == 0 {
            drop(update);
        } else {
            let finished = update.finish(&mut panel.flash);
            assert_eq!(finished, Err(Fault::WrongLength));
        }
        assert_eq!(panel.otadata(), entries, "{came}");
        assert_eq!([panel.boot(true), panel.boot(true)], [0, 0], "{came}");
        // The next one starts from the beginning.
        panel.send(0, &new).unwrap();
        assert_eq!(panel.boot(true), 1);
    }
}

#[test]
fn power_lost_while_selecting_starts_one_of_the_two() {
    // The entry's sector is erased, and not written yet.
    for history in HISTORIES {
        let mut panel = Panel::new(&PARTITIONS, history);
        let old = panel.boot(true);
        let before = panel.otadata();
        panel.send(old, &app(0x3000, 1)).unwrap();
        let after = panel.otadata();
        let changed: Vec<usize> = (0..2).filter(|&i| before[i] != after[i]).collect();
        assert_eq!(changed.len(), 1, "{history:?}");
        panel.set_entry(changed[0], BLANK, 0);
        assert_eq!(panel.boot(true), old, "{history:?}");
    }
}

#[test]
fn a_wrong_update_is_refused() {
    let good = app(0x4321, 1);
    let with = |at: usize, byte: u8| {
        let mut app = good.clone();
        app[at] = byte;
        app
    };
    let not_ours = [
        ("not an app", with(0, 0)),
        ("another chip", with(12, 5)),
        ("no description", with(32, 0)),
        ("another firmware", with(80, b'x')),
        ("a longer name", with(80 + NAME.len(), b'x')),
        ("too short for a sector", with(0, 0)[..200].to_vec()),
    ];
    for (what, app) in not_ours {
        for rehearse in [false, true] {
            let mut panel = Panel::new(&PARTITIONS, [(1, VALID), (2, VALID)]);
            let running = panel.boot(true);
            let entries = panel.otadata();
            let held = self::app(0x2345, 1 - running as u8);
            let mut update = panel.begin(running, &app, rehearse).unwrap();
            let end = update
                .write(&mut panel.flash, &app)
                .and_then(|()| update.finish(&mut panel.flash));
            assert_eq!(end, Err(Fault::NotThisFirmware), "{what}");
            assert_eq!(panel.otadata(), entries, "{what}");
            assert!(panel.holds(1 - running, &held), "{what}");
        }
    }

    let mut panel = Panel::new(&PARTITIONS, [(1, VALID), (2, ABORTED)]);
    let entries = panel.otadata();
    // Damaged on the way.
    let mut update = panel.begin(0, &good, false).unwrap();
    update
        .write(&mut panel.flash, &with(0x4000, good[0x4000] ^ 1))
        .unwrap();
    assert_eq!(update.finish(&mut panel.flash), Err(Fault::WrongHash));
    // More than was promised.
    let mut update = panel.begin(0, &good, false).unwrap();
    update.write(&mut panel.flash, &good).unwrap();
    let more = update.write(&mut panel.flash, &[0]);
    assert_eq!(more, Err(Fault::WrongLength));
    drop(update);
    // Too large, or nothing.
    for length in [0, 111, SLOT_SIZE + 1, u32::MAX] {
        let slots = panel.slots(0).unwrap();
        let update = slots.update(&mut panel.flash, length, [0; 32], NAME, false);
        assert_eq!(update.err(), Some(Fault::WrongSize), "{length}");
    }
    assert_eq!(panel.otadata(), entries);
    assert_eq!(panel.boot(true), 0);
}

#[test]
fn the_largest_update_fits() {
    let mut panel = Panel::new(&PARTITIONS, [(1, VALID), (BLANK, 0)]);
    let app = app(SLOT_SIZE as usize, 1);
    panel.send(0, &app).unwrap();
    assert!(panel.holds(1, &app));
}

#[test]
fn without_rollback_an_update_stays_either_way() {
    let mut panel = Panel::new(&PARTITIONS, [(1, VALID), (BLANK, 0)]);
    panel.send(0, &app(0x3000, 1)).unwrap();
    assert_eq!([panel.boot(false), panel.boot(false)], [1, 1]);
    panel.confirm(1);
    assert_eq!(panel.boot(false), 1);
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
        assert_eq!(panel.slots(1).err(), Some(fault), "{partitions:x?}");
    }
}

#[test]
fn a_firmware_that_cant_tell_has_to_prove_itself() {
    let mut panel = Panel::new(&PARTITIONS, [(1, VALID), (2, PENDING)]);
    let slots = [panel.slots(0), panel.slots(1)];
    assert_eq!(
        slots.map(|slots| has_to_prove_itself(slots, &mut panel.flash)),
        [false, true]
    );
    let lost = Slots::find(&mut panel.flash, |_| Ok(None));
    assert_eq!(lost.err(), Some(Fault::Lost));
    for (fault, has_to) in [
        (Fault::Lost, true),
        (Fault::Flash(Error::StorageError), true),
        (Fault::NoOtherSlot, false),
    ] {
        assert_eq!(has_to_prove_itself(Err(fault), &mut panel.flash), has_to);
    }
}

/// Run it on what `image.sh` built, before a panel gets it:
/// `WALL_PANEL_IMAGE=… cargo test -- --ignored`.
#[test]
#[ignore = "needs an image"]
fn a_real_image_is_ours() {
    let path = std::env::var_os("WALL_PANEL_IMAGE").unwrap();
    let image = std::fs::read(path).unwrap();
    let slot = 0x38_0000;
    let partitions = [
        (1, 0, OTADATA, 0x2000),
        (0, 0x10, 0x1_0000, slot),
        (0, 0x11, 0x40_0000, slot),
    ];
    let mut panel = Panel::new(&partitions, [(1, VALID), (BLANK, 0)]);
    let slots = Slots::find(&mut panel.flash, |table| {
        Ok(table.iter().find(|entry| entry.offset() == 0x1_0000))
    })
    .unwrap();
    let hash = Sha256::digest(&image).into();
    let length = image.len() as u32;
    let name = "terrazzo-wall-touch-lcd-7";
    let mut update = slots
        .update(&mut panel.flash, length, hash, name, true)
        .unwrap();
    for piece in image.chunks(2048) {
        update.write(&mut panel.flash, piece).unwrap();
    }
    assert_eq!(update.finish(&mut panel.flash), Ok(()));
}
