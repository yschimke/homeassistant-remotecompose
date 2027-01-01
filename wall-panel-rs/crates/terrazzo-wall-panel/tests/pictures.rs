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

use common::{Screen, answer, change, draw, panel, scaled};
use embedded_graphics::geometry::Size;
use embedded_graphics::pixelcolor::{Rgb565, RgbColor};
use rc_codec::nan::as_nan;
use rc_codec::ops::{
    BitmapData, ContainerEnd, DrawBitmap, DrawRect, FloatConstant, NamedVariable, PaintData,
    RootLayout,
};
use rc_codec::{Header, Op, UntaggedHeader};
use rc_device::MonoFonts;
use rc_player::{NextFrame, Time};
use terrazzo_wall_client::Step;
use terrazzo_wall_panel::{PanelFonts, Prepared, WallPanel};

static CLOCK: AtomicU64 = AtomicU64::new(0);
const SIZE: Size = Size::new(100, 60);
/// 64 by 32: red on the left, blue on the right.
const JPEG: &[u8] = include_bytes!("fixtures/halves.jpg");
const VALUES: &str = r#"{"camera.s0.picture_url": "/api/pictures/1"}"#;

/// A document with this bitmap in a box of 64 by 32 at the corner.
fn document(width: i32, height: i32, bitmap: &[u8]) -> Vec<u8> {
    drawing(&[(0.0, width, height, bitmap)])
}

fn drawing(bitmaps: &[(f32, i32, i32, &[u8])]) -> Vec<u8> {
    drawing_and(&[], bitmaps)
}

/// A document with these operations and then these bitmaps, each in a box of 64 by 32 this far down
/// and over the one before.
fn drawing_and(first: &[Op<'_>], bitmaps: &[(f32, i32, i32, &[u8])]) -> Vec<u8> {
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
    for op in first {
        op.encode(&mut document).unwrap();
    }
    for (image_id, &(top, width, height, bitmap)) in (60..).zip(bitmaps) {
        for op in [
            Op::BitmapData(BitmapData {
                image_id,
                width,
                height,
                bitmap,
            }),
            Op::DrawBitmap(DrawBitmap {
                image_id,
                left: 0.0,
                top,
                right: 64.0,
                bottom: top + 32.0,
                description_id: 0,
            }),
        ] {
            op.encode(&mut document).unwrap();
        }
    }
    for op in [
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

const PNG: i32 = 1 << 16;

/// A PNG of one pixel.
fn dot(color: Rgb565) -> Vec<u8> {
    let pixel = [color.r() << 3, color.g() << 2, color.b() << 3];
    png(1, 1, png::ColorType::Rgb, &pixel)
}

/// What is red and then covered in blue, by two pictures inside the design.
fn covered() -> Vec<u8> {
    let [red, blue] = [Rgb565::RED, Rgb565::BLUE].map(dot);
    drawing(&[(0.0, PNG | 1, 1, &red), (0.0, PNG | 1, 1, &blue)])
}

/// The color there in each frame until it is still, one after the other, without repeats.
fn seen(panel: &mut WallPanel<Rgb565>, screen: &mut Screen, y: u32) -> Vec<Rgb565> {
    let mut seen = Vec::new();
    for _ in 0..9 {
        let next = draw(panel, screen, 0).next;
        seen.push(at(screen, 2, y));
        if next != NextFrame::Now {
            seen.dedup();
            return seen;
        }
    }
    panic!("it never settles");
}

#[test]
fn pictures_inside_a_design_are_shown_together() {
    let mut panel = panel(SIZE, &[(&covered(), "{}")]);
    let mut screen = Screen::new(100, 60);
    // The rest of the design doesn't wait for them, and each has a frame's time of its own.
    for _ in 0..2 {
        let frame = draw(&mut panel, &mut screen, 0);
        assert_eq!(frame.next, NextFrame::Now);
        assert_eq!(at(&screen, 2, 16), Rgb565::BLACK);
    }
    assert!(panel.decoded_picture().is_some(), "it says so at once");
    assert_eq!(seen(&mut panel, &mut screen, 16), [Rgb565::BLUE]);
    assert_eq!(panel.picture_problem(), None);
}

#[test]
fn values_that_change_while_pictures_are_decoded_are_in_the_next_frame() {
    let [red, blue] = [Rgb565::RED, Rgb565::BLUE].map(dot);
    // A white bar at the right, as far down as the value says.
    let bar = [
        Op::NamedVariable(NamedVariable {
            var_id: 50,
            var_type: 1,
            name: b"USER:light.s0.brightness",
        }),
        Op::FloatConstant(FloatConstant { id: 50, value: 0.0 }),
        Op::PaintData(PaintData {
            words: &[0, 0, 0, 4, 0xFF, 0xFF, 0xFF, 0xFF],
        }),
        Op::DrawRect(DrawRect {
            left: 80.0,
            top: 0.0,
            right: 100.0,
            bottom: as_nan(50),
        }),
    ];
    let design = drawing_and(&bar, &[(0.0, PNG | 1, 1, &red), (0.0, PNG | 1, 1, &blue)]);
    let mut panel = panel(SIZE, &[(&design, r#"{"light.s0.brightness": 10.0}"#)]);
    let mut screen = Screen::new(100, 60);
    draw(&mut panel, &mut screen, 0);
    draw(&mut panel, &mut screen, 0);
    let bar = |screen: &Screen| [5, 20, 40].map(|y| at(screen, 90, y) == Rgb565::WHITE);
    assert_eq!(bar(&screen), [true, false, false]);
    change(&mut panel, r#"{"light.s0.brightness": 30.0}"#);
    draw(&mut panel, &mut screen, 0);
    assert_eq!(bar(&screen), [true, true, false]);
    assert_eq!(seen(&mut panel, &mut screen, 16), [Rgb565::BLUE]);
    assert_eq!(bar(&screen), [true, true, false]);
}

#[test]
fn a_damaged_picture_does_not_keep_the_others_waiting() {
    let [red, blue] = [Rgb565::RED, Rgb565::BLUE].map(dot);
    let (red, blue) = (&red[..], &blue[..]);
    // Not a picture, and one of another size than the design says.
    for (width, damaged) in [(1, &b"?"[..]), (2, blue)] {
        for (first, last) in [(true, false), (false, true)] {
            let bad = (0.0, PNG | width, 1, damaged);
            let mut all = vec![(0.0, PNG | 1, 1, red), (0.0, PNG | 1, 1, blue)];
            if first {
                all.insert(0, bad);
            }
            if last {
                all.push(bad);
            }
            let mut panel = panel(SIZE, &[(&drawing(&all), "{}")]);
            let mut screen = Screen::new(100, 60);
            let seen = seen(&mut panel, &mut screen, 16);
            assert_eq!(seen, [Rgb565::BLACK, Rgb565::BLUE]);
            assert!(panel.picture_problem().is_some());
        }
    }
}

#[test]
fn a_cameras_picture_and_those_inside_do_not_wait_for_each_other() {
    let [red, blue] = [Rgb565::RED, Rgb565::BLUE].map(dot);
    let url = b"rc-slot://camera.s0/entity_picture";
    let camera = (28.0, 1 << 16 | 64, 1 << 16 | 32, &url[..]);
    let (red, blue) = ((0.0, PNG | 1, 1, &red[..]), (0.0, PNG | 1, 1, &blue[..]));
    for all in [
        [camera, red, blue],
        [red, camera, blue],
        [red, blue, camera],
    ] {
        // It comes after them.
        let mut late = panel(SIZE, &[(&drawing(&all), VALUES)]);
        let mut screen = Screen::new(100, 60);
        let inside = seen(&mut late, &mut screen, 16);
        assert_eq!(inside, [Rgb565::BLACK, Rgb565::BLUE]);
        answer(&mut late, 200, JPEG);
        assert!(seen(&mut late, &mut screen, 50).last().unwrap().r() > 28);

        // It comes while one of them is decoded.
        let mut early = panel(SIZE, &[(&drawing(&all), VALUES)]);
        let mut screen = Screen::new(100, 60);
        draw(&mut early, &mut screen, 0);
        draw(&mut early, &mut screen, 0);
        answer(&mut early, 200, JPEG);
        let inside = seen(&mut early, &mut screen, 16);
        assert!(!inside.contains(&Rgb565::RED), "{inside:?}");
        assert_eq!(inside.last(), Some(&Rgb565::BLUE));
        assert!(at(&screen, 2, 50).r() > 28);
    }
}

#[test]
fn a_page_turned_while_its_pictures_are_decoded_starts_over() {
    let design = covered();
    let mut panel = panel(SIZE, &[(&design, "{}"), (&design, "{}")]);
    let mut screen = Screen::new(100, 60);
    draw(&mut panel, &mut screen, 0);
    draw(&mut panel, &mut screen, 0);
    for forward in [true, false] {
        panel.page(forward);
        let turned = seen(&mut panel, &mut screen, 16);
        assert_eq!(turned, [Rgb565::BLACK, Rgb565::BLUE]);
    }
}

#[test]
fn a_page_drawn_ahead_shows_its_pictures_together_too() {
    let plain = drawing(&[]);
    let mut panel = panel(SIZE, &[(&plain, "{}"), (&covered(), "{}")]);
    let mut screen = Screen::new(100, 60);
    let mut spare = Screen::new(100, 60);
    settle(&mut panel, &mut screen);
    let fonts = PanelFonts::new(MonoFonts);
    while panel.prepare(true, Time::at(0), &mut spare, &fonts) == Ok(Prepared::Some) {}
    panel.page(true);
    assert_eq!(panel.take_turned(), Some(true));
    let seen = seen(&mut panel, &mut spare, 16);
    assert_eq!(seen, [Rgb565::BLACK, Rgb565::BLUE]);
}
