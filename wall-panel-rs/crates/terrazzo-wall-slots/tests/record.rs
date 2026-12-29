//! What one run leaves for the next.
use portable_atomic::{AtomicU32, Ordering::Relaxed};
use terrazzo_wall_slots::record::{CRASHES, Mode, Record, Start, WORDS};

fn memory(word: u32) -> [AtomicU32; WORDS] {
    [const { AtomicU32::new(0) }; WORDS].map(|zero| {
        zero.store(word, Relaxed);
        zero
    })
}

#[test]
fn memory_no_run_wrote_holds_nothing() {
    for word in [0, u32::MAX, 0x7472_6961] {
        let nothing = Start {
            mode: Mode::Normal,
            crashes: 0,
            last: None,
        };
        assert_eq!(Record::new(&memory(word)).start(), nothing);
    }
}

#[test]
fn the_next_run_reads_the_steps_and_the_reason() {
    let memory = memory(u32::MAX);
    let record = Record::new(&memory);
    record.start();
    record.step(0, 3);
    record.step(1, 1);
    record.step(1, 2);
    record.stop(format_args!("panicked at ui.rs:{}:\nno touch", 44));

    let last = record.start().last.unwrap();
    assert_eq!(last.steps, [3, 2]);
    assert_eq!(last.reason(), "panicked at ui.rs:44: no touch");
}

#[test]
fn a_run_that_hung_leaves_its_steps() {
    let memory = memory(0);
    let record = Record::new(&memory);
    record.start();
    record.step(0, 5);
    assert_eq!(record.steps(), [5, 0]);

    let last = record.start().last.unwrap();
    assert_eq!((last.steps, last.reason()), ([5, 0], ""));
    assert_eq!(record.start().last.unwrap().steps, [0, 0]);
}

#[test]
fn the_first_reason_stays() {
    let memory = memory(0);
    let record = Record::new(&memory);
    record.start();
    record.stop(format_args!("first"));
    record.stop(format_args!("second"));
    assert_eq!(record.start().last.unwrap().reason(), "first");
}

#[test]
fn a_long_reason_is_cut_between_characters() {
    let memory = memory(0);
    let record = Record::new(&memory);
    record.start();
    record.stop(format_args!("a{}", "é".repeat(500)));
    let last = record.start().last.unwrap();
    assert_eq!(last.reason(), format!("a{}", "é".repeat(127)));
}

#[test]
fn a_damaged_record_is_not_read() {
    for damaged in 0..7 {
        let memory = memory(0);
        let record = Record::new(&memory);
        record.start();
        record.stop(format_args!("reason"));
        memory[damaged].store(u32::MAX, Relaxed);
        assert_eq!(record.start().last, None, "word {damaged}");
    }
}

#[test]
fn a_track_there_isnt_is_ignored() {
    let memory = memory(0);
    let record = Record::new(&memory);
    record.start();
    record.step(2, 9);
    let last = record.start().last.unwrap();
    assert_eq!((last.steps, last.reason()), ([0, 0], ""));
}

#[test]
fn repeated_crashes_end_in_safe_mode() {
    let memory = memory(0);
    let record = Record::new(&memory);
    assert_eq!(record.start().mode, Mode::Normal);
    for crashes in 1..CRASHES {
        let start = record.start();
        assert_eq!((start.mode, start.crashes), (Mode::Normal, crashes));
    }
    // It stays there, also if that crashes.
    for _ in 0..500 {
        assert_eq!(record.start().mode, Mode::Safe);
    }
    // Until someone asks.
    record.restart(Mode::Normal);
    let start = record.start();
    assert_eq!((start.mode, start.crashes), (Mode::Normal, 0));
}

#[test]
fn crashes_far_apart_dont_count_together() {
    let memory = memory(0);
    let record = Record::new(&memory);
    record.start();
    for _ in 0..10 {
        let start = record.start();
        assert_eq!((start.mode, start.crashes), (Mode::Normal, 1));
        record.steady();
    }
}

#[test]
fn a_restart_can_ask_for_safe_mode() {
    let memory = memory(0);
    let record = Record::new(&memory);
    record.start();
    record.restart(Mode::Safe);
    let start = record.start();
    assert_eq!((start.mode, start.crashes), (Mode::Safe, 0));
    // Once: a crash there is one crash.
    assert_eq!(record.start().mode, Mode::Normal);
}
