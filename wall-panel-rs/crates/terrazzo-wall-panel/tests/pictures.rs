//! A camera's picture and those inside a design, from the document to the frame.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::panic,
    clippy::unwrap_used,
    reason = "a test stops at the first surprise"
)]
mod common;

use std::sync::atomic::{AtomicU64, Ordering};

use common::{Screen, answer, draw, panel, scaled};
use embedded_graphics::geometry::Size;
use embedded_graphics::pixelcolor::{Rgb565, RgbColor};
use rc_codec::ops::{BitmapData, ContainerEnd, DrawBitmap, RootLayout};
use rc_codec::{Header, Op, UntaggedHeader};
use rc_player::NextFrame;
use terrazzo_wall_client::Step;
use terrazzo_wall_panel::WallPanel;

static CLOCK: AtomicU64 = AtomicU64::new(0);
const SIZE: Size = Size::new(100, 60);
/// 64 by 32: red on the left, blue on the right.
const JPEG: &[u8] = include_bytes!("fixtures/halves.jpg");
const VALUES: &str = r#"{"camera.s0.picture_url": "/api/pictures/1"}"#;

/// A document with this bitmap in a box of 64 by 32 at the corner.
fn document(width: i32, height: i32, bitmap: &[u8]) -> Vec<u8> {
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
    for op in [
        Op::BitmapData(BitmapData {
            image_id: 60,
            width,
            height,
            bitmap,
        }),
        Op::DrawBitmap(DrawBitmap {
            image_id: 60,
            left: 0.0,
            top: 0.0,
            right: 64.0,
            bottom: 32.0,
            description_id: 0,
        }),
        Op::RootLayout(RootLayout { component_id: 1 }),
        Op::ContainerEnd(ContainerEnd {}),
    ] {
        op.encode(&mut document).unwrap();
    }
    document
}

fn camera() -> Vec<u8> {
    document(
        1 << 16 | 64,
        1 << 16 | 32,
        b"rc-slot://camera.s0/entity_picture",
    )
}

fn inside(width: u32, height: u32, png: &[u8]) -> Vec<u8> {
    document(1 << 16 | width as i32, height as i32, png)
}

fn png(width: u32, height: u32, color: png::ColorType, pixels: &[u8]) -> Vec<u8> {
    let mut bytes = Vec::new();
    let mut encoder = png::Encoder::new(&mut bytes, width, height);
    encoder.set_color(color);
    let mut writer = encoder.write_header().unwrap();
    writer.write_image_data(pixels).unwrap();
    writer.finish().unwrap();
    bytes
}

/// Draws until there is nothing more to draw.
fn settle(panel: &mut WallPanel<Rgb565>, screen: &mut Screen) {
    for _ in 0..9 {
        if draw(panel, screen, 0).next != NextFrame::Now {
            return;
        }
    }
    panic!("it never settles");
}

fn at(screen: &Screen, x: u32, y: u32) -> Rgb565 {
    screen.pixels[(y * screen.size.width + x) as usize]
}

fn is_halves(screen: &Screen, scale: u32) {
    let near = |a: Rgb565, b: Rgb565| a.r().abs_diff(b.r()) < 3 && a.b().abs_diff(b.b()) < 3;
    let [left, right] = [2, 61].map(|x| at(screen, x * scale, 16 * scale));
    assert!(near(left, Rgb565::RED), "{left:?}");
    assert!(near(right, Rgb565::BLUE), "{right:?}");
    assert_eq!(at(screen, 70 * scale, 16 * scale), Rgb565::BLACK);
}

#[test]
fn a_cameras_picture_is_fetched_at_its_size_and_shown() {
    for scale in [1, 2] {
        let size = Size::new(100 * scale, 60 * scale);
        let mut panel = scaled(scale as f32, size, &[(&camera(), VALUES)]);
        let mut screen = Screen::new(size.width, size.height);
        // Each look at it takes 20 ms.
        panel.set_clock(|| CLOCK.fetch_add(20, Ordering::Relaxed));
        settle(&mut panel, &mut screen);
        assert_eq!(at(&screen, 2, 16), Rgb565::BLACK);

        let path = answer(&mut panel, 200, JPEG);
        let want = format!("w={}&h={}", 64 * scale, 32 * scale);
        assert!(
            path.starts_with("/api/pictures/1?") && path.contains(&want),
            "{path}"
        );
        settle(&mut panel, &mut screen);
        is_halves(&screen, scale);
        let decoded = panel.decoded_picture().unwrap();
        assert_eq!(decoded.size, Size::new(64, 32));
        assert_eq!(decoded.ms, 20);
        assert_eq!(panel.decoded_picture(), None);
        assert_eq!(panel.status(), "");
        assert_eq!(panel.picture_problem(), None);
    }
}

#[test]
fn a_poll_gives_way_to_a_picture_only() {
    let mut panel = panel(SIZE, &[(&camera(), VALUES)]);
    let mut screen = Screen::new(100, 60);
    // Before the first frame nobody knows that there is one.
    let Step::Request(poll) = panel.step() else {
        panic!("no poll")
    };
    assert!(poll.is_poll() && !panel.is_waiting());
    settle(&mut panel, &mut screen);
    assert!(panel.is_waiting());
    let Step::Request(picture) = panel.step() else {
        panic!("no picture")
    };
    assert!(
        !picture.is_poll() && !panel.is_waiting(),
        "it gives way to itself"
    );
    // One that isn't there isn't asked for at once again.
    panel.handle(&picture, 404, b"");
    assert!(!panel.is_waiting());
    assert!(matches!(panel.step(), Step::Request(request) if request.is_poll()));
    assert!(!panel.is_waiting());
}

#[test]
fn what_is_no_jpeg_leaves_the_rest_and_says_so_once() {
    let mut panel = panel(SIZE, &[(&camera(), VALUES)]);
    let mut screen = Screen::new(100, 60);
    settle(&mut panel, &mut screen);
    answer(&mut panel, 200, &JPEG[..200]);
    settle(&mut panel, &mut screen);
    let problem = panel.picture_problem().unwrap();
    assert!(problem.contains("isn't a JPEG"), "{problem}");
    draw(&mut panel, &mut screen, 1);
    assert_eq!(panel.picture_problem(), None);
}

#[test]
fn a_png_in_the_design_is_shown_where_it_is_not_clear() {
    // Four pixels: red, nothing, almost nothing, and blue that is half there.
    let pixels = [
        [255, 0, 0, 255],
        [9, 9, 9, 0],
        [0, 255, 0, 0x7F],
        [0, 0, 255, 0x80],
    ];
    let bytes = png(4, 1, png::ColorType::Rgba, pixels.as_flattened());
    let mut panel = panel(SIZE, &[(&inside(4, 1, &bytes), "{}")]);
    let mut screen = Screen::new(100, 60);
    // The rest of the design doesn't wait for it.
    let first = draw(&mut panel, &mut screen, 0);
    assert!(first.is_drawn && first.next == NextFrame::Now);
    assert_eq!(at(&screen, 2, 16), Rgb565::BLACK);
    settle(&mut panel, &mut screen);
    let shown = [2, 20, 40, 60].map(|x| at(&screen, x, 16));
    assert_eq!(
        shown,
        [Rgb565::RED, Rgb565::BLACK, Rgb565::BLACK, Rgb565::BLUE]
    );
    assert_eq!(panel.picture_problem(), None);
}

#[test]
fn other_pictures_in_a_design_are_read_too() {
    let gray = png(2, 1, png::ColorType::Grayscale, &[0xFF, 0]);
    let mut shown = panel(SIZE, &[(&inside(2, 1, &gray), "{}")]);
    let mut screen = Screen::new(100, 60);
    settle(&mut shown, &mut screen);
    assert_eq!(
        [2, 60].map(|x| at(&screen, x, 16)),
        [Rgb565::WHITE, Rgb565::BLACK]
    );

    let mut shown = panel(SIZE, &[(&inside(64, 32, JPEG), "{}")]);
    settle(&mut shown, &mut screen);
    is_halves(&screen, 1);
}

#[test]
fn a_damaged_picture_in_a_design_leaves_the_rest() {
    let good = png(2, 1, png::ColorType::Rgb, &[255; 6]);
    let huge = png(2000, 2000, png::ColorType::Grayscale, &vec![0; 4_000_000]);
    for (document, why) in [
        (inside(2, 1, &good[..good.len() / 2]), "isn't a PNG"),
        (inside(2, 1, b""), "isn't a PNG"),
        (inside(3, 1, &good), "isn't the size"),
        (inside(2000, 2000, &huge), "too large"),
    ] {
        let mut panel = panel(SIZE, &[(&document, "{}")]);
        let mut screen = Screen::new(100, 60);
        settle(&mut panel, &mut screen);
        let problem = panel.picture_problem().unwrap();
        assert!(problem.contains(why), "{problem}");
        assert_eq!(at(&screen, 2, 16), Rgb565::BLACK);
        assert_eq!(panel.status(), "");
    }
}
