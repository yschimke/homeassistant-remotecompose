//! A panel's screen for someone who watches it from afar: the pixels that are on the glass, and
//! after the first picture only the rows that changed.
//!
//! [`Sender::take`] is quick, for the task that draws: it copies the changed rows. [`Frame::body`]
//! packs them, which takes longer, for the task that sends. One frame is on its way at a time, and
//! [`Sender::sent`] says how it went, so that a frame which got lost is made up for.
//!
//! A body, with its numbers in little-endian:
//!
//! | Bytes | |
//! |---|---|
//! | 4 | `ROWS` |
//! | 2, 2 | The screen's width and height in pixels |
//! | 4 | This frame's number, from 1 |
//! | 4 | The number of the frame it changes, or 0 for the first of a screen, whose other rows follow |
//! | 2, 2 | Where the finger is on the glass, or 65535 twice |
//! | 2 | How many spans of rows follow |
//! | 2, 2 each | A span's first row and its count |
//! | the rest | The spans' RGB565 pixels, packed in runs, in zlib's format |
//!
//! A run is a `u16`. Its lowest 15 bits are a count of pixels. With the highest bit set, one pixel
//! follows, which goes on for that many. Without it, that many follow.
//!
//! The runs are in zlib's format so that they can be packed tighter without a change for the reader.
//! They are only stored in it: a panel's screen is a few tens of kilobytes of runs, and the tables to
//! find more in them don't fit on the stack of a small chip's task.
#![no_std]
extern crate alloc;

use alloc::vec::Vec;

const MAGIC: [u8; 4] = *b"ROWS";
/// No finger is on the glass.
const NOWHERE: u16 = u16::MAX;
const RUN: u16 = 1 << 15;
/// A shorter run takes no less than its pixels.
const SHORTEST: usize = 3;
/// How many rows go in one frame, at most, so that it never takes much memory. The others are in the
/// next ones.
const ROWS: u16 = 96;
/// Of a row that the watcher doesn't have: no row's hash.
const LACKS: u64 = 0;
/// zlib's header, for a window of 32 KB and the fastest level.
const ZLIB: [u8; 2] = [0x78, 0x01];
/// The largest prime below 2^16, as Adler-32 has it.
const ADLER: u32 = 65521;
/// How many bytes Adler-32's sums take before they have to be reduced.
const ADLER_BYTES: usize = 5552;

/// Where a finger is, in pixels from the left and the top.
pub type Finger = (u16, u16);

/// Knows what the watcher has.
#[derive(Debug, Default)]
pub struct Sender {
    /// A hash of each row that the watcher has. Empty: it has nothing yet.
    had: Vec<u64>,
    /// The same with the frame that is on its way.
    sending: Option<Vec<u64>>,
    finger: Option<Finger>,
    number: u32,
}

/// What to send.
#[derive(Debug, PartialEq, Eq)]
pub struct Frame {
    width: u16,
    height: u16,
    number: u32,
    base: u32,
    finger: Option<Finger>,
    spans: Vec<(u16, u16)>,
    pixels: Vec<u16>,
}

impl Sender {
    /// The next frames have the whole screen: somebody began to watch, or the last one got lost.
    pub fn restart(&mut self) {
        self.had = Vec::new();
        self.sending = None;
    }

    /// What changed since the last frame, or the first rows of that: `pixels` are the screen's rows, each
    /// `width` long. `None` if nothing did, while a frame is on its way, or without the memory for it.
    pub fn take(&mut self, pixels: &[u16], width: u16, finger: Option<Finger>) -> Option<Frame> {
        let row_length = usize::from(width);
        if self.sending.is_some() || row_length == 0 {
            return None;
        }
        let rows = pixels.chunks_exact(row_length);
        let height = u16::try_from(rows.len()).ok()?;
        let mut now = Vec::new();
        now.try_reserve_exact(rows.len()).ok()?;
        now.extend(rows.clone().map(hash));

        let is_first = self.had.len() != now.len();
        let mut left = ROWS;
        let mut spans: Vec<(u16, u16)> = Vec::new();
        for (at, row) in (0..height).zip(&mut now) {
            let had = self.had.get(usize::from(at)).filter(|_| !is_first);
            let had = had.copied().unwrap_or(LACKS);
            if *row == had {
                continue;
            }
            if left == 0 {
                *row = had;
                continue;
            }
            left = left.saturating_sub(1);
            match spans.last_mut() {
                Some((first, count)) if first.checked_add(*count) == Some(at) => {
                    *count = count.saturating_add(1);
                }
                _ => spans.push((at, 1)),
            }
        }
        if spans.is_empty() && finger == self.finger {
            return None;
        }
        let count: usize = spans.iter().map(|(_, count)| usize::from(*count)).sum();
        let mut changed = Vec::new();
        changed
            .try_reserve_exact(count.saturating_mul(row_length))
            .ok()?;
        for (first, count) in &spans {
            let start = usize::from(*first).saturating_mul(row_length);
            let end = usize::from(*count)
                .saturating_mul(row_length)
                .saturating_add(start);
            changed.extend_from_slice(pixels.get(start..end)?);
        }

        let base = if is_first { 0 } else { self.number };
        // 0 is no frame's number.
        self.number = self.number.checked_add(1).unwrap_or(1);
        self.finger = finger;
        self.sending = Some(now);
        Some(Frame {
            width,
            height,
            number: self.number,
            base,
            finger,
            spans,
            pixels: changed,
        })
    }

    /// The frame on its way has arrived, or hasn't: then the whole screen follows.
    pub fn sent(&mut self, has_arrived: bool) {
        match self.sending.take() {
            Some(rows) if has_arrived => self.had = rows,
            _ => self.restart(),
        }
    }
}

impl Frame {
    /// The frame as it is sent.
    pub fn body(&self) -> Vec<u8> {
        let mut body = Vec::new();
        body.extend(MAGIC);
        body.extend(self.width.to_le_bytes());
        body.extend(self.height.to_le_bytes());
        body.extend(self.number.to_le_bytes());
        body.extend(self.base.to_le_bytes());
        let (x, y) = self.finger.unwrap_or((NOWHERE, NOWHERE));
        body.extend(x.to_le_bytes());
        body.extend(y.to_le_bytes());
        // No more than rows, which are counted in a `u16`.
        body.extend((self.spans.len() as u16).to_le_bytes());
        for (first, count) in &self.spans {
            body.extend(first.to_le_bytes());
            body.extend(count.to_le_bytes());
        }
        let mut runs = Vec::new();
        pack(&self.pixels, &mut runs);
        store(&runs, &mut body);
        body
    }
}

/// FNV-1a, a pixel at a time.
fn hash(row: &[u16]) -> u64 {
    let hash = row.iter().fold(0xcbf2_9ce4_8422_2325, |hash, pixel| {
        (hash ^ u64::from(*pixel)).wrapping_mul(0x0100_0000_01b3)
    });
    hash.max(LACKS + 1)
}

fn pack(pixels: &[u16], out: &mut Vec<u8>) {
    let mut plain = pixels;
    let mut count: usize = 0;
    let mut rest = pixels;
    while let Some(&first) = rest.first() {
        let run = rest.iter().take_while(|pixel| **pixel == first).count();
        rest = rest.get(run..).unwrap_or_default();
        if run < SHORTEST {
            count = count.saturating_add(run);
            continue;
        }
        put_plain(plain.get(..count).unwrap_or_default(), out);
        let mut left = run;
        while left > 0 {
            let some = left.min(usize::from(RUN - 1));
            out.extend((some as u16 | RUN).to_le_bytes());
            out.extend(first.to_le_bytes());
            left = left.saturating_sub(some);
        }
        (plain, count) = (rest, 0);
    }
    put_plain(plain, out);
}

fn put_plain(pixels: &[u16], out: &mut Vec<u8>) {
    for some in pixels.chunks(usize::from(RUN - 1)) {
        out.extend((some.len() as u16).to_le_bytes());
        out.extend(some.iter().flat_map(|pixel| pixel.to_le_bytes()));
    }
}

/// Puts `bytes` in zlib's format as they are.
fn store(bytes: &[u8], out: &mut Vec<u8>) {
    out.extend(ZLIB);
    let mut blocks = bytes.chunks(usize::from(u16::MAX));
    // There is at least one block, and the last one says so.
    let mut block = blocks.next().unwrap_or_default();
    loop {
        let next = blocks.next();
        let length = block.len() as u16;
        out.push(u8::from(next.is_none()));
        out.extend(length.to_le_bytes());
        out.extend((!length).to_le_bytes());
        out.extend_from_slice(block);
        match next {
            Some(next) => block = next,
            None => break,
        }
    }
    out.extend(adler32(bytes).to_be_bytes());
}

fn adler32(bytes: &[u8]) -> u32 {
    let (mut a, mut b) = (1_u32, 0_u32);
    for some in bytes.chunks(ADLER_BYTES) {
        for byte in some {
            a = a.wrapping_add(u32::from(*byte));
            b = b.wrapping_add(a);
        }
        (a, b) = (a % ADLER, b % ADLER);
    }
    b << 16 | a
}
