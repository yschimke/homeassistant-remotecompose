//! What one run of the firmware leaves for the next, in memory that a reset doesn't clear.
//!
//! The memory starts out as anything: after a power cut, or once another firmware has used it. So
//! nothing read from it is trusted before [`Record::start`] has checked it.
use core::fmt::{self, Write};

use portable_atomic::{AtomicU32, Ordering::Relaxed};

/// The words a record takes.
pub const WORDS: usize = STEPS + 1 + TEXT_WORDS;
/// Things that go on side by side, and have steps of their own.
pub const TRACKS: usize = 2;
/// So many runs in a row that end by themselves, and the next one is in safe mode.
pub const CRASHES: u32 = 3;

const MAGIC: [u32; 2] = [0x7472_6961, 0x6c5f_7632];
/// Where the restart that was asked for is, if any.
const ASKED: usize = MAGIC.len();
const CRASHED: usize = ASKED + 1;
const TRACK: usize = CRASHED + 1;
/// Where the steps end.
const STEPS: usize = TRACK + TRACKS;
const TEXT_WORDS: usize = 64;
const TEXT: usize = TEXT_WORDS * 4;
/// Above any step, and any count of crashes.
const SMALL: u32 = 0xFF;

/// A record being kept. Any core can write to it, also while it panics.
#[derive(Clone, Copy)]
pub struct Record<'a>(&'a [AtomicU32; WORDS]);

/// What a run does.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Mode {
    /// All the firmware can do.
    Normal = 1,
    /// Only what it takes to repair it.
    Safe,
}

/// How a run starts.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Start {
    /// As the last run asked, or safe after too many that ended by themselves.
    pub mode: Mode,
    /// How many in a row ended by themselves.
    pub crashes: u32,
    /// What the last run left. `None` after a power cut.
    pub last: Option<Last>,
}

/// What the last run left.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Last {
    /// The last step each track reached.
    pub steps: [u32; TRACKS],
    text: [u8; TEXT],
    len: usize,
}

impl Last {
    /// Why it stopped, on one line. Empty if it never got to say.
    pub fn reason(&self) -> &str {
        let text = self.text.get(..self.len).unwrap_or_default();
        match str::from_utf8(text) {
            Ok(text) => text,
            // Cut in the middle of a character.
            Err(error) => text
                .get(..error.valid_up_to())
                .and_then(|text| str::from_utf8(text).ok())
                .unwrap_or_default(),
        }
    }
}

impl<'a> Record<'a> {
    /// A record in `words`.
    pub const fn new(words: &'a [AtomicU32; WORDS]) -> Self {
        Self(words)
    }

    /// Reads what the last run left, if anything, and starts a new record. Until
    /// [`restart`](Self::restart) or [`steady`](Self::steady), this run counts as a crash.
    pub fn start(self) -> Start {
        let start = self.read().unwrap_or(Start {
            mode: Mode::Normal,
            crashes: 0,
            last: None,
        });
        let (magic, rest) = self.0.split_at(MAGIC.len());
        // The magic goes last, so that a reset in between leaves no half record.
        magic.iter().for_each(|word| word.store(0, Relaxed));
        rest.iter().for_each(|word| word.store(0, Relaxed));
        self.set(CRASHED, start.crashes);
        for (word, magic) in magic.iter().zip(MAGIC) {
            word.store(magic, Relaxed);
        }
        start
    }

    fn read(self) -> Option<Start> {
        let words = self.0.each_ref().map(|word| word.load(Relaxed));
        let (magic, rest) = words.split_first_chunk()?;
        let ([asked, crashes], rest) = rest.split_first_chunk()?;
        let (steps, rest) = rest.split_first_chunk::<TRACKS>()?;
        let (len, words) = rest.split_first()?;
        let len = usize::try_from(*len).ok()?;
        let small = [*asked, *crashes].into_iter().chain(*steps);
        if *magic != MAGIC || small.into_iter().any(|word| word > SMALL) || len > TEXT {
            return None;
        }
        let mut text = [0; TEXT];
        for (bytes, word) in text.as_chunks_mut::<4>().0.iter_mut().zip(words) {
            bytes.copy_from_slice(&word.to_le_bytes());
        }
        let (mode, crashes) = match *asked {
            NORMAL => (Mode::Normal, 0),
            SAFE => (Mode::Safe, 0),
            _ => {
                let crashes = crashes.saturating_add(1).min(SMALL);
                let mode = if crashes < CRASHES {
                    Mode::Normal
                } else {
                    Mode::Safe
                };
                (mode, crashes)
            }
        };
        Some(Start {
            mode,
            crashes,
            last: Some(Last {
                steps: *steps,
                text,
                len,
            }),
        })
    }

    /// Notes that the restart about to come was asked for, and what the next run is to do.
    pub fn restart(self, next: Mode) {
        self.set(ASKED, next as u32);
    }

    /// Notes that this run has gone on for long enough not to count as a crash with the others.
    pub fn steady(self) {
        self.set(CRASHED, 0);
    }

    /// Notes that `track` has reached `step`.
    pub fn step(self, track: usize, step: u8) {
        let steps = self.0.get(TRACK..STEPS).unwrap_or_default();
        if let Some(word) = steps.get(track) {
            word.store(step.into(), Relaxed);
        }
    }

    /// The last step each track has reached so far.
    pub fn steps(self) -> [u32; TRACKS] {
        let mut steps = [0; TRACKS];
        let words = self.0.get(TRACK..STEPS).unwrap_or_default();
        for (step, word) in steps.iter_mut().zip(words) {
            *step = word.load(Relaxed);
        }
        steps
    }

    /// Notes why this run stops. The first reason stays: what follows is often its doing.
    pub fn stop(self, reason: fmt::Arguments<'_>) {
        if let Some((len, words)) = self.0.get(STEPS..).and_then(<[_]>::split_first)
            && len.load(Relaxed) == 0
        {
            // It fails when it's full, and what fits is there by then.
            let _ = Text { len, words }.write_fmt(reason);
        }
    }

    fn set(self, at: usize, value: u32) {
        if let Some(word) = self.0.get(at) {
            word.store(value, Relaxed);
        }
    }
}

const NORMAL: u32 = Mode::Normal as u32;
const SAFE: u32 = Mode::Safe as u32;

struct Text<'a> {
    len: &'a AtomicU32,
    words: &'a [AtomicU32],
}

impl Write for Text<'_> {
    fn write_str(&mut self, text: &str) -> fmt::Result {
        for byte in text.bytes() {
            let byte = if byte == b'\n' { b' ' } else { byte };
            let len = self.len.load(Relaxed);
            let at = usize::try_from(len).map_err(|_| fmt::Error)?;
            let word = self.words.get(at / 4).ok_or(fmt::Error)?;
            let mut bytes = word.load(Relaxed).to_le_bytes();
            *bytes.get_mut(at % 4).ok_or(fmt::Error)? = byte;
            word.store(u32::from_le_bytes(bytes), Relaxed);
            self.len.store(len.saturating_add(1), Relaxed);
        }
        Ok(())
    }
}
