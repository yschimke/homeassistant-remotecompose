//! What one trial leaves for the next.
use portable_atomic::{AtomicU32, Ordering::Relaxed};
use terrazzo_wall_slots::record::{Record, WORDS};

fn memory(word: u32) -> [AtomicU32; WORDS] {
    [const { AtomicU32::new(0) }; WORDS].map(|zero| {
        zero.store(word, Relaxed);
        zero
    })
}

#[test]
fn memory_no_trial_wrote_holds_nothing() {
    for word in [0, u32::MAX, 0x7472_6961] {
        assert_eq!(Record::new(&memory(word)).take(), None);
    }
}

#[test]
fn the_next_trial_reads_the_steps_and_the_reason() {
    let memory = memory(u32::MAX);
    let record = Record::new(&memory);
    record.take();
    record.step(0, 3);
    record.step(1, 1);
    record.step(1, 2);
    record.stop(format_args!("panicked at ui.rs:{}:\nno touch", 44));

    let last = record.take().unwrap();
    assert_eq!(last.steps, [3, 2]);
    assert_eq!(last.reason(), "panicked at ui.rs:44: no touch");
}

#[test]
fn a_trial_that_hung_leaves_its_steps() {
    let memory = memory(0);
    let record = Record::new(&memory);
    record.take();
    record.step(0, 5);

    let last = record.take().unwrap();
    assert_eq!((last.steps, last.reason()), ([5, 0], ""));
    assert_eq!(record.take().unwrap().steps, [0, 0]);
}

#[test]
fn the_first_reason_stays() {
    let memory = memory(0);
    let record = Record::new(&memory);
    record.take();
    record.stop(format_args!("first"));
    record.stop(format_args!("second"));
    assert_eq!(record.take().unwrap().reason(), "first");
}

#[test]
fn a_long_reason_is_cut_between_characters() {
    let memory = memory(0);
    let record = Record::new(&memory);
    record.take();
    record.stop(format_args!("a{}", "é".repeat(500)));
    let last = record.take().unwrap();
    assert_eq!(last.reason(), format!("a{}", "é".repeat(127)));
}

#[test]
fn a_damaged_record_is_not_read() {
    for damaged in 0..5 {
        let memory = memory(0);
        let record = Record::new(&memory);
        record.take();
        record.stop(format_args!("reason"));
        memory[damaged].store(u32::MAX, Relaxed);
        assert_eq!(record.take(), None, "word {damaged}");
    }
}

#[test]
fn a_track_there_isnt_is_ignored() {
    let memory = memory(0);
    let record = Record::new(&memory);
    record.take();
    record.step(2, 9);
    let last = record.take().unwrap();
    assert_eq!((last.steps, last.reason()), ([0, 0], ""));
}
