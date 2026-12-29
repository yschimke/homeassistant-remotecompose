//! What one run prints and the next can read.
#![allow(clippy::arithmetic_side_effects, clippy::unwrap_used)]
use portable_atomic::{AtomicU32, Ordering::Relaxed};
use terrazzo_wall_slots::log::{Log, Run, WORDS};

fn memory(word: u32) -> [AtomicU32; WORDS] {
    [const { AtomicU32::new(0) }; WORDS].map(|zero| {
        zero.store(word, Relaxed);
        zero
    })
}

fn text(log: Log<'_>, run: Run) -> String {
    String::from_utf8(log.text(run).collect()).unwrap()
}

fn build(log: Log<'_>, run: Run) -> String {
    String::from_utf8(log.build(run).collect()).unwrap()
}

#[test]
fn memory_no_run_wrote_is_empty() {
    for word in [0, 1, u32::MAX, 0x6c6f_6731] {
        let memory = memory(word);
        let log = Log::new(&memory);
        log.start("a");
        assert_eq!(
            (text(log, Run::Last), build(log, Run::Last)),
            Default::default()
        );
        assert_eq!(
            (text(log, Run::This), build(log, Run::This)),
            (String::new(), "a".into())
        );
    }
}

#[test]
fn the_next_run_reads_the_last_one_only() {
    let memory = memory(0);
    let log = Log::new(&memory);
    for (name, line) in [("one", "first"), ("two", "second"), ("three", "third")] {
        log.start(name);
        log.line(61_007, format_args!("{line}\nrun"));
    }
    assert_eq!(build(log, Run::Last), "two");
    assert_eq!(text(log, Run::Last), "61.007 second run\n");
    assert_eq!(build(log, Run::This), "three");
    assert_eq!(text(log, Run::This), "61.007 third run\n");
}

#[test]
fn the_newest_lines_stay_whole_and_leave_the_last_run_alone() {
    let memory = memory(0);
    let log = Log::new(&memory);
    log.start("quiet");
    log.line(1, format_args!("kept"));
    log.start("chatty");
    for i in 0..5_000 {
        log.line(i, format_args!("line {i}"));
        let text = text(log, Run::This);
        assert!(text.ends_with(&format!(" line {i}\n")));
        assert!(text.lines().all(|line| line.contains(" line ")), "{i}");
        assert!(text.len() <= 2_800);
        assert!(i < 200 || text.len() > 2_750, "{i}: {}", text.len());
    }
    assert_eq!(text(log, Run::Last), "0.001 kept\n");
}

#[test]
fn a_long_line_is_cut_and_a_long_name_too() {
    let memory = memory(0);
    let log = Log::new(&memory);
    log.start(&"n".repeat(50));
    log.line(0, format_args!("{}", "x".repeat(5_000)));
    log.line(0, format_args!("next"));
    assert_eq!(build(log, Run::This).len(), 32);
    let text = text(log, Run::This);
    assert_eq!(text.lines().map(str::len).collect::<Vec<_>>(), [800, 10]);
}

#[test]
fn a_damaged_count_or_text_is_read_without_harm() {
    let memory = memory(0);
    let log = Log::new(&memory);
    log.start("a");
    log.line(0, format_args!("line"));
    memory[2..]
        .iter()
        .for_each(|word| word.store(u32::MAX, Relaxed));
    // Going past the last number there is keeps the lines in order.
    log.line(0, format_args!("before"));
    log.line(0, format_args!("after"));
    assert!(log.text(Run::This).count() <= 2_800);
    let bytes: Vec<u8> = log.text(Run::This).collect();
    assert!(bytes.ends_with(b"0.000 after\n"));
    log.start("b");
    assert!(log.build(Run::Last).count() <= 32);
}
