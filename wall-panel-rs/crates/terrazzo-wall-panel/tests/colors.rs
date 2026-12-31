//! What the player needs of the panel: the pixels it has drawn, the size of text, and leave to lay a
//! card out narrower.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::panic,
    clippy::unwrap_used,
    reason = "a test stops at the first surprise"
)]
mod common;

use common::{Screen, config, draw, panel, posted, scaled_by, tap};
use embedded_graphics::geometry::Size;
use embedded_graphics::pixelcolor::{Rgb565, RgbColor};
use rc_codec::ops::{
    BackgroundModifier, BoxLayout, ClickModifier, ComponentValue, ContainerEnd, DrawRect,
    FloatExpression, FloatWords, HeightModifier, HostNamedAction, LayoutContent, PaintData,
    RootLayout, TextData, WidthModifier,
};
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

/// A white square as wide as the screen, that runs something when it is tapped.
fn square() -> Vec<u8> {
    let frame = |component_id| {
        Op::BoxLayout(BoxLayout {
            component_id,
            animation_id: -1,
            horizontal_positioning: 1,
            vertical_positioning: 4,
        })
    };
    let content = |component_id| Op::LayoutContent(LayoutContent { component_id });
    let side = rc_codec::nan::as_nan(50);
    let text = |id, text| Op::TextData(TextData { id, text });
    let end = || Op::ContainerEnd(ContainerEnd {});
    let (fill, exact) = (1, 6);
    document(&[
        text(90, b"ha"),
        text(91, b"{}"),
        Op::RootLayout(RootLayout { component_id: -1 }),
        frame(-2),
        Op::WidthModifier(WidthModifier {
            kind: fill,
            value: 1.0,
        }),
        Op::ComponentValue(ComponentValue {
            kind: 0,
            component_id: -2,
            value_id: 50,
        }),
        content(-3),
        frame(-4),
        Op::WidthModifier(WidthModifier {
            kind: exact,
            value: side,
        }),
        Op::HeightModifier(HeightModifier {
            kind: exact,
            value: side,
        }),
        Op::ClickModifier(ClickModifier {}),
        Op::HostNamedAction(HostNamedAction {
            text_id: 90,
            value_type: 2,
            value_id: 91,
        }),
        end(),
        Op::BackgroundModifier(BackgroundModifier {
            flags: 0,
            color_id: 0,
            reserve1: 0,
            reserve2: 0,
            r: 1.0,
            g: 1.0,
            b: 1.0,
            a: 1.0,
            shape_type: 0,
        }),
        end(),
        end(),
        end(),
        end(),
    ])
}

#[test]
fn a_card_that_is_too_high_is_narrower_and_takes_taps_there() {
    // 200 dp high, twice as large in pixels.
    let config = Config {
        scale: 2.0,
        ..config(Size::new(800, 400))
    };
    let mut panel = scaled_by(config, &[(&square(), "{}")]);
    let mut screen = Screen::new(800, 400);
    draw(&mut panel, &mut screen, 0);
    let at = |screen: &Screen, x: usize| screen.pixels[20 * 800 + x];
    for (x, color) in [
        (199, Rgb565::BLACK),
        (200, Rgb565::WHITE),
        (599, Rgb565::WHITE),
        (600, Rgb565::BLACK),
    ] {
        assert_eq!(at(&screen, x), color, "{x}");
    }
    tap(&mut panel, 210.0, 200.0);
    assert!(posted(&mut panel).0.contains("/actions/"));
    draw(&mut panel, &mut screen, 1);
    // Beside it there is nothing to tap, so the panel shows what there is: its left edge.
    tap(&mut panel, 190.0, 200.0);
    assert!(!panel.is_waiting());
    draw(&mut panel, &mut screen, 2);
    assert_ne!(at(&screen, 200), Rgb565::WHITE);
    assert_eq!(at(&screen, 230), Rgb565::WHITE);
    assert_eq!(at(&screen, 100), Rgb565::BLACK);
}
