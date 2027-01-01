//! Unpacks what a PNG has, a few KB at a time.
//!
//! Pictures are mostly copies of what came before, each of some dozen bytes. Libraries for processors
//! like the panel's make them a byte at a time, which is most of the work. This makes each in one go.
use alloc::vec::Vec;

use crate::png::{Fault, Source, room};

/// As far as it looks back.
const WINDOW: usize = 32 * 1024;
/// The longest copy.
const LONGEST: usize = 258;
/// About how much is unpacked at a time.
const STEP: usize = 4096;
/// What was unpacked moves to the front when this is full, which is seldom.
const ROOM: usize = 3 * WINDOW;

/// The codes of up to so many bits are looked up at once. Longer ones are rare.
const AT_ONCE: u32 = 10;
/// The longest code.
const MOST_BITS: usize = 15;

/// An entry has how many bits the code takes in the lowest four, then how many follow that count, then
/// what it is, and in the upper half the byte, the length or the distance.
const LITERAL: u32 = 1 << 8;
const END: u32 = 1 << 9;

const LENGTHS: [u16; 29] = [
    3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131,
    163, 195, 227, 258,
];
const LENGTHS_EXTRA: [u8; 29] = [
    0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0,
];
const DISTANCES: [u16; 30] = [
    1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537,
    2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
];
const DISTANCES_EXTRA: [u8; 30] = [
    0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13,
    13,
];
/// The order that the lengths of the lengths' codes come in.
const ORDER: [u8; 19] = [
    16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15,
];

/// What a code stands for, without the bits it takes.
fn letter(symbol: usize) -> u32 {
    match symbol {
        0..256 => (symbol as u32) << 16 | LITERAL,
        256 => END,
        _ => number(symbol.wrapping_sub(257), &LENGTHS, &LENGTHS_EXTRA),
    }
}

fn distance(symbol: usize) -> u32 {
    number(symbol, &DISTANCES, &DISTANCES_EXTRA)
}

fn plain(symbol: usize) -> u32 {
    (symbol as u32) << 16
}

/// 0 for one that isn't used.
fn number(symbol: usize, from: &[u16], extra: &[u8]) -> u32 {
    let both = from.get(symbol).zip(extra.get(symbol));
    both.map_or(0, |(from, extra)| {
        u32::from(*from) << 16 | u32::from(*extra) << 4
    })
}

/// A set of codes.
struct Codes {
    /// By the next bits, or 0 for a longer code.
    table: Vec<u32>,
    /// How many there are of each length, and what they stand for in order.
    counts: [u16; MOST_BITS + 1],
    symbols: Vec<u16>,
    /// The entry for what one stands for.
    entry: fn(usize) -> u32,
}

impl Codes {
    fn new(most: usize, entry: fn(usize) -> u32) -> Result<Self, Fault> {
        let (mut table, mut symbols) = (Vec::new(), Vec::new());
        table
            .try_reserve_exact(1 << AT_ONCE)
            .map_err(|_| Fault::NoMemory)?;
        table.resize(1 << AT_ONCE, 0);
        symbols
            .try_reserve_exact(most)
            .map_err(|_| Fault::NoMemory)?;
        Ok(Self {
            table,
            counts: [0; MOST_BITS + 1],
            symbols,
            entry,
        })
    }

    /// Takes how long the code of each symbol is, or 0. The codes follow from that.
    fn set(&mut self, lengths: &[u8]) -> Result<(), Fault> {
        self.table.fill(0);
        self.symbols.clear();
        self.counts = [0; MOST_BITS + 1];
        let mut code = 0_u32;
        for bits in 1..=MOST_BITS as u32 {
            code <<= 1;
            let those = lengths.iter().enumerate();
            for (symbol, _) in those.filter(|(_, length)| u32::from(**length) == bits) {
                if code >> bits != 0 {
                    return Err(Fault::Damaged);
                }
                if let Some(count) = self.counts.get_mut(bits as usize) {
                    *count = count.saturating_add(1);
                }
                self.symbols.push(symbol as u16);
                if bits <= AT_ONCE {
                    // They come with the first bit lowest, and any bits may follow.
                    let first = code.reverse_bits() >> 32_u32.saturating_sub(bits);
                    let entry = match (self.entry)(symbol) {
                        0 => 0,
                        entry => entry | bits,
                    };
                    let places = self.table.iter_mut().skip(first as usize);
                    places.step_by(1 << bits).for_each(|place| *place = entry);
                }
                code = code.wrapping_add(1);
            }
        }
        Ok(())
    }

    /// The entry for the next code.
    #[inline(always)]
    fn next(&self, bits: &mut Bits) -> Result<u32, Fault> {
        let at = bits.held & ((1 << AT_ONCE) - 1);
        let entry = match self.table.get(at as usize) {
            Some(0) | None => self.long(bits.held)?,
            Some(entry) => *entry,
        };
        bits.skip(entry & 0xF);
        Ok(entry)
    }

    #[cold]
    fn long(&self, mut held: u32) -> Result<u32, Fault> {
        // Those of each length follow each other, after the shorter ones.
        let (mut code, mut first, mut before) = (0_u32, 0_u32, 0_u32);
        for (bits, count) in self.counts.iter().enumerate().skip(1) {
            let count = u32::from(*count);
            code |= held & 1;
            held >>= 1;
            let which = code.wrapping_sub(first);
            if which < count {
                let symbol = self.symbols.get(before.wrapping_add(which) as usize);
                let entry = symbol.map_or(0, |symbol| (self.entry)((*symbol).into()));
                return match entry {
                    0 => Err(Fault::Damaged),
                    entry => Ok(entry | bits as u32),
                };
            }
            before = before.wrapping_add(count);
            first = first.wrapping_add(count) << 1;
            code <<= 1;
        }
        Err(Fault::Damaged)
    }
}

/// The next bits, the first of them lowest.
#[derive(Clone, Copy, Default)]
struct Bits {
    held: u32,
    count: u32,
}

impl Bits {
    /// Has at least 25 bits after this. What comes after the end is 0.
    #[inline(always)]
    fn fill(&mut self, source: &mut Source<'_>) {
        while self.count <= 24 {
            self.held |= u32::from(source.byte()) << self.count;
            self.count = self.count.wrapping_add(8);
        }
    }

    #[inline(always)]
    fn skip(&mut self, count: u32) {
        self.held >>= count;
        self.count = self.count.wrapping_sub(count);
    }

    /// Takes up to 16 of those that are there.
    #[inline(always)]
    fn take(&mut self, count: u32) -> u32 {
        let taken = self.held & !(u32::MAX << count);
        self.skip(count);
        taken
    }

    fn read(&mut self, count: u32, source: &mut Source<'_>) -> u32 {
        self.fill(source);
        self.take(count)
    }
}

/// What comes next.
#[derive(Clone, Copy, PartialEq, Eq)]
enum Next {
    Header,
    Block,
    /// So many bytes as they are.
    Plain(usize),
    Codes,
    Nothing,
}

pub(crate) struct Inflate {
    bits: Bits,
    next: Next,
    is_last: bool,
    letters: Codes,
    distances: Codes,
    /// What was unpacked last, up to `end`.
    out: Vec<u8>,
    end: usize,
}

impl Inflate {
    pub(crate) fn new() -> Result<Self, Fault> {
        Ok(Self {
            bits: Bits::default(),
            next: Next::Header,
            is_last: false,
            letters: Codes::new(288, letter)?,
            distances: Codes::new(32, distance)?,
            out: room(ROOM)?,
            end: 0,
        })
    }

    /// Unpacks the next few KB. Nothing comes after the last.
    pub(crate) fn more(&mut self, source: &mut Source<'_>) -> Result<&[u8], Fault> {
        if self.end > ROOM - STEP - LONGEST {
            // The two don't overlap. `copy_within` would do for any, and takes the panel ten times as long.
            let (front, rest) = self.out.split_at_mut(WINDOW);
            let last = rest.get(self.end.saturating_sub(2 * WINDOW)..);
            let last = last.and_then(|last| last.get(..WINDOW));
            front.copy_from_slice(last.ok_or(Fault::Damaged)?);
            self.end = WINDOW;
        }
        let from = self.end;
        let until = from.saturating_add(STEP);
        while self.end < until && self.next != Next::Nothing {
            match self.next {
                Next::Header => self.header(source)?,
                Next::Block => self.block(source)?,
                Next::Codes => self.codes(source, until)?,
                Next::Plain(left) => {
                    let count = left.min(until.saturating_sub(self.end));
                    for _ in 0..count {
                        let byte = self.bits.read(8, source) as u8;
                        self.put(byte)?;
                    }
                    self.next = match left.saturating_sub(count) {
                        0 => self.after(),
                        left => Next::Plain(left),
                    };
                }
                Next::Nothing => {}
            }
            // It makes up bits after the end.
            if source.is_over() {
                return Err(Fault::Damaged);
            }
        }
        self.out.get(from..self.end).ok_or(Fault::Damaged)
    }

    fn after(&self) -> Next {
        if self.is_last {
            Next::Nothing
        } else {
            Next::Block
        }
    }

    fn put(&mut self, byte: u8) -> Result<(), Fault> {
        *self.out.get_mut(self.end).ok_or(Fault::Damaged)? = byte;
        self.end = self.end.wrapping_add(1);
        Ok(())
    }

    fn header(&mut self, source: &mut Source<'_>) -> Result<(), Fault> {
        let [method, flags] = [(); 2].map(|()| self.bits.read(8, source));
        let is_zlib = (method << 8 | flags) % 31 == 0;
        if !is_zlib || method & 0xF != 8 || method >> 4 > 7 || flags & 0x20 != 0 {
            return Err(Fault::Damaged);
        }
        self.next = Next::Block;
        Ok(())
    }

    fn block(&mut self, source: &mut Source<'_>) -> Result<(), Fault> {
        let bits = &mut self.bits;
        self.is_last = bits.read(1, source) == 1;
        self.next = match bits.read(2, source) {
            0 => {
                bits.skip(bits.count % 8);
                let [count, not] = [(); 2].map(|()| bits.read(16, source));
                if count ^ not != 0xFFFF {
                    return Err(Fault::Damaged);
                }
                match count {
                    0 => self.after(),
                    count => Next::Plain(count as usize),
                }
            }
            1 => {
                let mut lengths = [8; 288];
                lengths.iter_mut().skip(144).for_each(|l| *l = 9);
                lengths.iter_mut().skip(256).for_each(|l| *l = 7);
                lengths.iter_mut().skip(280).for_each(|l| *l = 8);
                self.letters.set(&lengths)?;
                self.distances.set(&[5; 30])?;
                Next::Codes
            }
            2 => {
                self.read_codes(source)?;
                Next::Codes
            }
            _ => return Err(Fault::Damaged),
        };
        Ok(())
    }

    /// Reads the codes of this block, which are packed too.
    fn read_codes(&mut self, source: &mut Source<'_>) -> Result<(), Fault> {
        let bits = &mut self.bits;
        let letters = bits.read(5, source).wrapping_add(257) as usize;
        let distances = bits.read(5, source).wrapping_add(1) as usize;
        let count = bits.read(4, source).wrapping_add(4) as usize;
        let mut lengths = [0; 19];
        for at in ORDER.into_iter().take(count) {
            if let Some(length) = lengths.get_mut(usize::from(at)) {
                *length = bits.read(3, source) as u8;
            }
        }
        // There is no room for a set of their own, and none for the next is needed yet.
        let entry = core::mem::replace(&mut self.letters.entry, packed);
        let is_set = self.letters.set(&lengths);
        let mut all = [0; 320];
        let read = is_set.and_then(|()| {
            read_lengths(
                &self.letters,
                bits,
                source,
                all.get_mut(..letters.saturating_add(distances))
                    .ok_or(Fault::Damaged)?,
            )
        });
        self.letters.entry = entry;
        read?;
        let (of_letters, rest) = all.split_at(letters);
        self.letters.set(of_letters)?;
        self.distances.set(rest.get(..distances).unwrap_or(rest))
    }

    /// Unpacks the block until there is this much, or it ends.
    fn codes(&mut self, source: &mut Source<'_>, until: usize) -> Result<(), Fault> {
        // Those that are used all the time are at hand here.
        let (mut bits, mut end) = (self.bits, self.end);
        while end < until {
            bits.fill(source);
            let entry = self.letters.next(&mut bits)?;
            if entry & LITERAL != 0 {
                *self.out.get_mut(end).ok_or(Fault::Damaged)? = (entry >> 16) as u8;
                end = end.wrapping_add(1);
                continue;
            }
            if entry & END != 0 {
                self.next = self.after();
                break;
            }
            let length = (entry >> 16).wrapping_add(bits.take(entry >> 4 & 0xF)) as usize;
            bits.fill(source);
            let entry = self.distances.next(&mut bits)?;
            bits.fill(source);
            let back = (entry >> 16).wrapping_add(bits.take(entry >> 4 & 0xF)) as usize;
            copy(&mut self.out, end, back, length)?;
            end = end.wrapping_add(length);
        }
        (self.bits, self.end) = (bits, end);
        Ok(())
    }
}

/// One of the codes that say how long the others are. It is never 0, which would be none.
fn packed(symbol: usize) -> u32 {
    plain(symbol) | LITERAL
}

fn read_lengths(
    codes: &Codes,
    bits: &mut Bits,
    source: &mut Source<'_>,
    all: &mut [u8],
) -> Result<(), Fault> {
    let mut at = 0_usize;
    let mut last = 0;
    while at < all.len() {
        bits.fill(source);
        let (length, count) = match codes.next(bits)? >> 16 {
            16 if at > 0 => (last, bits.take(2).wrapping_add(3)),
            17 => (0, bits.take(3).wrapping_add(3)),
            18 => (0, bits.take(7).wrapping_add(11)),
            length @ 0..16 => (length as u8, 1),
            _ => return Err(Fault::Damaged),
        };
        let end = at.saturating_add(count as usize);
        all.get_mut(at..end).ok_or(Fault::Damaged)?.fill(length);
        (at, last) = (end, length);
    }
    Ok(())
}

/// Copies what is this far back to the end. It may go on into what it has just written.
#[inline(always)]
fn copy(out: &mut [u8], end: usize, back: usize, length: usize) -> Result<(), Fault> {
    if back == 0 || back > end {
        return Err(Fault::Damaged);
    }
    let (had, new) = out.split_at_mut_checked(end).ok_or(Fault::Damaged)?;
    let from = had.get(end.wrapping_sub(back)..).ok_or(Fault::Damaged)?;
    let new = new.get_mut(..length).ok_or(Fault::Damaged)?;
    if let Some(from) = from.get(..length) {
        new.copy_from_slice(from);
    } else if let [byte] = *from {
        new.fill(byte);
    } else {
        // What is there is repeated: each time there is twice as much of it.
        let (first, _) = new.split_at_mut_checked(back).ok_or(Fault::Damaged)?;
        first.copy_from_slice(from);
        let mut there = back;
        while there < length {
            let (first, rest) = new.split_at_mut_checked(there).ok_or(Fault::Damaged)?;
            let count = there.min(rest.len());
            let both = rest.get_mut(..count).zip(first.get(..count));
            let (to, from) = both.ok_or(Fault::Damaged)?;
            to.copy_from_slice(from);
            there = there.saturating_add(count);
        }
    }
    Ok(())
}
