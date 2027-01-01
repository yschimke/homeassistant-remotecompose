//! What the firmware printed, in this run and the last, in memory that a reset doesn't clear.
//!
//! Each run has half of the memory, and keeps the newest that fits. As in [`record`](crate::record),
//! what is there at the start can be anything.
use core::fmt::{self, Write};

use portable_atomic::{AtomicU32, Ordering::Relaxed};

/// The words a log takes.
pub const WORDS: usize = HEAD + 2 * HALF;

const MAGIC: u32 = 0x6c6f_6731;
/// The magic, and which half is this run's.
const HEAD: usize = 2;
const NAME_WORDS: usize = 8;
const TEXT_WORDS: usize = 700;
/// How many bytes were written, the build's name, and the text, which goes round.
const HALF: usize = 1 + NAME_WORDS + TEXT_WORDS;
const TEXT: usize = TEXT_WORDS * 4;
/// The most one line takes: a panic can bring all registers.
const LINE: usize = 800;

/// Which run's lines.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Run {
    /// The one before.
    Last,
    /// This one.
    This,
}

/// A log being kept.
#[derive(Clone, Copy)]
pub struct Log<'a>(&'a [AtomicU32; WORDS]);

struct Half<'a> {
    count: &'a AtomicU32,
    name: &'a [AtomicU32],
    text: &'a [AtomicU32],
}

impl<'a> Log<'a> {
    /// A log in `words`.
    pub const fn new(words: &'a [AtomicU32; WORDS]) -> Self {
        Self(words)
    }

    /// Makes what is there the last run's, and starts this one's. `build` is what the firmware calls
    /// itself, of which 32 bytes are kept.
    pub fn start(self, build: &str) {
        let [magic, which, ..] = self.0;
        let is_ours = magic.load(Relaxed) == MAGIC && which.load(Relaxed) < 2;
        // Whatever resets in between, there is either all of the old state or none.
        magic.store(0, Relaxed);
        if !is_ours {
            self.0.iter().for_each(|word| word.store(0, Relaxed));
        }
        which.store(which.load(Relaxed) ^ 1, Relaxed);
        if let Some(half) = self.half(Run::This) {
            half.count.store(0, Relaxed);
            half.name.iter().for_each(|word| word.store(0, Relaxed));
            for (at, byte) in build.bytes().take(NAME_WORDS * 4).enumerate() {
                put(half.name, at, byte);
            }
        }
        magic.store(MAGIC, Relaxed);
    }

    /// Adds a line, with how long the firmware has run. Only for a caller that nothing else can
    /// write beside: see [`line_in`](Self::line_in).
    pub fn line(self, ms: u64, text: fmt::Arguments<'_>) {
        self.line_in(ms, text, |work| work());
    }

    /// As [`line`](Self::line), for callers that may write at the same time. `alone` runs what it is
    /// given while no other caller's runs, and is called for a few bytes at a time: a screen that is
    /// fed by interrupts can't wait for a whole line, as this memory is slow. Whoever reads meanwhile
    /// may find the end of the line not there yet.
    pub fn line_in(self, ms: u64, text: fmt::Arguments<'_>, alone: impl Fn(&mut dyn FnMut())) {
        let Some(half) = self.half(Run::This) else {
            return;
        };
        let mut length = Length(0);
        let _ = write!(length, "{}.{:03} {text}", ms / 1000, ms % 1000);
        let end = length.0.min(LINE);
        let mut start = 0;
        alone(&mut || {
            start = half.count.load(Relaxed);
            half.count
                .store(past(start, end.saturating_add(1)), Relaxed);
        });
        let mut line = Line {
            half,
            alone,
            start,
            at: 0,
            end,
            piece: [0; PIECE],
            filled: 0,
        };
        // It fails when the line is too long, and what fits is there by then.
        let _ = write!(line, "{}.{:03} {text}", ms / 1000, ms % 1000);
        // What it says may have become shorter since it was measured.
        while line.at < line.end {
            line.push(b' ');
        }
        line.push(b'\n');
        line.flush();
    }

    /// What the build that ran called itself. Bytes that aren't text can be from a damaged log.
    pub fn build(self, run: Run) -> impl Iterator<Item = u8> {
        let name = self.half(run).map(|half| half.name).unwrap_or_default();
        (0..NAME_WORDS * 4)
            .map_while(|at| get(name, at))
            .take_while(|byte| *byte != 0)
    }

    /// The lines of a run that are still there, oldest first.
    pub fn text(self, run: Run) -> impl Iterator<Item = u8> {
        let half = self.half(run);
        let count = half.as_ref().map_or(0, |half| half.count.load(Relaxed));
        let count = usize::try_from(count).unwrap_or_default();
        let text = half.map(|half| half.text).unwrap_or_default();
        let start = count.saturating_sub(TEXT);
        // The oldest line has lost its start, unless nothing is lost.
        let mut is_whole = start == 0;
        (start..count)
            .map_while(|at| get(text, at % TEXT))
            .filter(move |byte| {
                let was_whole = is_whole;
                is_whole |= *byte == b'\n';
                was_whole
            })
    }

    fn half(self, run: Run) -> Option<Half<'a>> {
        let (head, halves) = self.0.split_at_checked(HEAD)?;
        let this = usize::try_from(head.get(1)?.load(Relaxed)).ok()?;
        let which = match run {
            Run::This => this,
            Run::Last => this ^ 1,
        };
        let (count, rest) = halves.as_chunks::<HALF>().0.get(which)?.split_first()?;
        let (name, text) = rest.split_at_checked(NAME_WORDS)?;
        Some(Half { count, name, text })
    }
}

/// The count after `more` bytes than `count`. At the end of the numbers, it goes on from as far on as
/// keeps its place.
fn past(count: u32, more: usize) -> u32 {
    let more = u32::try_from(more).unwrap_or_default();
    count.checked_add(more).unwrap_or_else(|| {
        let over = count.wrapping_add(more);
        ROUND.saturating_add(over)
    })
}

/// A count that is past the first round, and at the place that follows `u32::MAX`.
const ROUND: u32 = TEXT as u32 + ((u32::MAX % TEXT as u32) + 1) % TEXT as u32;
/// How many bytes are written at once.
const PIECE: usize = 16;

/// How many bytes a line takes.
struct Length(usize);

impl Write for Length {
    fn write_str(&mut self, text: &str) -> fmt::Result {
        self.0 = self.0.saturating_add(text.len());
        Ok(())
    }
}

/// A line being written, in the place that was kept for it.
struct Line<'a, A> {
    half: Half<'a>,
    alone: A,
    start: u32,
    at: usize,
    /// Where its line break goes.
    end: usize,
    /// What comes before `at`, and isn't there yet.
    piece: [u8; PIECE],
    filled: usize,
}

impl<A: Fn(&mut dyn FnMut())> Line<'_, A> {
    fn push(&mut self, byte: u8) {
        if let Some(place) = self.piece.get_mut(self.filled) {
            *place = byte;
            self.filled = self.filled.saturating_add(1);
            self.at = self.at.saturating_add(1);
        }
        if self.filled == PIECE {
            self.flush();
        }
    }

    fn flush(&mut self) {
        let from = self.at.saturating_sub(self.filled);
        let piece = self.piece.get(..self.filled).unwrap_or_default();
        (self.alone)(&mut || {
            for (at, byte) in (from..).zip(piece) {
                if let Ok(at) = usize::try_from(past(self.start, at)) {
                    put(self.half.text, at % TEXT, *byte);
                }
            }
        });
        self.filled = 0;
    }
}

impl<A: Fn(&mut dyn FnMut())> Write for Line<'_, A> {
    fn write_str(&mut self, text: &str) -> fmt::Result {
        for byte in text.bytes() {
            if self.at >= self.end {
                return Err(fmt::Error);
            }
            self.push(if byte == b'\n' { b' ' } else { byte });
        }
        Ok(())
    }
}

fn put(words: &[AtomicU32], at: usize, byte: u8) {
    if let Some(word) = words.get(at / 4) {
        let mut bytes = word.load(Relaxed).to_le_bytes();
        if let Some(place) = bytes.get_mut(at % 4) {
            *place = byte;
        }
        word.store(u32::from_le_bytes(bytes), Relaxed);
    }
}

fn get(words: &[AtomicU32], at: usize) -> Option<u8> {
    let bytes = words.get(at / 4)?.load(Relaxed).to_le_bytes();
    bytes.get(at % 4).copied()
}
