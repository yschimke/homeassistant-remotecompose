//! What a trial leaves behind for the next one, in memory that a reset doesn't clear.
//!
//! The memory starts out as anything: after a power cut, or once another firmware has used it. So
//! nothing read from it is trusted before [`Record::take`] has checked it.
use core::fmt::{self, Write};

use portable_atomic::{AtomicU32, Ordering::Relaxed};

/// The words a record takes.
pub const WORDS: usize = STEPS + 1 + TEXT_WORDS;
/// Things that go on side by side, and have steps of their own.
pub const TRACKS: usize = 2;

const MAGIC: [u32; 2] = [0x7472_6961, 0x6c5f_7631];
/// Where the steps end.
const STEPS: usize = MAGIC.len() + TRACKS;
const TEXT_WORDS: usize = 64;
const TEXT: usize = TEXT_WORDS * 4;
/// Above any step.
const STEPS_MAX: u32 = 0xFF;

/// A record being kept. Any core can write to it, also while it panics.
#[derive(Clone, Copy)]
pub struct Record<'a>(&'a [AtomicU32; WORDS]);

/// What the last trial left.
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

    /// Reads what the last trial left, if anything, and starts a new record.
    pub fn take(self) -> Option<Last> {
        let last = self.read();
        let (magic, rest) = self.0.split_at(MAGIC.len());
        // The magic goes last, so that a reset in between leaves no half record.
        magic.iter().for_each(|word| word.store(0, Relaxed));
        rest.iter().for_each(|word| word.store(0, Relaxed));
        for (word, magic) in magic.iter().zip(MAGIC) {
            word.store(magic, Relaxed);
        }
        last
    }

    fn read(self) -> Option<Last> {
        let words = self.0.each_ref().map(|word| word.load(Relaxed));
        let (magic, rest) = words.split_first_chunk()?;
        let (steps, rest) = rest.split_first_chunk::<TRACKS>()?;
        let (len, words) = rest.split_first()?;
        let len = usize::try_from(*len).ok()?;
        if *magic != MAGIC || steps.iter().any(|step| *step > STEPS_MAX) || len > TEXT {
            return None;
        }
        let mut text = [0; TEXT];
        for (bytes, word) in text.as_chunks_mut::<4>().0.iter_mut().zip(words) {
            bytes.copy_from_slice(&word.to_le_bytes());
        }
        Some(Last {
            steps: *steps,
            text,
            len,
        })
    }

    /// Notes that `track` has reached `step`.
    pub fn step(self, track: usize, step: u8) {
        let steps = self.0.get(MAGIC.len()..STEPS).unwrap_or_default();
        if let Some(word) = steps.get(track) {
            word.store(step.into(), Relaxed);
        }
    }

    /// Notes why the trial stops. The first reason stays: what follows is often its doing.
    pub fn stop(self, reason: fmt::Arguments<'_>) {
        if let Some((len, words)) = self.0.get(STEPS..).and_then(<[_]>::split_first)
            && len.load(Relaxed) == 0
        {
            // It fails when it's full, and what fits is there by then.
            let _ = Text { len, words }.write_fmt(reason);
        }
    }
}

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
