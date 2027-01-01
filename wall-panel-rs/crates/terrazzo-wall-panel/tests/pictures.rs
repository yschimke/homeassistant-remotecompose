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

/// A document with this PNG in the corner, each of its pixels one of the screen's.
fn exact(width: i32, height: i32, png: &[u8]) -> Vec<u8> {
    sized(&[], width as f32, &[(0.0, PNG | width, height, png)])
}

fn drawing(bitmaps: &[(f32, i32, i32, &[u8])]) -> Vec<u8> {
    drawing_and(&[], bitmaps)
}

/// A document with these operations and then these bitmaps, each in a box of 64 by 32 this far down
/// and over the one before.
fn drawing_and(first: &[Op<'_>], bitmaps: &[(f32, i32, i32, &[u8])]) -> Vec<u8> {
    sized(first, 64.0, bitmaps)
}

/// The same with boxes of this width.
fn sized(first: &[Op<'_>], right: f32, bitmaps: &[(f32, i32, i32, &[u8])]) -> Vec<u8> {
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
                right,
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
    panel.page(true);
    let turned = seen(&mut panel, &mut screen, 16);
    assert_eq!(turned, [Rgb565::BLACK, Rgb565::BLUE]);
}

/// Does all there is to do for the next page, in `spare`. Says how many steps that took.
fn prepare(panel: &mut WallPanel<Rgb565>, forward: bool, spare: &mut Screen) -> usize {
    let fonts = PanelFonts::new(MonoFonts);
    let mut step = || panel.prepare(forward, Time::at(0), spare, &fonts);
    (0..200)
        .take_while(|_| step() == Ok(Prepared::Some))
        .count()
}

#[test]
fn a_page_made_ready_has_its_pictures_when_it_is_turned_to() {
    let plain = drawing(&[]);
    let mut panel = panel(SIZE, &[(&plain, "{}"), (&covered(), "{}")]);
    let (mut screen, mut spare) = (Screen::new(100, 60), Screen::new(100, 60));
    settle(&mut panel, &mut screen);
    // It loads, draws, decodes both, and draws them.
    assert!(prepare(&mut panel, true, &mut spare) >= 5);
    assert_eq!(at(&spare, 2, 16), Rgb565::BLUE);
    panel.page(true);
    assert_eq!(panel.take_turned(), Some(true));
    assert_eq!(seen(&mut panel, &mut spare, 16), [Rgb565::BLUE]);
}

#[test]
fn a_page_turned_to_early_goes_on_with_its_pictures() {
    // Any number of steps before it, and both pictures are still shown together.
    for steps in 2..6 {
        let plain = drawing(&[]);
        let mut panel = panel(SIZE, &[(&plain, "{}"), (&covered(), "{}")]);
        let (mut screen, mut spare) = (Screen::new(100, 60), Screen::new(100, 60));
        settle(&mut panel, &mut screen);
        let fonts = PanelFonts::new(MonoFonts);
        for _ in 0..steps {
            let done = panel.prepare(true, Time::at(0), &mut spare, &fonts);
            assert_eq!(done, Ok(Prepared::Some));
        }
        panel.page(true);
        assert_eq!(panel.take_turned(), Some(true));
        let seen = seen(&mut panel, &mut spare, 16);
        assert!(!seen.contains(&Rgb565::RED), "{steps}: {seen:?}");
        assert_eq!(seen.last(), Some(&Rgb565::BLUE), "{steps}");
    }
}

#[test]
fn a_cameras_picture_is_not_fetched_ahead() {
    let plain = drawing(&[]);
    let mut panel = panel(SIZE, &[(&plain, "{}"), (&camera(), VALUES)]);
    let (mut screen, mut spare) = (Screen::new(100, 60), Screen::new(100, 60));
    settle(&mut panel, &mut screen);
    prepare(&mut panel, true, &mut spare);
    assert!(matches!(panel.step(), Step::Request(request) if request.is_poll()));
    assert!(!panel.is_waiting());
    panel.page(true);
    settle(&mut panel, &mut spare);
    assert!(answer(&mut panel, 200, JPEG).starts_with("/api/pictures/1?"));
    settle(&mut panel, &mut spare);
    is_halves(&spare, 1);
}

#[test]
fn the_page_just_left_keeps_its_pictures() {
    let plain = drawing(&[]);
    let mut panel = panel(SIZE, &[(&covered(), "{}"), (&plain, "{}")]);
    let mut screen = Screen::new(100, 60);
    settle(&mut panel, &mut screen);
    assert!(panel.decoded_picture().is_some());
    panel.page(true);
    settle(&mut panel, &mut screen);
    panel.page(false);
    assert_eq!(seen(&mut panel, &mut screen, 16), [Rgb565::BLUE]);
    assert_eq!(panel.decoded_picture(), None, "nothing was decoded again");
}

#[test]
fn pictures_of_other_pages_go_when_memory_is_short() {
    static FREE: AtomicU64 = AtomicU64::new(0);
    let free = |bytes| FREE.store(bytes, Ordering::Relaxed);
    let plain = drawing(&[]);
    let new = || {
        let mut panel = panel(SIZE, &[(&plain, "{}"), (&covered(), "{}")]);
        panel.set_free(|| FREE.load(Ordering::Relaxed) as usize);
        panel
    };
    let (mut screen, mut spare) = (Screen::new(100, 60), Screen::new(100, 60));
    // None is decoded ahead then, and the rest is as ready as ever.
    free(1_200_000);
    let mut panel = new();
    settle(&mut panel, &mut screen);
    assert_eq!(prepare(&mut panel, true, &mut spare), 2);
    assert_eq!(at(&spare, 2, 16), Rgb565::BLACK);
    panel.page(true);
    assert_eq!(panel.take_turned(), Some(true));
    let turned = seen(&mut panel, &mut spare, 16);
    assert_eq!(turned, [Rgb565::BLACK, Rgb565::BLUE]);
    // Nor kept.
    panel.page(false);
    settle(&mut panel, &mut screen);
    panel.page(true);
    let turned = seen(&mut panel, &mut spare, 16);
    assert_eq!(turned, [Rgb565::BLACK, Rgb565::BLUE]);

    // Those that are there go when it gets short later.
    free(4_000_000);
    let mut panel = new();
    settle(&mut panel, &mut screen);
    prepare(&mut panel, true, &mut spare);
    assert_eq!(at(&spare, 2, 16), Rgb565::BLUE);
    free(1_000_000);
    assert!(prepare(&mut panel, true, &mut spare) > 0);
    assert_eq!(at(&spare, 2, 16), Rgb565::BLACK);
    assert_eq!(prepare(&mut panel, true, &mut spare), 0, "once");
}

/// Something of every shade, with parts that repeat, the same each time.
fn noise(bytes: usize) -> Vec<u8> {
    let mut last = 1_u32;
    (0..bytes)
        .map(|i| {
            last = last.wrapping_mul(1_103_515_245).wrapping_add(12_345);
            let steady = (i / 3) as u8;
            if i / 40 % 3 == 0 {
                steady
            } else {
                steady ^ (last >> 20) as u8
            }
        })
        .collect()
}

/// The same picture as another decoder reads it.
fn reference(bytes: &[u8]) -> Vec<Option<Rgb565>> {
    let mut decoder = png::Decoder::new(std::io::Cursor::new(bytes));
    decoder.set_transformations(png::Transformations::normalize_to_color8());
    let mut reader = decoder.read_info().unwrap();
    let mut out = vec![0; reader.output_buffer_size().unwrap()];
    let info = reader.next_frame(&mut out).unwrap();
    let pixels = out[..info.buffer_size()].chunks_exact(info.color_type.samples());
    let all = pixels.map(|p| match *p {
        [v] => [v, v, v, 255],
        [v, a] => [v, v, v, a],
        [r, g, b] => [r, g, b, 255],
        [r, g, b, a] => [r, g, b, a],
        _ => panic!("no pixel"),
    });
    all.map(|[r, g, b, a]| (a >= 128).then(|| Rgb565::new(r >> 3, g >> 2, b >> 3)))
        .collect()
}

#[test]
fn every_kind_of_png_is_read_as_another_decoder_does() {
    use png::{BitDepth, ColorType, Filter};
    const KINDS: [(ColorType, usize, &[BitDepth]); 5] = {
        use BitDepth::{Eight, Four, One, Sixteen, Two};
        [
            (ColorType::Grayscale, 1, &[One, Two, Four, Eight, Sixteen]),
            (ColorType::Rgb, 3, &[Eight, Sixteen]),
            (ColorType::Indexed, 1, &[One, Two, Four, Eight]),
            (ColorType::GrayscaleAlpha, 2, &[Eight, Sixteen]),
            (ColorType::Rgba, 4, &[Eight, Sixteen]),
        ]
    };
    let filters = [
        Filter::NoFilter,
        Filter::Sub,
        Filter::Up,
        Filter::Avg,
        Filter::Paeth,
        Filter::Adaptive,
    ];
    // Of a width that doesn't fill its last byte, in a box as large as it is.
    let (width, height) = (61_usize, 32_usize);
    for (color, channels, depths) in KINDS {
        for &depth in depths {
            for filter in filters {
                let mut bytes = Vec::new();
                let mut encoder = png::Encoder::new(&mut bytes, width as u32, height as u32);
                encoder.set_color(color);
                encoder.set_depth(depth);
                encoder.set_filter(filter);
                if color == ColorType::Indexed {
                    encoder.set_palette(noise(3 << (depth as u8)));
                    encoder.set_trns(vec![0, 127, 128, 255]);
                }
                let row = (width * channels * depth as usize).div_ceil(8);
                let mut writer = encoder.write_header().unwrap();
                writer.write_image_data(&noise(row * height)).unwrap();
                writer.finish().unwrap();
                let what = format!("{color:?} {depth:?} {filter:?}");

                let document = exact(width as i32, height as i32, &bytes);
                let mut panel = panel(SIZE, &[(&document, "{}")]);
                let mut screen = Screen::new(100, 60);
                settle(&mut panel, &mut screen);
                assert_eq!(panel.picture_problem(), None, "{what}");
                for (i, want) in reference(&bytes).into_iter().enumerate() {
                    let (x, y) = (i % width, i / width);
                    let want = want.unwrap_or(Rgb565::BLACK);
                    let is = at(&screen, x as u32, y as u32);
                    assert_eq!(is, want, "{what} at {x}, {y}");
                }
            }
        }
    }
}

#[test]
fn one_color_of_a_png_can_be_clear() {
    use BitDepth::{Eight, Four, One, Sixteen, Two};
    use png::{BitDepth, ColorType};
    let (width, height) = (16_usize, 32_usize);
    for (color, depth) in [
        (ColorType::Grayscale, One),
        (ColorType::Grayscale, Two),
        (ColorType::Grayscale, Four),
        (ColorType::Grayscale, Eight),
        (ColorType::Grayscale, Sixteen),
        (ColorType::Rgb, Eight),
        (ColorType::Rgb, Sixteen),
    ] {
        let channels = color.samples();
        let bits = depth as usize;
        let row = (width * channels * bits).div_ceil(8);
        // Only a few colors, and some that differ from the clear one in the last bit of one channel.
        let pixels: Vec<u8> = noise(row * height).iter().map(|v| v & 0x11).collect();
        let clear: Vec<u8> = match bits {
            16 => pixels[..channels * 2].to_vec(),
            8 => pixels[..channels].iter().flat_map(|v| [0, *v]).collect(),
            _ => vec![0, pixels[0] >> (8 - bits)],
        };
        let mut bytes = Vec::new();
        let mut encoder = png::Encoder::new(&mut bytes, width as u32, height as u32);
        encoder.set_color(color);
        encoder.set_depth(depth);
        encoder.set_trns(clear);
        let mut writer = encoder.write_header().unwrap();
        writer.write_image_data(&pixels).unwrap();
        writer.finish().unwrap();
        let what = format!("{color:?} {depth:?}");

        let document = exact(width as i32, height as i32, &bytes);
        let mut panel = panel(SIZE, &[(&document, "{}")]);
        let mut screen = Screen::new(100, 60);
        settle(&mut panel, &mut screen);
        assert_eq!(panel.picture_problem(), None, "{what}");
        let all = reference(&bytes);
        assert!(all.contains(&None) && all.iter().any(Option::is_some));
        for (i, want) in all.into_iter().enumerate() {
            let is = at(&screen, (i % width) as u32, (i / width) as u32);
            assert_eq!(is, want.unwrap_or(Rgb565::BLACK), "{what} at {i}");
        }
    }
}

#[test]
fn a_cameras_next_picture_does_not_go_on_with_the_last() {
    static NOW: AtomicU64 = AtomicU64::new(0);
    let plain = |v: u8| -> Vec<u8> {
        let noise = noise(400 * 300 * 3);
        let pixels: Vec<u8> = noise.iter().map(|n| if v == 0 { *n } else { v }).collect();
        png(400, 300, png::ColorType::Rgb, &pixels)
    };
    let (first, second) = (plain(0), plain(0xFF));
    let mut panel = panel(SIZE, &[(&camera(), VALUES)]);
    let mut screen = Screen::new(100, 60);
    panel.set_clock(|| NOW.fetch_add(5, Ordering::Relaxed));
    settle(&mut panel, &mut screen);
    answer(&mut panel, 200, &first);
    draw(&mut panel, &mut screen, 0);
    draw(&mut panel, &mut screen, 0);
    assert_eq!(panel.decoded_picture(), None, "it takes longer than a draw");
    // The camera has another address for it, which is asked for at once.
    change(
        &mut panel,
        r#"{"camera.s0.picture_url": "/api/pictures/2"}"#,
    );
    assert!(answer(&mut panel, 200, &second).starts_with("/api/pictures/2"));
    while draw(&mut panel, &mut screen, 0).next == NextFrame::Now {}
    assert_eq!(panel.picture_problem(), None);
    assert_eq!(at(&screen, 2, 16), Rgb565::WHITE);
}

#[test]
fn a_png_is_unpacked_however_it_was_packed() {
    use png::{Compression, Filter};
    let (width, height) = (97, 32);
    let row = width * 3;
    let noise = noise(row * height);
    // What comes again at once, after a few bytes, after some rows, and never.
    let again = |every: usize| -> Vec<u8> {
        let bytes = (0..row * height).map(|i| noise[i % every]);
        bytes.collect()
    };
    let mut all = [1, 2, 3, 7, 40, row * 5].map(again).to_vec();
    all.push(noise.iter().map(|v| v & 3).collect());
    all.push(noise.clone());
    for (which, pixels) in all.iter().enumerate() {
        for packed in [
            Compression::NoCompression,
            Compression::Fastest,
            Compression::Balanced,
            Compression::High,
        ] {
            let mut bytes = Vec::new();
            let mut encoder = png::Encoder::new(&mut bytes, width as u32, height as u32);
            encoder.set_color(png::ColorType::Rgb);
            encoder.set_compression(packed);
            encoder.set_filter(Filter::NoFilter);
            let mut writer = encoder.write_header().unwrap();
            writer.write_image_data(pixels).unwrap();
            writer.finish().unwrap();

            let document = exact(width as i32, height as i32, &bytes);
            let mut panel = panel(SIZE, &[(&document, "{}")]);
            let mut screen = Screen::new(100, 60);
            settle(&mut panel, &mut screen);
            assert_eq!(panel.picture_problem(), None, "{which} {packed:?}");
            for (i, want) in reference(&bytes).into_iter().enumerate() {
                let is = at(&screen, (i % width) as u32, (i / width) as u32);
                assert_eq!(Some(is), want, "{which} {packed:?} at {i}");
            }
        }
    }
}

#[test]
fn a_large_picture_is_decoded_in_parts() {
    static NOW: AtomicU64 = AtomicU64::new(0);
    let (width, height) = (400, 300);
    let pixels = noise(width * height * 3);
    let bytes = png(width as u32, height as u32, png::ColorType::Rgb, &pixels);
    let document = inside(width as u32, height as u32, &bytes);
    let plain = drawing(&[]);
    let mut whole = panel(SIZE, &[(&document, "{}")]);
    let mut want = Screen::new(100, 60);
    settle(&mut whole, &mut want);

    // Each look at the clock takes 1 ms.
    let mut panel = panel(SIZE, &[(&plain, "{}"), (&document, "{}")]);
    panel.set_clock(|| NOW.fetch_add(1, Ordering::Relaxed));
    let (mut screen, mut spare) = (Screen::new(100, 60), Screen::new(100, 60));
    settle(&mut panel, &mut screen);
    assert!(prepare(&mut panel, true, &mut spare) > 8);
    assert!(spare.pixels == want.pixels);
    // Turned to in between, it goes on, with looks at the rest.
    panel.page(true);
    settle(&mut panel, &mut spare);
    panel.page(false);
    panel.page(true);
    settle(&mut panel, &mut screen);
    assert!(screen.pixels == want.pixels);
}

#[test]
fn a_damaged_png_is_told_wherever_it_ends() {
    let good = png(61, 32, png::ColorType::Rgba, &noise(61 * 32 * 4));
    for end in (0..good.len() - 16).step_by(97) {
        let mut panel = panel(SIZE, &[(&inside(61, 32, &good[..end]), "{}")]);
        settle(&mut panel, &mut Screen::new(100, 60));
        let problem = panel.picture_problem().unwrap();
        assert!(problem.contains("isn't a PNG"), "{end}: {problem}");
    }
}
