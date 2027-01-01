//! What a panel writes with: Roboto, drawn ahead in the sizes and weights that cards use.
//!
//! The design server lays cards out for Roboto, so any other font leaves text in the wrong place.
//! `fonts/make.py` makes the packs: for each style, a bitmap and an advance for each of
//! [`CHARACTERS`]. They stay in flash.
use alloc::vec::Vec;
use core::cell::Cell;

use embedded_graphics::draw_target::DrawTarget;
use embedded_graphics::geometry::{Point, Size};
use embedded_graphics::primitives::Rectangle;
use rc_player::{Family, FontMetrics, FontSpec, Fonts};

/// What a pack has, in order. `fonts/make.py` reads this.
#[rustfmt::skip]
pub const CHARACTERS: [char; 205] = [
    ' ', '!', '"', '#', '$', '%', '&', '\'', '(', ')', '*', '+', ',', '-', '.', '/',
    '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', ':', ';', '<', '=', '>', '?',
    '@', 'A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'I', 'J', 'K', 'L', 'M', 'N', 'O',
    'P', 'Q', 'R', 'S', 'T', 'U', 'V', 'W', 'X', 'Y', 'Z', '[', '\\', ']', '^', '_',
    '`', 'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'i', 'j', 'k', 'l', 'm', 'n', 'o',
    'p', 'q', 'r', 's', 't', 'u', 'v', 'w', 'x', 'y', 'z', '{', '|', '}', '~',
    '\u{A0}', '¡', '¢', '£', '¤', '¥', '¦', '§', '¨', '©', 'ª', '«', '¬', '®', '¯',
    '°', '±', '²', '³', '´', 'µ', '¶', '·', '¸', '¹', 'º', '»', '¼', '½', '¾', '¿',
    'À', 'Á', 'Â', 'Ã', 'Ä', 'Å', 'Æ', 'Ç', 'È', 'É', 'Ê', 'Ë', 'Ì', 'Í', 'Î', 'Ï',
    'Ð', 'Ñ', 'Ò', 'Ó', 'Ô', 'Õ', 'Ö', '×', 'Ø', 'Ù', 'Ú', 'Û', 'Ü', 'Ý', 'Þ', 'ß',
    'à', 'á', 'â', 'ã', 'ä', 'å', 'æ', 'ç', 'è', 'é', 'ê', 'ë', 'ì', 'í', 'î', 'ï',
    'ð', 'ñ', 'ò', 'ó', 'ô', 'õ', 'ö', '÷', 'ø', 'ù', 'ú', 'û', 'ü', 'ý', 'þ', 'ÿ',
    'Š', 'š', 'Ž', 'ž', '–', '—', '‘', '’', '“', '”', '•', '…', '₂', '€', '−',
];

/// Which texts a pack is for.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Face {
    Sans,
    #[cfg(feature = "more-fonts")]
    Heading,
    Monospace,
}

/// Roboto for each scale, and font scale on top of it, that this is built for.
const ROBOTO: &[(f32, f32, &[u8])] = &[
    #[cfg(feature = "fonts-1x")]
    (1.0, 1.0, include_bytes!("../fonts/roboto.pack")),
    #[cfg(feature = "fonts-1.5x")]
    (1.5, 1.0, include_bytes!("../fonts/roboto-1.5x.pack")),
    #[cfg(feature = "fonts-1.5x-text-2x")]
    (
        1.5,
        4.0 / 3.0,
        include_bytes!("../fonts/roboto-1.5x-text-2x.pack"),
    ),
    #[cfg(feature = "fonts-2x")]
    (2.0, 1.0, include_bytes!("../fonts/roboto-2x.pack")),
];

/// The other packs, which are only here for a scale of 1.
const PACKS: &[(Face, &[u8])] = &[
    #[cfg(feature = "more-fonts")]
    (Face::Sans, include_bytes!("../fonts/roboto-bold.pack")),
    #[cfg(feature = "more-fonts")]
    (Face::Heading, include_bytes!("../fonts/headings.pack")),
    #[cfg(feature = "more-fonts")]
    (Face::Monospace, include_bytes!("../fonts/roboto-mono.pack")),
];

/// The bytes a style takes at the start of its pack, and a glyph after all of those.
const STYLE: usize = 8;
const GLYPH: usize = 10;
/// The advance of a character that the font lacks.
const LACKS: u16 = u16::MAX;
/// How many units of weight are as bad as a pixel of size, in a style that stands in.
const PIXEL: f32 = 50.0;

#[derive(Debug)]
struct Style {
    face: Face,
    weight: u16,
    size: f32,
    metrics: FontMetrics,
    /// The pack, and where in it the style's glyphs are.
    pack: &'static [u8],
    glyphs: usize,
}

struct Glyph {
    advance: f32,
    corner: Point,
    width: u8,
    height: u8,
    /// The rows, one bit a pixel, each from a new byte.
    rows: &'static [u8],
}

/// Roboto, and a board's own font for the characters and sizes that it isn't here in.
#[derive(Debug)]
pub struct PanelFonts<F> {
    styles: Vec<Style>,
    plain: F,
    /// The last style asked for, and its place: texts ask again for every character.
    last: Cell<Option<(Asked, Option<usize>)>>,
}

/// The face, size and weight of a text.
type Asked = (Face, f32, u16);

fn bytes<const N: usize>(from: &[u8], at: usize) -> Option<[u8; N]> {
    from.get(at..)?.first_chunk().copied()
}

fn number(from: &[u8], at: usize) -> Option<u16> {
    bytes(from, at).map(u16::from_le_bytes)
}

/// Pixels, of which the packs have 256ths.
fn pixels(from: &[u8], at: usize) -> Option<f32> {
    number(from, at).map(|n| f32::from(n) / 256.0)
}

impl<F: Fonts> PanelFonts<F> {
    /// For a panel that draws at a scale of 1, with `plain` for what the packs lack.
    pub fn new(plain: F) -> Self {
        Self::for_scale(plain, 1.0, 1.0)
    }

    /// For a panel that draws at a scale, with text larger still by a font scale: with the pack for the
    /// closest that this is built for, or with all of them for a panel whose size can be chosen.
    pub fn for_scale(plain: F, scale: f32, font_scale: f32) -> Self {
        let off =
            |of: f32, font: f32| (of * font - scale * font_scale).abs() + 0.1 * (of - scale).abs();
        let roboto = ROBOTO
            .iter()
            .min_by(|a, b| off(a.0, a.1).total_cmp(&off(b.0, b.1)));
        let is_one_of = |pack: &&(f32, f32, &'static [u8])| {
            cfg!(feature = "fonts-any") || roboto.is_some_and(|one| core::ptr::eq(one, *pack))
        };
        let roboto = ROBOTO.iter().filter(is_one_of);
        let roboto = roboto.map(|&(_, _, pack)| (Face::Sans, pack));
        let packs = roboto.chain(PACKS.iter().copied());
        let styles = packs.flat_map(|(face, pack)| {
            let count = pack.len().min(usize::from(number(pack, 0).unwrap_or(0)));
            let style = move |i: usize| {
                let at = i.checked_mul(STYLE)?.checked_add(2)?;
                let before = CHARACTERS.len().checked_mul(GLYPH)?.checked_mul(i)?;
                let first = count.checked_mul(STYLE)?.checked_add(2)?;
                Some(Style {
                    face,
                    weight: number(pack, at)?,
                    size: f32::from(number(pack, at.checked_add(2)?)?),
                    metrics: FontMetrics {
                        ascent: pixels(pack, at.checked_add(4)?)?,
                        descent: pixels(pack, at.checked_add(6)?)?,
                    },
                    pack,
                    glyphs: first.checked_add(before)?,
                })
            };
            (0..count).filter_map(style)
        });
        Self {
            styles: styles.collect(),
            plain,
            last: Cell::new(None),
        }
    }

    /// The style for a text, or the closest that isn't larger, so that the text still has room.
    /// `None` if that is under three quarters of the size.
    fn style(&self, font: &FontSpec<'_>) -> Option<&Style> {
        let face = match font.family {
            #[cfg(feature = "more-fonts")]
            Family::Named(b"gspot") => Face::Heading,
            Family::Monospace => Face::Monospace,
            _ => Face::Sans,
        };
        let asked = (face, font.size, font.weight);
        let place = match self.last.get() {
            Some((last, place)) if last == asked => place,
            _ => {
                let place = self.closest(asked);
                self.last.set(Some((asked, place)));
                place
            }
        };
        self.styles.get(place?)
    }

    fn closest(&self, (face, size, weight): Asked) -> Option<usize> {
        let of_face = self.styles.iter().enumerate();
        let of_face = of_face.filter(|(_, style)| style.face == face);
        // Most texts are in a style that is here.
        // A size is a product of scales such as 4/3, so it can be a little under a whole number.
        let size = (size * 16.0 + 0.5) as u32 as f32 / 16.0;
        let is_it = |(_, style): &(usize, &Style)| style.size == size && style.weight == weight;
        if let Some((place, _)) = of_face.clone().find(is_it) {
            return Some(place);
        }
        let off =
            |style: &Style| (size - style.size) * PIXEL + f32::from(style.weight.abs_diff(weight));
        let fits = |(_, style): &(usize, &Style)| style.size <= size && style.size >= size * 0.75;
        // Of two as close, the larger.
        of_face
            .filter(fits)
            .min_by(|(_, a), (_, b)| off(a).total_cmp(&off(b)).then(b.size.total_cmp(&a.size)))
            .map(|(place, _)| place)
    }

    fn glyph(&self, font: &FontSpec<'_>, c: char) -> Option<Glyph> {
        let style = self.style(font)?;
        let i = match c {
            // The first of them, in order.
            ' '..='~' => usize::try_from(u32::from(c)).ok()?.checked_sub(0x20)?,
            _ => CHARACTERS.binary_search(&c).ok()?,
        };
        let at = style.glyphs.checked_add(i.checked_mul(GLYPH)?)?;
        let record: [u8; GLYPH] = bytes(style.pack, at)?;
        if number(&record, 0)? == LACKS {
            return None;
        }
        let [_, _, left, top, width, height, a, b, c, d] = record;
        let from = usize::try_from(u32::from_le_bytes([a, b, c, d])).ok()?;
        Some(Glyph {
            advance: pixels(&record, 0)?,
            corner: Point::new(
                i8::from_le_bytes([left]).into(),
                i8::from_le_bytes([top]).into(),
            ),
            width,
            height,
            rows: style.pack.get(from..)?,
        })
    }
}

impl<F: Fonts> Fonts for PanelFonts<F> {
    fn metrics(&self, font: &FontSpec<'_>) -> FontMetrics {
        match self.style(font) {
            Some(style) => style.metrics,
            None => self.plain.metrics(font),
        }
    }

    fn advance(&self, font: &FontSpec<'_>, c: char) -> f32 {
        match self.glyph(font, c) {
            Some(glyph) => glyph.advance,
            None => self.plain.advance(font, c),
        }
    }

    fn draw<D: DrawTarget>(
        &self,
        font: &FontSpec<'_>,
        c: char,
        baseline: Point,
        color: D::Color,
        target: &mut D,
    ) -> Result<(), D::Error> {
        let Some(glyph) = self.glyph(font, c) else {
            return self.plain.draw(font, c, baseline, color, target);
        };
        // A document can put a character anywhere, and no panel reaches the ends of an `i32`.
        let at = |from: i32, by: i32| from.saturating_add(by);
        let left = at(baseline.x, glyph.corner.x);
        let top = at(baseline.y, glyph.corner.y);
        let row_bytes = usize::from(glyph.width.div_ceil(8)).max(1);
        for (y, row) in (0..i32::from(glyph.height)).zip(glyph.rows.chunks(row_bytes)) {
            let is_lit = |x: u8| {
                let byte = row.get(usize::from(x / 8)).copied().unwrap_or(0);
                byte & (0x80 >> (x % 8)) != 0
            };
            // Each run of lit pixels.
            let mut start = None;
            for x in 0..=glyph.width {
                match (start, x < glyph.width && is_lit(x)) {
                    (None, true) => start = Some(x),
                    (Some(from), false) => {
                        let corner = Point::new(at(left, i32::from(from)), at(top, y));
                        let size = Size::new(x.saturating_sub(from).into(), 1);
                        target.fill_solid(&Rectangle::new(corner, size), color)?;
                        start = None;
                    }
                    _ => {}
                }
            }
        }
        Ok(())
    }
}
