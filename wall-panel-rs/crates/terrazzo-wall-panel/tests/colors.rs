//! What the player needs of the panel: the pixels it has drawn, and the size of text.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::panic,
    clippy::unwrap_used,
    reason = "a test stops at the first surprise"
)]
mod common;

use common::{Screen, config, draw, panel, scaled_by};
use embedded_graphics::geometry::Size;
use embedded_graphics::pixelcolor::{Rgb565, RgbColor};
use rc_codec::ops::{DrawRect, FloatExpression, FloatWords, PaintData};
use rc_codec::{Header, Op, UntaggedHeader};
use rc_player::Rgb888;
use terrazzo_wall_client::Config;

const SIZE: Size = Size::new(100, 60);

fn document(ops: &[Op<'_>]) -> Vec<u8> {
    let mut document = Vec::new();
    let header = UntaggedHeader {
        major: 1,
        minor: 1,
        patch: 0,
        width: 100,
        height: 60,
        capabilities: 0,
    };
    Header::Untagged(header).encode(&mut document).unwrap();
    for op in ops {
        op.encode(&mut document).unwrap();
    }
    document
}

fn bar(right: f32) -> Op<'static> {
    Op::DrawRect(DrawRect {
        left: 0.0,
        top: 0.0,
        right,
        bottom: 20.0,
    })
}

const WHITE: Op<'_> = Op::PaintData(PaintData {
    words: &[0, 0, 0, 4, 0xFF, 0xFF, 0xFF, 0xFF],
});

#[test]
fn a_translucent_colour_shows_what_is_under_it() {
    // A fifth of black over white.
    let shade = Op::PaintData(PaintData {
        words: &[0, 0, 0, 4, 0x33, 0, 0, 0],
    });
    let design = document(&[WHITE, bar(100.0), shade, bar(50.0)]);
    let mut panel = panel(SIZE, &[(&design, "{}")]);
    let mut screen = Screen::new(SIZE.width, SIZE.height);
    draw(&mut panel, &mut screen, 0);
    let shaded = Rgb888::from(screen.pixels[10]);
    assert!(shaded.r().abs_diff(204) < 9, "{shaded:?}");
    assert_eq!(screen.pixels[60], Rgb565::WHITE);
}

#[test]
fn a_design_can_read_the_size_of_text() {
    for font_scale in [1.0, 1.5] {
        // A bar as long as the system's text is high, as variable 33 has it.
        let read = rc_codec::nan::as_nan(33).to_bits().to_be_bytes();
        let size = Op::FloatExpression(FloatExpression {
            id: 50,
            values: FloatWords::from_bytes(&read).unwrap(),
            animation: FloatWords::EMPTY,
        });
        let design = document(&[size, WHITE, bar(rc_codec::nan::as_nan(50))]);
        let config = Config {
            font_scale,
            ..config(SIZE)
        };
        let mut panel = scaled_by(config, &[(&design, "{}")]);
        let mut screen = Screen::new(SIZE.width, SIZE.height);
        draw(&mut panel, &mut screen, 0);
        let row = screen.pixels.iter().take(100);
        let long = row.filter(|&&pixel| pixel == Rgb565::WHITE).count();
        assert_eq!(long as f32, 14.0 * font_scale);
    }
}
