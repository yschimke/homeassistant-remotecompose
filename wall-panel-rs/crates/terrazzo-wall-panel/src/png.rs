//! Reads a PNG a row at a time, straight into the screen's own colors.
//!
//! Only two rows are kept besides what unpacking needs, so most of the work is done in the processor's
//! cache. All of the picture at once takes four times the memory of the result, and reading and writing
//! that takes longer than working it out.
//!
//! Checksums are not looked at: what is damaged has come through the network's own.
use alloc::vec::Vec;

use rc_player::PanelColor;

use crate::inflate::Inflate;

/// After each chunk.
const CHECKSUM: usize = 4;
/// From here on a pixel is shown: the screen has no half transparent ones.
const SHOWN: u8 = 0x80;

/// Why there is no picture.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Fault {
    /// It isn't a PNG, or not one this knows, or some of it is missing.
    Damaged,
    NoMemory,
}

/// What each pixel has.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Kind {
    Gray,
    Rgb,
    Indexed,
    GrayAlpha,
    Rgba,
}

/// A picture that is being read, in parts: nobody has to wait for all of it.
pub(crate) struct Png<C> {
    pub(crate) width: usize,
    pub(crate) height: usize,
    /// Of what is packed, how much from the end of the file is still to be read: in this chunk, and from
    /// the next one on.
    left: [usize; 2],
    inflate: Inflate,
    rows: Rows,
    colors: Colors<C>,
}

/// The size a PNG says it has.
pub(crate) fn size(bytes: &[u8]) -> Option<(usize, usize)> {
    let (header, _) = Header::of(bytes)?;
    Some((header.width, header.height))
}

struct Header {
    width: usize,
    height: usize,
    kind: Kind,
    /// Of each channel.
    bits: usize,
}

impl Header {
    fn of(bytes: &[u8]) -> Option<(Self, Chunks<'_>)> {
        let mut chunks = Chunks(bytes.strip_prefix(b"\x89PNG\r\n\x1A\n")?);
        let (b"IHDR", header) = chunks.next()? else {
            return None;
        };
        let (width, rest) = number(header)?;
        let (height, rest) = number(rest)?;
        let &[bits, kind, 0, 0, 0, ..] = rest else {
            return None;
        };
        let kind = match (kind, bits) {
            (0, 1 | 2 | 4 | 8 | 16) => Kind::Gray,
            (2, 8 | 16) => Kind::Rgb,
            (3, 1 | 2 | 4 | 8) => Kind::Indexed,
            (4, 8 | 16) => Kind::GrayAlpha,
            (6, 8 | 16) => Kind::Rgba,
            _ => return None,
        };
        let header = Self {
            width,
            height,
            kind,
            bits: bits.into(),
        };
        (width > 0 && height > 0).then_some((header, chunks))
    }
}

impl<C: PanelColor> Png<C> {
    /// Makes room for it, and reads what comes before the picture itself. Look at its
    /// [`size`](size()) first.
    pub(crate) fn new(bytes: &[u8]) -> Result<Self, Fault> {
        let (header, mut chunks) = Header::of(bytes).ok_or(Fault::Damaged)?;
        let Header {
            width,
            height,
            kind,
            bits,
        } = header;
        let channels = match kind {
            Kind::Gray | Kind::Indexed => 1,
            Kind::GrayAlpha => 2,
            Kind::Rgb => 3,
            Kind::Rgba => 4,
        };
        let count = width.checked_mul(height).ok_or(Fault::NoMemory)?;
        let pixel_bits = bits.saturating_mul(channels);
        let row_bytes = width.saturating_mul(pixel_bits).div_ceil(8);
        let mut rows = Rows {
            left: height,
            step: pixel_bits.div_ceil(8),
            row: room(row_bytes)?,
            above: room(row_bytes)?,
            part: Vec::new(),
        };
        let part = row_bytes.saturating_add(1);
        rows.part
            .try_reserve_exact(part)
            .map_err(|_| Fault::NoMemory)?;
        let mut pixels = Vec::new();
        pixels
            .try_reserve_exact(count)
            .map_err(|_| Fault::NoMemory)?;
        let mut palette = [[0, 0, 0, 0xFF]; 256];
        let mut clear = None;
        let first = loop {
            match chunks.next().ok_or(Fault::Damaged)? {
                (b"IDAT", data) => break data,
                (b"PLTE", data) => {
                    for (color, rgb) in palette.iter_mut().zip(data.chunks_exact(3)) {
                        color.iter_mut().zip(rgb).for_each(|(to, from)| *to = *from);
                    }
                }
                (b"tRNS", data) if kind == Kind::Indexed => {
                    for ([.., alpha], from) in palette.iter_mut().zip(data) {
                        *alpha = *from;
                    }
                }
                (b"tRNS", data) if matches!(kind, Kind::Gray | Kind::Rgb) => {
                    clear = Some(clear_one(data, kind, bits).ok_or(Fault::Damaged)?);
                }
                ([b'a'..=b'z', ..], _) => {}
                _ => return Err(Fault::Damaged),
            }
        };
        Ok(Self {
            width,
            height,
            left: [first.len(), chunks.0.len()],
            inflate: Inflate::new()?,
            rows,
            colors: Colors {
                kind,
                bits,
                width,
                count,
                palette,
                clear,
                pixels,
                mask: Vec::new(),
            },
        })
    }

    /// Reads on in the same bytes until all is there, which is true, or `is_enough`. That is asked every
    /// few rows.
    pub(crate) fn read(
        &mut self,
        bytes: &[u8],
        mut is_enough: impl FnMut() -> bool,
    ) -> Result<bool, Fault> {
        let mut source = Source::new(bytes, self.left).ok_or(Fault::Damaged)?;
        loop {
            let more = self.inflate.more(&mut source)?;
            if more.is_empty() {
                return Err(Fault::Damaged);
            }
            if self.rows.take(more, &mut self.colors)? {
                return Ok(true);
            }
            if is_enough() {
                self.left = source.left();
                return Ok(false);
            }
        }
    }

    /// Its pixels, and a bit for each that is shown, or none if all are.
    pub(crate) fn done(self) -> (Vec<C>, Vec<u8>) {
        (self.colors.pixels, self.colors.mask)
    }
}

/// The one pixel that isn't shown, as it is in a row, and its size. It is told in two bytes for each
/// channel, however many bits there are.
fn clear_one(data: &[u8], kind: Kind, bits: usize) -> Option<([u8; 6], usize)> {
    let channels = if kind == Kind::Rgb { 3_usize } else { 1 };
    let all = data.get(..channels.saturating_mul(2))?;
    let mut clear = [0; 6];
    let from = all.iter().enumerate();
    // The second of the two is all there is of up to eight bits.
    let used = from.filter(|(i, _)| bits == 16 || i % 2 == 1);
    clear
        .iter_mut()
        .zip(used)
        .for_each(|(to, (_, from))| *to = *from);
    Some((clear, channels.saturating_mul(bits.div_ceil(8))))
}

/// The parts of a PNG, each with its name.
struct Chunks<'a>(&'a [u8]);

impl<'a> Iterator for Chunks<'a> {
    type Item = (&'a [u8; 4], &'a [u8]);

    fn next(&mut self) -> Option<Self::Item> {
        let (length, rest) = number(self.0)?;
        let (name, rest) = rest.split_first_chunk()?;
        let (data, rest) = rest.split_at_checked(length)?;
        let (_checksum, rest) = rest.split_first_chunk::<CHECKSUM>()?;
        self.0 = rest;
        Some((name, data))
    }
}

fn number(bytes: &[u8]) -> Option<(usize, &[u8])> {
    let (number, rest) = bytes.split_first_chunk()?;
    Some((u32::from_be_bytes(*number).try_into().ok()?, rest))
}

pub(crate) fn room(bytes: usize) -> Result<Vec<u8>, Fault> {
    let mut room = Vec::new();
    room.try_reserve_exact(bytes).map_err(|_| Fault::NoMemory)?;
    room.resize(bytes, 0);
    Ok(room)
}

/// What is packed in a PNG: one part after the other.
pub(crate) struct Source<'a> {
    here: &'a [u8],
    chunks: Chunks<'a>,
    /// How many bytes were asked for after the last.
    missing: usize,
}

impl<'a> Source<'a> {
    /// What is left of it. See [`left`](Self::left).
    fn new(bytes: &'a [u8], [here, after]: [usize; 2]) -> Option<Self> {
        let rest = bytes.get(bytes.len().checked_sub(after)?..)?;
        // Its checksum comes between the two.
        let end = bytes.len().checked_sub(after.checked_add(CHECKSUM)?)?;
        Some(Self {
            here: bytes.get(end.checked_sub(here)?..end)?,
            chunks: Chunks(rest),
            missing: 0,
        })
    }

    /// How much of this part and how much after it.
    fn left(&self) -> [usize; 2] {
        [self.here.len(), self.chunks.0.len()]
    }

    /// The next byte, or 0 after the last.
    #[inline(always)]
    pub(crate) fn byte(&mut self) -> u8 {
        match self.here.split_first() {
            Some((byte, rest)) => {
                self.here = rest;
                *byte
            }
            None => self.next_part(),
        }
    }

    #[cold]
    fn next_part(&mut self) -> u8 {
        while let Some((b"IDAT", data)) = self.chunks.next() {
            if let Some((byte, rest)) = data.split_first() {
                self.here = rest;
                return *byte;
            }
        }
        // There may be others after them, which aren't wanted.
        self.chunks = Chunks(&[]);
        self.missing = self.missing.saturating_add(1);
        0
    }

    /// Whether more was used than there is. A few bytes are asked for ahead.
    pub(crate) fn is_over(&self) -> bool {
        self.missing > 4
    }
}

/// Puts the rows together. Each says how it differs from what is around it.
struct Rows {
    /// How many are still to come.
    left: usize,
    /// From a byte to the same one of the pixel before.
    step: usize,
    row: Vec<u8>,
    above: Vec<u8>,
    /// What came of one that isn't all there yet.
    part: Vec<u8>,
}

impl Rows {
    /// True once there is no more to come.
    fn take<C: PanelColor>(
        &mut self,
        mut bytes: &[u8],
        colors: &mut Colors<C>,
    ) -> Result<bool, Fault> {
        let size = self.row.len().saturating_add(1);
        if !self.part.is_empty() {
            let missing = size.saturating_sub(self.part.len()).min(bytes.len());
            let (more, rest) = bytes.split_at_checked(missing).unwrap_or_default();
            self.part.extend_from_slice(more);
            if self.part.len() < size {
                return Ok(false);
            }
            bytes = rest;
            let mut part = core::mem::take(&mut self.part);
            self.add(&part, colors)?;
            part.clear();
            self.part = part;
        }
        let mut whole = bytes.chunks_exact(size);
        for row in whole.by_ref().take(self.left) {
            self.add(row, colors)?;
        }
        if self.left > 0 {
            self.part.extend_from_slice(whole.remainder());
        }
        Ok(self.left == 0)
    }

    fn add<C: PanelColor>(&mut self, bytes: &[u8], colors: &mut Colors<C>) -> Result<(), Fault> {
        if let Some((filter, raw)) = bytes.split_first() {
            core::mem::swap(&mut self.row, &mut self.above);
            let (row, above) = (&mut self.row[..], &self.above[..]);
            // The compiler makes each of these for its own size.
            match self.step {
                1 => undo::<1>(*filter, raw, above, row),
                2 => undo::<2>(*filter, raw, above, row),
                3 => undo::<3>(*filter, raw, above, row),
                4 => undo::<4>(*filter, raw, above, row),
                6 => undo::<6>(*filter, raw, above, row),
                _ => undo::<8>(*filter, raw, above, row),
            }?;
            self.left = self.left.saturating_sub(1);
            colors.add(row)?;
        }
        Ok(())
    }
}

/// Works out a row from how it differs from the one above and the pixel before, of `N` bytes.
fn undo<const N: usize>(filter: u8, raw: &[u8], above: &[u8], row: &mut [u8]) -> Result<(), Fault> {
    match filter {
        0 => row.copy_from_slice(raw),
        1 => each::<N>(raw, above, row, |left, _, _| left),
        2 => {
            for ((to, raw), above) in row.iter_mut().zip(raw).zip(above) {
                *to = raw.wrapping_add(*above);
            }
        }
        3 => each::<N>(raw, above, row, |left, above, _| {
            left.wrapping_add(above) >> 1
        }),
        4 => each::<N>(raw, above, row, nearest),
        _ => return Err(Fault::Damaged),
    }
    Ok(())
}

/// Adds to each byte what `guess` makes of the same one to its left, above it, and above that one.
#[inline(always)]
fn each<const N: usize>(
    raw: &[u8],
    above: &[u8],
    row: &mut [u8],
    guess: impl Fn(i32, i32, i32) -> i32,
) {
    // One channel after the other: so each has all it needs in the processor's registers.
    for channel in 0..N {
        let (mut left, mut corner) = (0, 0);
        let pixels = row.chunks_exact_mut(N).zip(raw.chunks_exact(N));
        for ((to, raw), above) in pixels.zip(above.chunks_exact(N)) {
            if let (Some(to), Some(raw), Some(above)) =
                (to.get_mut(channel), raw.get(channel), above.get(channel))
            {
                let above = i32::from(*above);
                left = guess(left, above, corner).wrapping_add((*raw).into()) & 0xFF;
                corner = above;
                *to = left as u8;
            }
        }
    }
}

/// Which of them is nearest to left + above - corner. If two are, it's the first of them.
#[inline(always)]
fn nearest(left: i32, above: i32, corner: i32) -> i32 {
    // The same without what that makes: it is beyond both, or nearer to the corner.
    let (low, high) = (left.min(above), left.max(above));
    let limit = corner
        .wrapping_mul(3)
        .wrapping_sub(left.wrapping_add(above));
    let inner = if high <= limit { low } else { corner };
    if limit <= low { high } else { inner }
}

/// Makes the screen's colors of a row.
struct Colors<C> {
    kind: Kind,
    bits: usize,
    width: usize,
    /// How many pixels there are in all.
    count: usize,
    palette: [[u8; 4]; 256],
    /// The pixel that isn't shown, as it is in a row, in a picture without transparency of its own.
    clear: Option<([u8; 6], usize)>,
    pixels: Vec<C>,
    /// Empty until there is a pixel that isn't shown.
    mask: Vec<u8>,
}

impl<C: PanelColor> Colors<C> {
    fn add(&mut self, row: &[u8]) -> Result<(), Fault> {
        if let Some((clear, size)) = self.clear {
            return self.add_but(row, clear.get(..size).unwrap_or_default());
        }
        let gray = |v: u8| [v, v, v, 0xFF];
        match (self.kind, self.bits) {
            (Kind::Rgb, 8) => self.opaque(row.chunks_exact(3)),
            (Kind::Rgba, 8) => {
                let is_opaque = row
                    .chunks_exact(4)
                    .all(|rgba| rgba.last().is_some_and(|a| *a >= SHOWN));
                if is_opaque && self.mask.is_empty() {
                    self.opaque(row.chunks_exact(4));
                    return Ok(());
                }
                self.each(row.chunks_exact(4).map(|p| match *p {
                    [r, g, b, a] => [r, g, b, a],
                    _ => [0; 4],
                }))?;
            }
            // Of two bytes the first is the one that counts.
            (Kind::Rgb, _) => self.each(row.chunks_exact(6).map(|p| match *p {
                [r, _, g, _, b, _] => [r, g, b, 0xFF],
                _ => [0; 4],
            }))?,
            (Kind::Rgba, _) => self.each(row.chunks_exact(8).map(|p| match *p {
                [r, _, g, _, b, _, a, _] => [r, g, b, a],
                _ => [0; 4],
            }))?,
            (Kind::GrayAlpha, bits) => {
                let bytes = bits.div_ceil(8);
                let mut all = row.iter().step_by(bytes);
                self.each(core::iter::from_fn(|| {
                    let (v, a) = (*all.next()?, *all.next()?);
                    Some([v, v, v, a])
                }))?;
            }
            (Kind::Gray, 16) => self.each(row.iter().step_by(2).map(|v| gray(*v)))?,
            (Kind::Gray, 8) => self.each(row.iter().map(|v| gray(*v)))?,
            (Kind::Gray, bits) => {
                let scale = shades(bits);
                self.each(small(row, bits).map(|v| gray(v.wrapping_mul(scale))))?;
            }
            (Kind::Indexed, bits) => {
                let palette = self.palette;
                let color = |i: u8| palette.get(usize::from(i)).copied().unwrap_or_default();
                self.each(small(row, bits).map(color))?;
            }
        }
        Ok(())
    }

    /// The same where one color isn't shown.
    fn add_but(&mut self, row: &[u8], clear: &[u8]) -> Result<(), Fault> {
        let alpha = |pixel: &[u8]| if pixel == clear { 0 } else { 0xFF };
        if self.kind == Kind::Gray && self.bits < 8 {
            let scale = shades(self.bits);
            return self.each(small(row, self.bits).map(|v| {
                let shade = v.wrapping_mul(scale);
                [shade, shade, shade, alpha(&[v])]
            }));
        }
        self.each(row.chunks_exact(clear.len().max(1)).map(|p| match *p {
            [v] | [v, _] => [v, v, v, alpha(p)],
            [r, g, b] | [r, _, g, _, b, _] => [r, g, b, alpha(p)],
            _ => [0; 4],
        }))
    }

    /// Pixels that are all shown, and begin with red, green and blue.
    fn opaque<'p>(&mut self, row: impl Iterator<Item = &'p [u8]>) {
        let at = self.pixels.len();
        // As one piece: adding them one by one takes longer than working them out.
        let black = C::from_rgb8(0, 0, 0);
        self.pixels
            .resize(at.saturating_add(self.width).min(self.count), black);
        let new = self.pixels.iter_mut().skip(at);
        for (to, pixel) in new.zip(row) {
            if let [r, g, b, ..] = *pixel {
                *to = C::from_rgb8(r, g, b);
            }
        }
    }

    fn each(&mut self, row: impl Iterator<Item = [u8; 4]>) -> Result<(), Fault> {
        for [r, g, b, a] in row.take(self.width) {
            let i = self.pixels.len();
            if a < SHOWN {
                if self.mask.is_empty() {
                    // Those before it are shown, and so are those after it unless they say otherwise.
                    self.mask = room(self.count.div_ceil(8))?;
                    self.mask.fill(0xFF);
                }
                if let Some(bits) = self.mask.get_mut(i / 8) {
                    *bits &= !(1 << (i % 8));
                }
            }
            self.pixels.push(C::from_rgb8(r, g, b));
        }
        Ok(())
    }
}

/// What makes 256 shades of as many as these bits have.
fn shades(bits: usize) -> u8 {
    match bits {
        1 => 0xFF,
        2 => 0x55,
        _ => 0x11,
    }
}

/// Values of at most a byte, the first in the highest bits.
fn small(row: &[u8], bits: usize) -> impl Iterator<Item = u8> {
    let most = 0xFF_u8 >> 8_usize.saturating_sub(bits);
    row.iter().flat_map(move |byte| {
        let shifts = (0..8).step_by(bits).rev();
        shifts.map(move |shift| byte >> shift & most)
    })
}
