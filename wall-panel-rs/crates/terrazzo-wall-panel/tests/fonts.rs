//! The packs against the font they are made from, which another rasteriser reads here.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::unwrap_used,
    reason = "a test's own sums, and its panics are its failures"
)]
use std::collections::{BTreeMap, BTreeSet};
use std::convert::Infallible;

use ab_glyph::{Font, FontRef, OutlinedGlyph, PxScale, ScaleFont, VariableFont};
use embedded_graphics::Pixel;
use embedded_graphics::draw_target::DrawTarget;
use embedded_graphics::geometry::{Dimensions, Point, Size};
use embedded_graphics::pixelcolor::BinaryColor;
use embedded_graphics::primitives::Rectangle;
use rc_device::MonoFonts;
use rc_player::{Family, FontSpec, Fonts};
use terrazzo_wall_panel::{CHARACTERS, PanelFonts};

const ROBOTO: &[u8] = include_bytes!("../fonts/roboto.ttf");
/// The sizes and weights of the texts in the home-assistant style's cards.
const STYLES: [(u16, u16); 11] = [
    (10, 400),
    (12, 400),
    (13, 400),
    (15, 400),
    (28, 400),
    (13, 500),
    (15, 500),
    (16, 500),
    (17, 500),
    (22, 500),
    (17, 600),
];

fn spec(size: u16, weight: u16) -> FontSpec<'static> {
    FontSpec {
        family: Family::SansSerif,
        weight,
        italic: false,
        size: size.into(),
    }
}

/// The pixels that are lit, anywhere.
#[derive(Default)]
struct Lit(BTreeSet<(i32, i32)>);

impl Dimensions for Lit {
    fn bounding_box(&self) -> Rectangle {
        Rectangle::new(Point::new(-500, -500), Size::new(1000, 1000))
    }
}

impl DrawTarget for Lit {
    type Color = BinaryColor;
    type Error = Infallible;

    fn draw_iter<I: IntoIterator<Item = Pixel<BinaryColor>>>(
        &mut self,
        pixels: I,
    ) -> Result<(), Infallible> {
        self.0
            .extend(pixels.into_iter().map(|Pixel(p, _)| (p.x, p.y)));
        Ok(())
    }
}

fn lit(fonts: &impl Fonts, font: &FontSpec<'_>, c: char) -> BTreeSet<(i32, i32)> {
    let mut lit = Lit::default();
    let Ok(()) = fonts.draw(font, c, Point::zero(), BinaryColor::On, &mut lit);
    lit.0
}

/// Roboto at a weight, and the scale at which its em square is this many pixels.
fn roboto(size: f32, weight: u16) -> (FontRef<'static>, PxScale) {
    let mut font = FontRef::try_from_slice(ROBOTO).unwrap();
    assert!(font.set_variation(b"wght", weight.into()));
    let scale = PxScale::from(size * font.height_unscaled() / font.units_per_em().unwrap());
    (font, scale)
}

/// How much of each pixel a character covers. It is drawn larger and its pixels are counted, as the
/// rasteriser takes what two strokes both cover twice.
fn coverage(font: &FontRef<'_>, scale: PxScale, c: char) -> BTreeMap<(i32, i32), f32> {
    const FINE: i32 = 16;
    let mut covered = BTreeMap::new();
    let glyph = font.glyph_id(c).with_scale(scale.y * FINE as f32);
    if let Some(mut outline) = font.outline(glyph.id) {
        // They are cut to whole units, and what is outside them ends up elsewhere.
        outline.bounds.min += ab_glyph::point(-1.0, 1.0);
        outline.bounds.max += ab_glyph::point(1.0, -1.0);
        let factor = font.as_scaled(glyph.scale).scale_factor();
        let outline = OutlinedGlyph::new(glyph, outline, factor);
        let corner = outline.px_bounds().min;
        outline.draw(|x, y, part| {
            if part >= 0.5 {
                let (x, y) = (corner.x as i32 + x as i32, corner.y as i32 + y as i32);
                let pixel = (x.div_euclid(FINE), y.div_euclid(FINE));
                *covered.entry(pixel).or_default() += 1.0 / (FINE * FINE) as f32;
            }
        });
    }
    covered
}

fn width(fonts: &impl Fonts, font: &FontSpec<'_>, text: &str) -> f32 {
    text.chars().map(|c| fonts.advance(font, c)).sum()
}

#[test]
fn every_glyph_and_advance_is_the_fonts() {
    glyphs_are_the_fonts(&PanelFonts::new(MonoFonts), STYLES);
}

/// A size at 1.5 is rounded down, so that a text still has room.
#[cfg(feature = "fonts-1.5x")]
#[test]
fn at_one_and_a_half_too() {
    let fonts = PanelFonts::for_scale(MonoFonts, 1.5, 1.0);
    glyphs_are_the_fonts(&fonts, STYLES.map(|(size, weight)| (size * 3 / 2, weight)));
    let asked = FontSpec {
        size: 19.5,
        ..spec(19, 400)
    };
    assert_eq!(fonts.metrics(&asked), fonts.metrics(&spec(19, 400)));
}

/// The sizes that the design server's designs have for a scale of 1.5 with text at 4/3. They are a
/// product of the two, so one can be a little under a whole number.
#[cfg(feature = "fonts-1.5x-text-2x")]
#[test]
fn text_with_a_scale_of_its_own_has_its_sizes() {
    let styles = [
        (20, 400),
        (24, 400),
        (26, 400),
        (30, 400),
        (43, 400),
        (26, 500),
        (30, 500),
        (31, 500),
        (32, 500),
        (38, 500),
        (32, 600),
    ];
    for font_scale in [4.0 / 3.0, 1.33333] {
        let fonts = PanelFonts::for_scale(MonoFonts, 1.5, font_scale);
        glyphs_are_the_fonts(&fonts, styles);
        for (asked, size, weight) in [
            (19.99995, 20, 400),
            (26.500002, 26, 500),
            (29.999, 30, 500),
            (31.000002, 31, 500),
            (43.333336, 43, 400),
        ] {
            let asked = FontSpec {
                size: asked,
                ..spec(size, weight)
            };
            assert_eq!(fonts.metrics(&asked), fonts.metrics(&spec(size, weight)));
        }
    }
}

#[cfg(feature = "fonts-2x")]
#[test]
fn at_two_too() {
    let fonts = PanelFonts::for_scale(MonoFonts, 2.0, 1.0);
    glyphs_are_the_fonts(&fonts, STYLES.map(|(size, weight)| (size * 2, weight)));
    // The status line.
    assert_eq!(fonts.metrics(&spec(36, 400)), fonts.metrics(&spec(34, 500)));
}

fn glyphs_are_the_fonts(fonts: &PanelFonts<MonoFonts>, styles: [(u16, u16); 11]) {
    for (size, weight) in styles {
        let (font, scale) = roboto(size.into(), weight);
        let asked = spec(size, weight);
        let metrics = fonts.metrics(&asked);
        assert!((metrics.ascent - font.as_scaled(scale).ascent()).abs() < 0.01);
        assert!((metrics.descent + font.as_scaled(scale).descent()).abs() < 0.01);
        for c in CHARACTERS {
            let name = format!("{c:?} at {size} px, weight {weight}");
            let id = font.glyph_id(c);
            assert_ne!(id.0, 0, "{name} isn't in the font");
            let advance = font.as_scaled(scale).h_advance(id);
            let own = fonts.advance(&asked, c);
            assert!((own - advance).abs() < 0.01, "{name}: {own}, not {advance}");

            let mut own = lit(fonts, &asked, c);
            for (at, covered) in coverage(&font, scale, c) {
                let is_lit = own.remove(&at);
                // This counts whole sixteenths, so it is off by up to one.
                let is_close = (0.42..0.58).contains(&covered);
                assert!(
                    is_close || is_lit == (covered >= 0.5),
                    "{name}: {at:?} {covered}"
                );
            }
            assert!(own.is_empty(), "{name} is lit outside its outline");
        }
    }
}

#[test]
fn the_weights_can_be_told_apart() {
    let fonts = PanelFonts::new(MonoFonts);
    let ink = |size, weight| -> usize {
        let count = |c| lit(&fonts, &spec(size, weight), c).len();
        "Living room 21.5 °C".chars().map(count).sum()
    };
    for (size, light, heavy) in [(13, 400, 500), (15, 400, 500), (17, 500, 600)] {
        let (light, heavy) = (ink(size, light), ink(size, heavy));
        assert!(heavy * 100 > light * 108, "{size} px: {light} and {heavy}");
    }
}

#[test]
fn a_style_without_a_pack_gets_a_close_one_or_the_plain_font() {
    let fonts = PanelFonts::new(MonoFonts);
    let looks_like = |asked: (u16, u16), pack: (u16, u16)| {
        for c in ['a', '8', '°'] {
            let (asked, pack) = (spec(asked.0, asked.1), spec(pack.0, pack.1));
            assert_eq!(fonts.metrics(&asked), fonts.metrics(&pack));
            assert_eq!(fonts.advance(&asked, c), fonts.advance(&pack, c));
            assert_eq!(lit(&fonts, &asked, c), lit(&fonts, &pack, c), "{asked:?}");
        }
    };
    looks_like((14, 400), (13, 400));
    looks_like((16, 400), (15, 400));
    looks_like((23, 500), (22, 500));
    looks_like((28, 300), (28, 400));
    // The status line. At 1.5, cards have its own size.
    if !cfg!(feature = "fonts-1.5x") {
        looks_like((18, 400), (17, 500));
    }

    // Too small or too large for any, and a family that lines its characters up.
    let mono = FontSpec {
        family: Family::Monospace,
        ..spec(20, 400)
    };
    for asked in [spec(8, 400), spec(76, 400), mono] {
        if cfg!(feature = "more-fonts") && asked.family == Family::Monospace {
            continue;
        }
        assert_eq!(fonts.metrics(&asked), MonoFonts.metrics(&asked));
        assert_eq!(fonts.advance(&asked, 'a'), MonoFonts.advance(&asked, 'a'));
        assert_eq!(lit(&fonts, &asked, 'a'), lit(&MonoFonts, &asked, 'a'));
    }
}

/// So text that a card has room for in Roboto still has it. A heavier one is a little wider.
#[test]
fn what_stands_in_is_hardly_wider_than_roboto() {
    let fonts = PanelFonts::new(MonoFonts);
    let text = "Living room · 21.5 °C";
    for size in 8..=60 {
        for weight in [300, 400, 500, 600, 700] {
            let asked = spec(size, weight);
            if fonts.metrics(&asked) == MonoFonts.metrics(&asked) {
                continue;
            }
            // The font's file has no lighter one than 400.
            let (font, scale) = roboto(size.into(), weight.max(400));
            let font = font.as_scaled(scale);
            let real: f32 = text.chars().map(|c| font.h_advance(font.glyph_id(c))).sum();
            let own = width(&fonts, &asked, text);
            assert!(own <= real * 1.02, "{size}/{weight}: {own}, not {real}");
        }
    }
}

#[test]
fn a_character_that_roboto_lacks_here_comes_from_the_plain_font() {
    let fonts = PanelFonts::new(MonoFonts);
    let asked = spec(15, 400);
    for c in ['Ж', '→', '\u{1F305}'] {
        assert_eq!(fonts.advance(&asked, c), MonoFonts.advance(&asked, c));
        assert_eq!(lit(&fonts, &asked, c), lit(&MonoFonts, &asked, c));
    }
}

#[cfg(feature = "more-fonts")]
#[test]
fn the_other_card_styles_have_their_own_faces() {
    let fonts = PanelFonts::new(MonoFonts);
    let of = |family, size, weight| FontSpec {
        family,
        ..spec(size, weight)
    };
    let heading = of(Family::Named(b"gspot"), 22, 500);
    assert_ne!(lit(&fonts, &heading, 'G'), lit(&fonts, &spec(22, 500), 'G'));
    let mono = of(Family::Monospace, 15, 400);
    assert_eq!(fonts.advance(&mono, 'i'), fonts.advance(&mono, 'm'));
    assert_ne!(fonts.metrics(&mono), MonoFonts.metrics(&mono));
    // It has no ₂.
    assert_eq!(fonts.advance(&mono, '₂'), MonoFonts.advance(&mono, '₂'));
    let bold = lit(&fonts, &spec(28, 700), 'H').len();
    assert!(bold > lit(&fonts, &spec(28, 400), 'H').len());
}
