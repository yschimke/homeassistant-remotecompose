//! What a tap on nothing shows, and swipes that start anywhere, on a frame buffer in memory.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::panic,
    clippy::unwrap_used,
    reason = "a test stops at the first surprise"
)]
mod common;

use common::{
    FIXTURES, Screen, answer, change, design, draw, panel, posted, scaled, scaled_by, tap, touch,
    values,
};
use embedded_graphics::geometry::Size;
use embedded_graphics::pixelcolor::{Rgb565, Rgb888};
use rc_codec::nan::as_nan;
use rc_codec::ops::{
    BoxLayout, CanvasLayout, ClickModifier, ColumnLayout, ContainerEnd, DrawRect, FloatWords,
    HeightModifier, HostNamedAction, LayoutContent, PaddingModifier, PaintData, RootLayout,
    ScrollModifier, TextData, TouchExpression, WidthModifier,
};
use rc_codec::{Header, Op, UntaggedHeader};
use rc_device::MonoFonts;
use rc_player::{NextFrame, Time, TouchPhase};
use terrazzo_wall_client::{Config, Identity, Method, Saver, Step};
use terrazzo_wall_panel::{PanelFonts, Prepared, WallPanel};

const SIZE: Size = Size::new(400, 400);
/// In the free part of [`controls`].
const FREE: (f32, f32) = (200.0, 320.0);

/// A document from the top down, 100 dp each: a button of 100 by 60 at (30, 20), a slider, a
/// scroller, and nothing.
fn controls() -> Vec<u8> {
    let mut document = Vec::new();
    let header = UntaggedHeader {
        major: 1,
        minor: 1,
        patch: 0,
        width: 400,
        height: 400,
        capabilities: 0,
    };
    Header::Untagged(header).encode(&mut document).unwrap();
    let mut id = 0;
    let mut add = |op: Op<'_>| op.encode(&mut document).unwrap();
    let mut next = || {
        id -= 1;
        id
    };
    let (exact, fill) = (0, 1);
    let sized = |add: &mut dyn FnMut(Op<'_>), width: Option<f32>, height: f32| {
        add(Op::WidthModifier(WidthModifier {
            kind: if width.is_some() { exact } else { fill },
            value: width.unwrap_or(1.0),
        }));
        add(Op::HeightModifier(HeightModifier {
            kind: exact,
            value: height,
        }));
    };
    let frame = |component_id| {
        Op::BoxLayout(BoxLayout {
            component_id,
            animation_id: -1,
            horizontal_positioning: 1,
            vertical_positioning: 4,
        })
    };
    let content = |component_id| Op::LayoutContent(LayoutContent { component_id });
    let end = || Op::ContainerEnd(ContainerEnd {});
    let paint = |argb: u32| {
        let words = [[0, 0, 0, 4], argb.to_be_bytes()].concat();
        move |add: &mut dyn FnMut(Op<'_>)| {
            add(Op::PaintData(PaintData { words: &words }));
        }
    };
    let rect = |left, top, right, bottom| {
        Op::DrawRect(DrawRect {
            left,
            top,
            right,
            bottom,
        })
    };

    add(Op::TextData(TextData {
        id: 90,
        text: b"ha",
    }));
    add(Op::TextData(TextData {
        id: 91,
        text: b"{}",
    }));
    add(Op::RootLayout(RootLayout {
        component_id: next(),
    }));
    add(Op::ColumnLayout(ColumnLayout {
        component_id: next(),
        animation_id: -1,
        horizontal_positioning: 1,
        vertical_positioning: 4,
        spaced_by: 0.0,
    }));
    sized(&mut add, None, 400.0);
    add(content(next()));

    add(frame(next()));
    sized(&mut add, None, 100.0);
    add(Op::PaddingModifier(PaddingModifier {
        left: 30.0,
        top: 20.0,
        right: 0.0,
        bottom: 0.0,
    }));
    add(content(next()));
    add(frame(next()));
    add(Op::ClickModifier(ClickModifier {}));
    add(Op::HostNamedAction(HostNamedAction {
        text_id: 90,
        value_type: 2,
        value_id: 91,
    }));
    add(end());
    sized(&mut add, Some(100.0), 60.0);
    add(content(next()));
    add(end());
    add(end());
    add(end());
    add(end());

    // 50 dp wide, and as much more as a finger drags it.
    add(Op::CanvasLayout(CanvasLayout {
        component_id: next(),
        animation_id: -1,
    }));
    sized(&mut add, None, 100.0);
    add(content(next()));
    let finger_x = as_nan(13).to_be_bytes();
    add(Op::TouchExpression(TouchExpression {
        id: 100,
        value: 50.0,
        min: 0.0,
        max: 400.0,
        velocity_id: 0.0,
        touch_effects: 0,
        exp_len_high: 0,
        exp: FloatWords::from_bytes(&finger_x).unwrap(),
        stop_mode: 0,
        stops: FloatWords::EMPTY,
        easing: FloatWords::EMPTY,
    }));
    paint(0xFFFF_0000)(&mut add);
    add(rect(0.0, 0.0, as_nan(100), 100.0));
    add(end());
    add(end());

    // The top of what scrolls is green, and what comes after it blue.
    add(frame(next()));
    sized(&mut add, None, 100.0);
    add(Op::ScrollModifier(ScrollModifier {
        direction: 0,
        position: 0.0,
        max: 0.0,
        notch_max: 0.0,
    }));
    add(end());
    add(content(next()));
    add(Op::CanvasLayout(CanvasLayout {
        component_id: next(),
        animation_id: -1,
    }));
    sized(&mut add, None, 300.0);
    add(content(next()));
    paint(0xFF00_FF00)(&mut add);
    add(rect(0.0, 0.0, 400.0, 100.0));
    paint(0xFF00_00FF)(&mut add);
    add(rect(0.0, 100.0, 400.0, 300.0));
    add(end());
    add(end());
    add(end());
    add(end());

    add(end());
    add(end());
    add(end());
    document
}

/// A panel of so many screens, all [`controls`], with the first of them drawn.
fn started(screens: usize) -> (WallPanel<Rgb565>, Screen) {
    let document = controls();
    let mut panel = panel(SIZE, &vec![(&document[..], "{}"); screens]);
    assert_eq!(panel.status(), "");
    let mut screen = Screen::new(400, 400);
    draw(&mut panel, &mut screen, 0);
    (panel, screen)
}

/// The same after a restart, before Home Assistant answers.
fn restarted(screens: usize) -> (WallPanel<Rgb565>, Screen) {
    let (before, _) = started(screens);
    let mut saver = Saver::new("home");
    assert!(saver.next(before.client(), 0).is_none());
    let save = saver.next(before.client(), 60_000).unwrap();
    let mut panel = WallPanel::new(common::config(SIZE));
    let (text, designs) = (save.text.as_bytes(), save.designs.unwrap());
    assert!(panel.restore(&mut Saver::new("home"), text, &designs));
    let mut screen = Screen::new(400, 400);
    draw(&mut panel, &mut screen, 0);
    (panel, screen)
}

fn color(rgb: u32) -> Rgb565 {
    let [_, r, g, b] = rgb.to_be_bytes();
    Rgb888::new(r, g, b).into()
}

fn at(screen: &Screen, x: u32, y: u32) -> Rgb565 {
    screen.pixels[(y * screen.size.width + x) as usize]
}

/// Whether the bar is there: its last row, which has nothing else in it.
fn has_bar(screen: &Screen) -> bool {
    let (width, y) = (screen.size.width, screen.size.height - 1);
    (0..width).all(|x| at(screen, x, y) == color(0x20_2020))
}

fn swipe(panel: &mut WallPanel<Rgb565>, from: (f32, f32), to: (f32, f32)) {
    touch(panel, TouchPhase::Down, from.0, from.1);
    touch(panel, TouchPhase::Drag, to.0, to.1);
    touch(panel, TouchPhase::Up, to.0, to.1);
}

#[test]
fn a_tap_on_nothing_shows_it() {
    let (mut panel, mut screen) = started(2);
    assert!(!has_bar(&screen));
    tap(&mut panel, FREE.0, FREE.1);
    assert!(draw(&mut panel, &mut screen, 1000).is_drawn);
    assert!(has_bar(&screen));
    assert!(!panel.is_waiting());
}

#[test]
fn a_tap_on_a_card_without_an_action_shows_it() {
    let card = (&design("heading")[..], &values("heading")[..]);
    let mut panel = panel(Size::new(400, 56), &[card]);
    let mut screen = Screen::new(400, 56);
    draw(&mut panel, &mut screen, 0);
    tap(&mut panel, 200.0, 28.0);
    draw(&mut panel, &mut screen, 1000);
    assert!(has_bar(&screen));
}

#[test]
fn a_tap_with_no_design_shows_it() {
    let mut panel = panel(SIZE, &[(&[1, 2, 3], "{}")]);
    let mut screen = Screen::new(400, 400);
    draw(&mut panel, &mut screen, 0);
    tap(&mut panel, 200.0, 100.0);
    draw(&mut panel, &mut screen, 1000);
    assert!(has_bar(&screen));
}

#[test]
fn a_tap_that_is_answered_does_not_show_it() {
    let (mut panel, mut screen) = started(1);
    tap(&mut panel, 80.0, 50.0);
    assert!(posted(&mut panel).0.contains("/actions/"));
    draw(&mut panel, &mut screen, 1000);
    assert!(!has_bar(&screen));
}

#[test]
fn a_tap_on_a_slider_does_not_show_it() {
    let (mut panel, mut screen) = started(1);
    tap(&mut panel, 300.0, 150.0);
    draw(&mut panel, &mut screen, 1000);
    assert!(!has_bar(&screen));
}

/// The player is the measure for what takes a tap: one either does something or shows the overlay.
#[test]
fn every_tap_on_a_fixture_does_one_or_the_other() {
    for (name, width, height) in FIXTURES {
        let card = (&design(name)[..], &values(name)[..]);
        let (mut answered, mut shown) = (0, 0);
        for x in (5..width).step_by(width as usize / 5) {
            for y in (5..height).step_by((height as usize / 5).max(11)) {
                let mut panel = panel(Size::new(width, height), &[card]);
                let mut screen = Screen::new(width, height);
                draw(&mut panel, &mut screen, 0);
                tap(&mut panel, x as f32, y as f32);
                draw(&mut panel, &mut screen, 1000);
                let (is_answered, is_shown) = (panel.is_waiting(), has_bar(&screen));
                assert!(is_answered != is_shown, "{name} at {x}, {y}: {is_shown}");
                answered += usize::from(is_answered);
                shown += usize::from(is_shown);
            }
        }
        println!("{name}: {answered} answered, {shown} not");
    }
}

#[test]
fn a_hold_does_not_show_it() {
    let (mut panel, mut screen) = started(1);
    touch(&mut panel, TouchPhase::Down, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 1000);
    draw(&mut panel, &mut screen, 1500);
    assert!(posted(&mut panel).0.contains("/details/"));
    touch(&mut panel, TouchPhase::Up, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 2000);
    assert!(!has_bar(&screen));
}

#[test]
fn a_drag_does_not_show_it() {
    let (mut panel, mut screen) = started(1);
    swipe(&mut panel, FREE, (FREE.0, FREE.1 - 40.0));
    // There and back again.
    touch(&mut panel, TouchPhase::Down, FREE.0, FREE.1);
    touch(&mut panel, TouchPhase::Drag, FREE.0 + 30.0, FREE.1);
    touch(&mut panel, TouchPhase::Up, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 1000);
    assert!(!has_bar(&screen));
}

#[test]
fn a_swipe_does_not_show_it() {
    let (mut panel, mut screen) = started(2);
    swipe(&mut panel, FREE, (FREE.0 - 100.0, FREE.1));
    draw(&mut panel, &mut screen, 1000);
    assert_eq!(panel.client().screen(), Some("s1"));
    assert!(!has_bar(&screen));
}

#[test]
fn a_touch_that_is_cancelled_does_not_show_it() {
    let (mut panel, mut screen) = started(1);
    touch(&mut panel, TouchPhase::Down, FREE.0, FREE.1);
    touch(&mut panel, TouchPhase::Cancel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 1000);
    assert!(!has_bar(&screen));
}

#[test]
fn it_goes_after_five_seconds_and_leaves_the_frame_as_it_was() {
    let (mut panel, mut screen) = started(2);
    let clean = screen.pixels.clone();
    tap(&mut panel, FREE.0, FREE.1);
    let frame = draw(&mut panel, &mut screen, 1000);
    assert_eq!(
        frame.next,
        NextFrame::In(5000),
        "nobody else would come round"
    );
    draw(&mut panel, &mut screen, 5900);
    assert!(has_bar(&screen));
    assert!(draw(&mut panel, &mut screen, 6000).is_drawn);
    assert!(screen.pixels == clean);
}

#[test]
fn a_tap_on_nothing_hides_it() {
    let (mut panel, mut screen) = started(2);
    let clean = screen.pixels.clone();
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 1000);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 2000);
    assert!(screen.pixels == clean);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 3000);
    assert!(has_bar(&screen), "and the one after shows it again");
}

#[test]
fn a_tap_on_a_card_hides_it_and_still_runs_its_action() {
    let (mut panel, mut screen) = started(2);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 1000);
    tap(&mut panel, 80.0, 50.0);
    assert!(posted(&mut panel).0.contains("/actions/"));
    draw(&mut panel, &mut screen, 2000);
    assert!(!has_bar(&screen));
}

#[test]
fn a_swipe_hides_it_and_still_turns_the_page() {
    let (mut panel, mut screen) = started(2);
    // From the bar too, beside its buttons.
    for (from, name) in [(FREE.1, "s1"), (390.0, "s0")] {
        tap(&mut panel, FREE.0, FREE.1);
        draw(&mut panel, &mut screen, 1000);
        assert!(has_bar(&screen));
        swipe(&mut panel, (130.0, from), (30.0, from));
        assert_eq!(panel.client().screen(), Some(name));
        draw(&mut panel, &mut screen, 2000);
        assert!(!has_bar(&screen));
    }
}

#[test]
fn the_bar_covers_what_is_under_it() {
    let card = (&design("tile")[..], &values("tile")[..]);
    // The tile fills the screen, but for no tap to be left to show the bar with.
    let document = controls();
    let mut panel = panel(SIZE, &[(&document, "{}"), card]);
    let mut screen = Screen::new(400, 400);
    draw(&mut panel, &mut screen, 0);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 1000);
    tap(&mut panel, 372.0, 380.0);
    assert_eq!(panel.client().screen(), Some("s1"));
    draw(&mut panel, &mut screen, 2000);
    assert!(has_bar(&screen));
    // With nowhere else to go, the title is no button.
    tap(&mut panel, DASHBOARDS.0, DASHBOARDS.1);
    listed(&mut panel, r#"{"url_path": "d", "title": "D"}"#);
    tap(&mut panel, 28.0, 376.0);
    draw(&mut panel, &mut screen, 2500);
    assert!(has_bar(&screen));
    // On it: it hides the bar, and doesn't reach the tile.
    tap(&mut panel, 100.0, 380.0);
    assert!(!panel.is_waiting());
    draw(&mut panel, &mut screen, 3000);
    assert!(!has_bar(&screen));
}

#[test]
fn its_buttons_turn_the_page_and_it_stays_for_five_seconds_more() {
    let (mut panel, mut screen) = started(3);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 1000);
    for (x, name, ms) in [
        (372.0, "s1", 5000),
        (372.0, "s2", 9000),
        (316.0, "s1", 13_000),
    ] {
        let before = screen.pixels.clone();
        tap(&mut panel, x, 376.0);
        assert_eq!(panel.client().screen(), Some(name));
        draw(&mut panel, &mut screen, ms);
        assert!(has_bar(&screen), "{name}");
        assert!(screen.pixels != before, "it says where that is");
    }
    draw(&mut panel, &mut screen, 17_900);
    assert!(has_bar(&screen));
    draw(&mut panel, &mut screen, 18_000);
    assert!(!has_bar(&screen));
}

#[test]
fn a_finger_that_leaves_a_button_does_not_press_it() {
    let (mut panel, mut screen) = started(2);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 1000);
    swipe(&mut panel, (372.0, 376.0), (372.0, 200.0));
    assert_eq!(panel.client().screen(), Some("s0"));
}

#[test]
fn without_another_screen_it_has_no_arrows_and_its_buttons_do_nothing() {
    let middle = (400 - 48) / 2;
    let is_marked = |screen: &Screen, x| at(screen, x, middle + 27) == color(0x20_2020);
    let (mut panel, mut screen) = started(1);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 1000);
    assert!(!is_marked(&screen, 1) && !is_marked(&screen, 398));
    tap(&mut panel, 372.0, 376.0);
    assert_eq!(panel.client().screen(), Some("s0"));
    draw(&mut panel, &mut screen, 2000);
    assert!(!has_bar(&screen), "a tap on nothing");

    let (mut panel, mut screen) = started(2);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 1000);
    assert!(is_marked(&screen, 1) && is_marked(&screen, 398));
}

/// Taps the button, which leads to the other dashboard, and has its one screen drawn.
fn led_away() -> (WallPanel<Rgb565>, Screen) {
    let (mut panel, mut screen) = started(1);
    tap(&mut panel, 80.0, 50.0);
    let path = answer(
        &mut panel,
        200,
        br#"{"action": {"kind": "Navigate", "path": "/d2"}}"#,
    );
    assert!(path.contains("/actions/"));
    answer(
        &mut panel,
        200,
        br#"{"etag": "x", "views": [{"title": "Hall"}]}"#,
    );
    let first = r#"{"cursor": "9", "etag": "x", "screens": ["only"], "cards": {
        "only": {"design": "d9", "rc": "/rc/9"}}}"#;
    answer(&mut panel, 200, first.as_bytes());
    answer(&mut panel, 200, &controls());
    assert_eq!(panel.client().place().0, "d2");
    draw(&mut panel, &mut screen, 1000);
    (panel, screen)
}

#[test]
fn it_has_a_way_back_where_there_is_one() {
    let (mut panel, mut screen) = led_away();
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 2000);
    assert!(has_bar(&screen));
    // The arrow at the left, as the swipe from there goes back too.
    assert_eq!(at(&screen, 1, 176 + 27), color(0x20_2020));
    tap(&mut panel, 28.0, 376.0);
    assert_eq!(panel.client().place().0, "d");
}

/// The back button and the one with the title leave no room for which screen this is.
#[test]
fn a_title_with_little_room_comes_first() {
    let (mut panel, mut screen) = started(1);
    tap(&mut panel, 80.0, 50.0);
    let to = br#"{"action": {"kind": "Navigate", "path": "/d2"}}"#;
    answer(&mut panel, 200, to);
    let views = br#"{"etag": "e", "views": [{"title": "Hall"}]}"#;
    answer(&mut panel, 200, views);
    answer_lower(&mut panel, "two");
    draw(&mut panel, &mut screen, 1000);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 2000);
    let has_text =
        |from, to| (from..to).any(|x| (366..384).any(|y| at(&screen, x, y) == color(0xE6_E6E6)));
    assert!(has_text(90, 100), "Hall");
    assert!(!has_text(132, 144), "1 of 2");
}

#[test]
fn another_dashboard_hides_it() {
    let (mut panel, mut screen) = started(1);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 1000);
    assert!(panel.switch_dashboard("d2"));
    answer(&mut panel, 200, br#"{"etag": "x", "views": [{}]}"#);
    let first = r#"{"cursor": "9", "etag": "x", "screens": ["only"], "cards": {
        "only": {"design": "d9", "rc": "/rc/9"}}}"#;
    answer(&mut panel, 200, first.as_bytes());
    answer(&mut panel, 200, &controls());
    draw(&mut panel, &mut screen, 2000);
    assert!(!has_bar(&screen));
}

#[test]
fn a_new_design_hides_it() {
    let (mut panel, mut screen) = started(1);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 1000);
    answer(
        &mut panel,
        200,
        br#"{"cursor": "2", "etag": "e", "cards": {"s0": {"design": "new", "rc": "/rc/n"}}}"#,
    );
    answer(&mut panel, 200, &design("tile"));
    draw(&mut panel, &mut screen, 2000);
    assert!(!has_bar(&screen));
}

#[test]
fn it_outlines_what_can_be_tapped() {
    let outline = color(0x03_A9F4);
    let (mut panel, mut screen) = started(1);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 1000);
    let outlined: Vec<_> = (0..350)
        .flat_map(|y| (0..400).map(move |x| (x, y)))
        .filter(|&(x, y)| at(&screen, x, y) == outline)
        .collect();
    // The button, inside the padding around it, and the slider. The scroller takes no tap.
    let is_edge = |x: u32, y: u32, [left, top, right, bottom]: [u32; 4]| {
        let is_in = (left..right).contains(&x) && (top..bottom).contains(&y);
        is_in && (x < left + 2 || x >= right - 2 || y < top + 2 || y >= bottom - 2)
    };
    let expected: Vec<_> = (0..350)
        .flat_map(|y| (0..400).map(move |x| (x, y)))
        .filter(|&(x, y)| is_edge(x, y, [30, 20, 130, 80]) || is_edge(x, y, [0, 100, 400, 200]))
        .collect();
    assert!(
        outlined == expected,
        "{} not {}",
        outlined.len(),
        expected.len()
    );
}

#[test]
fn it_is_as_large_in_dp_at_any_scale() {
    let document = controls();
    let mut panel = scaled(1.5, Size::new(600, 600), &[(&document, "{}")]);
    let mut screen = Screen::new(600, 600);
    draw(&mut panel, &mut screen, 0);
    tap(&mut panel, 1.5 * FREE.0, 1.5 * FREE.1);
    draw(&mut panel, &mut screen, 1000);
    assert!(has_bar(&screen));
    let ground = color(0x20_2020);
    assert_eq!(at(&screen, 300, 600 - 72), ground);
    assert_ne!(at(&screen, 300, 600 - 73), ground);
    assert_eq!(at(&screen, 45, 30), color(0x03_A9F4));
}

/// Shows it, changes what is under it, and lets it go, on one buffer and on two.
#[test]
fn two_buffers_that_swap_show_the_same_as_one() {
    let card = (&design("entities")[..], &values("entities")[..]);
    let new = || panel(Size::new(400, 300), &[card, card]);
    let (mut one, mut panel) = (new(), new());
    let mut screen = Screen::new(400, 300);
    let mut buffers = [screen.clone(), screen.clone()];
    type Step = fn(&mut WallPanel<Rgb565>);
    let steps: [(u64, Step); 9] = [
        (0, |_| {}),
        (500, |panel| tap(panel, 200.0, 5.0)),
        (1000, |panel| change(panel, r#"{"light.s0.name": "Hall"}"#)),
        (1500, |panel| change(panel, r#"{"light.s0.name": "Den"}"#)),
        // It goes.
        (6000, |_| {}),
        (6500, |panel| change(panel, r#"{"light.s0.name": "Attic"}"#)),
        (7000, |panel| tap(panel, 200.0, 5.0)),
        // Next.
        (7500, |panel| tap(panel, 372.0, 280.0)),
        (13_000, |_| {}),
    ];
    for (ms, step) in steps {
        step(&mut one);
        step(&mut panel);
        // More than once, so that each buffer has been the older one.
        for ms in ms..ms + 3 {
            draw(&mut one, &mut screen, ms);
            let fonts = PanelFonts::new(MonoFonts);
            let Ok(_) = panel.mark(Time::at(ms), &mut buffers[0], &fonts);
            let Ok(frame) = panel.draw(Time::at(ms), &mut buffers[1], &fonts, 2);
            if frame.is_drawn {
                buffers.swap(0, 1);
                let Ok(()) = panel.swapped(&mut buffers[1]);
            }
            assert!(buffers[0].pixels == screen.pixels, "at {ms} ms");
        }
    }
}

#[test]
fn a_status_goes_above_the_bar() {
    let (mut panel, mut screen) = started(1);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 1000);
    let without = screen.pixels.clone();
    panel.say("no Wi-Fi");
    draw(&mut panel, &mut screen, 2000);
    assert!(has_bar(&screen));
    let bar = 400 * (400 - 48);
    assert!(screen.pixels[bar..] == without[bar..]);
    assert!(screen.pixels[..bar] != without[..bar]);
}

#[test]
fn a_swipe_can_start_anywhere() {
    let (mut panel, _) = started(2);
    swipe(&mut panel, FREE, (FREE.0 - 61.0, FREE.1 + 10.0));
    assert_eq!(panel.client().screen(), Some("s1"));
    // On a button too, which it doesn't press.
    swipe(&mut panel, (80.0, 50.0), (150.0, 50.0));
    assert_eq!(panel.client().screen(), Some("s0"));
    assert!(!panel.is_waiting());
}

#[test]
fn a_drag_on_a_slider_reaches_it() {
    let (mut panel, mut screen) = started(2);
    let red = color(0xFF_0000);
    assert!(at(&screen, 40, 150) == red && at(&screen, 240, 150) != red);
    swipe(&mut panel, (100.0, 150.0), (300.0, 150.0));
    assert_eq!(panel.client().screen(), Some("s0"));
    draw(&mut panel, &mut screen, 1000);
    assert_eq!(at(&screen, 240, 150), red);
    assert!(!has_bar(&screen));
}

#[test]
fn a_drag_on_a_scroller_reaches_it() {
    let (mut panel, mut screen) = started(2);
    assert_eq!(at(&screen, 200, 250), color(0x00_FF00));
    swipe(&mut panel, (200.0, 290.0), (200.0, 210.0));
    assert_eq!(panel.client().screen(), Some("s0"));
    draw(&mut panel, &mut screen, 1000);
    assert_eq!(at(&screen, 200, 250), color(0x00_00FF));
    assert!(!has_bar(&screen));
}

#[test]
fn a_swipe_over_a_slider_starts_at_the_edge() {
    let (mut panel, mut screen) = started(2);
    swipe(&mut panel, (390.0, 150.0), (300.0, 150.0));
    assert_eq!(panel.client().screen(), Some("s1"));
    draw(&mut panel, &mut screen, 1000);
    // The next screen's is as wide as ever.
    let red = color(0xFF_0000);
    assert!(at(&screen, 40, 150) == red && at(&screen, 60, 150) != red);
}

#[test]
fn on_a_saved_screen_a_tap_on_a_button_shows_it_and_posts_nothing() {
    let (mut panel, mut screen) = restarted(2);
    // The line that says so is at the bottom, and is not as high as the bar.
    let is_high = |screen: &Screen| at(screen, 0, 360) == color(0x20_2020);
    assert!(!is_high(&screen));
    tap(&mut panel, 80.0, 50.0);
    assert!(draw(&mut panel, &mut screen, 1000).is_drawn);
    assert!(is_high(&screen) && has_bar(&screen));
    // The button and the slider take no tap now.
    let outline = color(0x03_A9F4);
    assert!(!screen.pixels[..400 * 300].contains(&outline));
    assert!(!panel.is_waiting());
    match panel.step() {
        Step::Request(request) => assert_eq!(request.method, Method::Get),
        Step::WaitMs(ms) => panic!("waits {ms} ms"),
    }
}

#[test]
fn on_a_saved_screen_a_swipe_can_start_on_a_slider() {
    let (mut panel, _) = restarted(2);
    swipe(&mut panel, (200.0, 150.0), (120.0, 150.0));
    assert_eq!(panel.client().screen(), Some("s1"));
}

/// The bar's button with the title on it, and the first and the second of the list's tiles, in the
/// pixels of [`started`]'s screen.
const DASHBOARDS: (f32, f32) = (100.0, 376.0);
const D: (f32, f32) = (100.0, 24.0);
const D2: (f32, f32) = (300.0, 24.0);

/// Answers the panel's asking for the dashboards there are now.
#[track_caller]
fn listed(panel: &mut WallPanel<Rgb565>, dashboards: &str) {
    let body = format!(r#"{{"dashboards": [{dashboards}]}}"#);
    let path = answer(panel, 200, body.as_bytes());
    assert!(path.ends_with("/dashboards"), "{path}");
}

/// [`started`] with the list of dashboards open.
fn choosing() -> (WallPanel<Rgb565>, Screen) {
    let (mut panel, mut screen) = started(2);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 100);
    // The host holds a poll, which has to give way for the list.
    assert!(matches!(panel.step(), Step::Request(request) if request.is_poll()));
    assert!(!panel.is_waiting());
    tap(&mut panel, DASHBOARDS.0, DASHBOARDS.1);
    assert!(panel.is_waiting());
    draw(&mut panel, &mut screen, 200);
    (panel, screen)
}

#[test]
fn a_dashboard_is_picked_from_the_list() {
    let (mut panel, mut screen) = choosing();
    // The one in use is outlined.
    assert_eq!(at(&screen, 4, 24), color(0x03_A9F4));
    assert_eq!(at(&screen, 202, 24), color(0x20_2020));
    tap(&mut panel, D2.0, D2.1);
    assert_eq!(panel.client().place().0, "d2");
    draw(&mut panel, &mut screen, 300);
    assert!(has_bar(&screen), "it says where the panel goes");
    let path = answer(&mut panel, 200, br#"{"etag": "x", "views": [{}]}"#);
    assert!(path.ends_with("/dashboards/d2"), "{path}");
    let first = r#"{"cursor": "9", "etag": "x", "screens": ["only"], "cards": {
        "only": {"design": "d9", "rc": "/rc/9"}}}"#;
    answer(&mut panel, 200, first.as_bytes());
    answer(&mut panel, 200, &controls());
    draw(&mut panel, &mut screen, 400);
    assert!(!has_bar(&screen));
    assert!(!panel.client().can_go_back());
}

#[test]
fn the_dashboard_in_use_starts_over() {
    let (mut panel, _) = choosing();
    panel.page(true);
    assert_eq!(panel.client().screen(), Some("s1"));
    tap(&mut panel, D.0, D.1);
    let path = answer(&mut panel, 200, br#"{"etag": "e", "views": [{}]}"#);
    assert!(path.ends_with("/dashboards/d"), "{path}");
    answer_lower(&mut panel, "again");
    assert_eq!(panel.client().screen(), Some("s0"));
}

#[test]
fn the_list_has_the_dashboards_there_are_now() {
    let (mut panel, mut screen) = choosing();
    let before = screen.pixels.clone();
    listed(
        &mut panel,
        r#"{"url_path": "d", "title": "D"}, {"url_path": "new", "title": "New"},
           {"url_path": "d2", "title": "D2"}"#,
    );
    draw(&mut panel, &mut screen, 300);
    assert!(screen.pixels != before);
    assert!(panel.step() != Step::WaitMs(0) && !panel.is_waiting());
    tap(&mut panel, D2.0, D2.1);
    assert_eq!(panel.client().place().0, "new");
}

#[test]
fn a_dashboard_is_picked_only_from_the_list_that_is_on_the_glass() {
    let (mut panel, mut screen) = choosing();
    panel.shown(200);
    listed(
        &mut panel,
        r#"{"url_path": "d", "title": "D"}, {"url_path": "new", "title": "New"},
           {"url_path": "d2", "title": "D2"}"#,
    );
    tap_at(&mut panel, D2, 210);
    assert_eq!(panel.client().place().0, "d");
    draw(&mut panel, &mut screen, 300);
    panel.shown(400);
    tap_at(&mut panel, D2, 390);
    assert_eq!(panel.client().place().0, "d");
    tap_at(&mut panel, D2, 410);
    assert_eq!(panel.client().place().0, "new");
}

#[test]
fn a_list_that_cannot_be_fetched_stays_as_it_was() {
    let (mut panel, mut screen) = choosing();
    assert!(answer(&mut panel, 502, b"").ends_with("/dashboards"));
    assert_eq!(panel.status(), "");
    assert!(answer(&mut panel, 200, br#"{"cursor": "2", "etag": "e"}"#).contains("/values/"));
    draw(&mut panel, &mut screen, 300);
    tap(&mut panel, D2.0, D2.1);
    assert_eq!(panel.client().place().0, "d2");
}

#[test]
fn a_swipe_can_start_on_the_button_with_the_title() {
    let (mut panel, mut screen) = started(2);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 100);
    swipe(&mut panel, DASHBOARDS, (DASHBOARDS.0 - 70.0, DASHBOARDS.1));
    assert_eq!(panel.client().screen(), Some("s1"));
    draw(&mut panel, &mut screen, 200);
    assert!(!has_bar(&screen));
    // A finger that strays without going far does nothing.
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 300);
    swipe(&mut panel, DASHBOARDS, (DASHBOARDS.0 - 20.0, DASHBOARDS.1));
    draw(&mut panel, &mut screen, 400);
    assert!(has_bar(&screen));
    assert_eq!(panel.client().screen(), Some("s1"));
}

/// The board's screen in its larger size, with the list of styles open.
fn picking() -> (WallPanel<Rgb565>, Screen, PanelFonts<MonoFonts>) {
    let config = Config {
        scale: 1.5,
        font_scale: 1.333_33,
        ..common::config(Size::new(800, 480))
    };
    let card = (&design("heading")[..], &values("heading")[..]);
    let panel = scaled_by(config, &[card, card]);
    let fonts = PanelFonts::for_scale(MonoFonts, 1.5, 1.333_33);
    let mut on = (panel, Screen::new(800, 480), fonts);
    show_at(&mut on, 0);
    tap(&mut on.0, 400.0, 300.0);
    show_at(&mut on, 100);
    assert!(has_bar(&on.1));
    tap(&mut on.0, STYLE.0, STYLE.1);
    show_at(&mut on, 200);
    on
}

/// The overlay's button, the list's arrow back, and the first and the third of its tiles, in pixels.
const STYLE: (f32, f32) = (566.0, 444.0);
const CLOSE: (f32, f32) = (40.0, 444.0);
const NEXT: (f32, f32) = (760.0, 444.0);
const HOME_ASSISTANT: (f32, f32) = (200.0, 40.0);
const CLASSIC: (f32, f32) = (200.0, 105.0);

/// The bar has the status line's colour, so where both can be, its button tells them apart.
fn has_button(screen: &Screen) -> bool {
    at(screen, 510, 422) == color(0x60_6060)
}

fn show_at(
    (panel, screen, fonts): &mut (WallPanel<Rgb565>, Screen, PanelFonts<MonoFonts>),
    ms: u64,
) {
    let Ok(_) = panel.draw(Time::at(ms), screen, fonts, 1);
}

#[test]
fn a_style_is_picked_from_the_list() {
    let mut on = picking();
    // The one in use is outlined.
    assert_eq!(at(&on.1, 8, 30), color(0x03_A9F4));
    assert_eq!(at(&on.1, 8, 100), color(0x20_2020));
    // The host is holding a poll, which has to give way.
    assert!(matches!(on.0.step(), Step::Request(request) if request.is_poll()));
    assert!(!on.0.is_waiting());
    tap(&mut on.0, CLASSIC.0, CLASSIC.1);
    assert!(on.0.is_waiting());
    assert_eq!(on.0.picked_style(), Some("classic"));
    assert_eq!(on.0.picked_style(), None, "it is told once");
    let Step::Request(request) = on.0.step() else {
        panic!("waits")
    };
    assert!(request.path.contains("/values/") && !request.path.contains("style="));
    show_at(&mut on, 300);
    assert!(has_bar(&on.1), "the overlay is there for another try");
}

#[test]
fn a_style_that_cannot_be_fetched_leaves_the_way_to_another() {
    let mut on = picking();
    tap(&mut on.0, CLASSIC.0, CLASSIC.1);
    answer(&mut on.0, 502, b"");
    assert!(on.0.status().contains("502"), "{}", on.0.status());
    // Long after the bar has gone.
    show_at(&mut on, 1000);
    show_at(&mut on, 9000);
    assert!(!has_button(&on.1));
    tap(&mut on.0, 400.0, 300.0);
    show_at(&mut on, 9100);
    assert!(has_button(&on.1));
    tap(&mut on.0, STYLE.0, STYLE.1);
    tap(&mut on.0, HOME_ASSISTANT.0, HOME_ASSISTANT.1);
    assert_eq!(on.0.picked_style(), Some("home-assistant"));
}

#[test]
fn the_style_in_use_is_kept_too_and_fetches_nothing() {
    let mut on = picking();
    tap(&mut on.0, HOME_ASSISTANT.0, HOME_ASSISTANT.1);
    // After crashes the panel starts in the build's style, with another one in flash.
    assert_eq!(on.0.picked_style(), Some("home-assistant"));
    assert!(!on.0.is_waiting());
}

/// The page can be turned over the network while someone looks at the list.
#[test]
fn a_turn_to_a_screen_drawn_ahead_leaves_the_list_open() {
    let mut on = picking();
    let list = on.1.pixels.clone();
    let mut spare = Screen::new(800, 480);
    while on.0.prepare(true, Time::at(210), &mut spare, &on.2) == Ok(Prepared::Some) {}
    on.0.page(true);
    assert_eq!(on.0.take_turned(), Some(true));
    std::mem::swap(&mut on.1, &mut spare);
    show_at(&mut on, 300);
    assert!(on.1.pixels == list);
}

#[test]
fn the_list_turns_its_pages_and_closes() {
    let mut on = picking();
    let first = on.1.pixels.clone();
    tap(&mut on.0, NEXT.0, NEXT.1);
    show_at(&mut on, 300);
    let second = on.1.pixels.clone();
    assert!(second != first);
    swipe(&mut on.0, (200.0, 200.0), (400.0, 210.0));
    show_at(&mut on, 400);
    assert!(on.1.pixels == first);
    swipe(&mut on.0, (400.0, 200.0), (200.0, 210.0));
    show_at(&mut on, 500);
    assert!(on.1.pixels == second);
    // A finger that slides off a name picks nothing, and nothing goes to the cards behind.
    swipe(&mut on.0, CLASSIC, (CLASSIC.0, CLASSIC.1 + 60.0));
    tap(&mut on.0, CLOSE.0, CLOSE.1);
    show_at(&mut on, 600);
    assert!(has_bar(&on.1) && on.1.pixels != second);
    assert_eq!(on.0.picked_style(), None);
    assert!(!on.0.is_waiting());
}

#[test]
fn the_list_goes_when_nobody_touches_it() {
    let mut on = picking();
    let list = on.1.pixels.clone();
    show_at(&mut on, 29_000);
    assert!(on.1.pixels == list);
    show_at(&mut on, 30_300);
    assert!(on.1.pixels != list && !has_bar(&on.1));
}

/// The bar's pin, in the pixels of [`picking`]'s screen and of [`started`]'s.
const PIN: (f32, f32) = (458.0, 444.0);
const PIN_AT_1: (f32, f32) = (172.0, 376.0);
/// A row of the bar, and where its pin is blue when it stays.
const PIN_HEAD: (u32, u32) = (172, 368);

fn is_kept(screen: &Screen) -> bool {
    has_bar(screen) && at(screen, PIN_HEAD.0, PIN_HEAD.1) == color(0x03_A9F4)
}

/// Answers all it asks for, with two screens of [`controls`] under other names.
fn answer_lower(panel: &mut WallPanel<Rgb565>, name: &str) -> String {
    let body = format!(
        r#"{{"cursor": "1", "etag": "e", "screens": ["s0", "s1"], "cards": {{
            "s0": {{"design": "{name}-0", "rc": "/rc/0", "values": {{}}}},
            "s1": {{"design": "{name}-1", "rc": "/rc/1", "values": {{}}}}}}}}"#
    );
    let path = answer(panel, 200, body.as_bytes());
    for _ in 0..2 {
        answer(panel, 200, &controls());
    }
    path
}

/// A panel of two screens whose bar stays, with its designs made for that.
fn kept() -> (WallPanel<Rgb565>, Screen) {
    let (mut panel, mut screen) = started(2);
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 100);
    tap(&mut panel, PIN_AT_1.0, PIN_AT_1.1);
    assert!(panel.is_waiting());
    assert_eq!(panel.picked_bar(), Some(true));
    assert_eq!(panel.picked_bar(), None, "it is told once");
    draw(&mut panel, &mut screen, 200);
    assert!(is_kept(&screen), "at once, over the cards there are");
    assert!(answer_lower(&mut panel, "low").contains("&height=352&"));
    draw(&mut panel, &mut screen, 300);
    (panel, screen)
}

#[test]
fn a_bar_whose_pin_is_tapped_stays() {
    let (mut panel, mut screen) = kept();
    for ms in [10_000, 100_000] {
        draw(&mut panel, &mut screen, ms);
        assert!(is_kept(&screen));
    }
    // A tap on nothing shows the rest, and the next touch hides only that.
    let plain = screen.pixels.clone();
    tap(&mut panel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 100_100);
    assert!(is_kept(&screen) && screen.pixels != plain);
    touch(&mut panel, TouchPhase::Down, FREE.0, FREE.1);
    touch(&mut panel, TouchPhase::Cancel, FREE.0, FREE.1);
    draw(&mut panel, &mut screen, 100_200);
    assert!(screen.pixels == plain);
}

#[test]
fn a_bar_that_stays_still_turns_pages_and_lets_cards_be_tapped() {
    let (mut panel, mut screen) = kept();
    tap(&mut panel, 372.0, 376.0);
    assert_eq!(panel.client().screen(), Some("s1"));
    draw(&mut panel, &mut screen, 400);
    assert!(is_kept(&screen));
    swipe(&mut panel, (100.0, 376.0), (250.0, 376.0));
    assert_eq!(panel.client().screen(), Some("s0"));
    draw(&mut panel, &mut screen, 500);
    tap(&mut panel, 80.0, 50.0);
    assert!(posted(&mut panel).0.contains("/actions/"));
}

/// Turning to a screen that is ready draws only the bar, and that is as it would be otherwise.
#[test]
fn a_screen_drawn_ahead_gets_the_bar_when_it_is_shown() {
    let (mut panel, _) = kept();
    let fonts = PanelFonts::new(MonoFonts);
    let mut spare = Screen::new(400, 400);
    while panel.prepare(true, Time::at(400), &mut spare, &fonts) == Ok(Prepared::Some) {}
    panel.page(true);
    assert_eq!(panel.take_turned(), Some(true));
    assert!(draw(&mut panel, &mut spare, 500).is_drawn);
    assert!(is_kept(&spare));
    let above = spare.painted.iter().take(352 * 400);
    assert!(above.into_iter().all(|painted| !painted));

    let (mut other, mut whole) = kept();
    other.page(true);
    draw(&mut other, &mut whole, 500);
    assert!(spare.pixels == whole.pixels);
}

#[test]
fn a_bar_that_is_let_go_goes_and_gives_its_room_back() {
    let (mut panel, mut screen) = kept();
    tap(&mut panel, PIN_AT_1.0, PIN_AT_1.1);
    assert_eq!(panel.picked_bar(), Some(false));
    draw(&mut panel, &mut screen, 400);
    assert!(has_bar(&screen) && !is_kept(&screen), "for another try");
    // It goes even when Home Assistant doesn't answer, and leaves nothing of it there.
    draw(&mut panel, &mut screen, 5_500);
    assert_eq!(at(&screen, 200, 399), color(0));
    assert_eq!(at(&screen, PIN_HEAD.0, PIN_HEAD.1), color(0));
    assert!(answer_lower(&mut panel, "high").contains("&height=400&"));
    draw(&mut panel, &mut screen, 5_600);
    assert!(!has_bar(&screen));
}

#[test]
fn a_panel_can_start_with_the_bar() {
    let config = Config {
        keeps_bar: true,
        ..common::config(SIZE)
    };
    let mut panel = scaled_by(config, &[(&controls(), "{}")]);
    let mut screen = Screen::new(400, 400);
    draw(&mut panel, &mut screen, 0);
    assert!(is_kept(&screen));
    assert_eq!(panel.picked_bar(), None);
}

/// It has them before it asks for its first cards, and the host keeps them as if picked here.
#[test]
fn home_assistant_sets_the_style_and_the_bar_as_it_starts() {
    let identity = Identity {
        id: "esp32s3-0011".into(),
        name: "Kitchen".into(),
        model: "ESP32".into(),
        version: "abc".into(),
    };
    let mut panel = WallPanel::new(Config {
        identity: Some(identity),
        ..common::config(SIZE)
    });
    let report = answer(
        &mut panel,
        200,
        br#"{"panel": {"cursor": "1.1", "settings": {"style": "classic", "keeps_bar": true}}}"#,
    );
    assert!(report.contains("/panels/esp32s3-0011"), "{report}");
    assert_eq!(panel.picked_style(), Some("classic"));
    assert_eq!(panel.picked_bar(), Some(true));
    common::fetch(&mut panel, &[(&controls(), "{}")]);
    let mut screen = Screen::new(400, 400);
    draw(&mut panel, &mut screen, 0);
    assert!(is_kept(&screen));
    assert_eq!(panel.picked_style(), None, "it is told once");
    assert_eq!(panel.picked_bar(), None, "it is told once");
}

/// Both are in the bar at the board's larger size, and a style leaves the bar there.
#[test]
fn the_bar_stays_through_another_style() {
    let mut on = picking();
    tap(&mut on.0, CLOSE.0, CLOSE.1);
    show_at(&mut on, 300);
    tap(&mut on.0, PIN.0, PIN.1);
    assert_eq!(on.0.picked_bar(), Some(true));
    tap(&mut on.0, STYLE.0, STYLE.1);
    tap(&mut on.0, CLASSIC.0, CLASSIC.1);
    assert_eq!(on.0.picked_style(), Some("classic"));
    show_at(&mut on, 400);
    show_at(&mut on, 60_000);
    assert!(has_button(&on.1));
}

/// A tap that the panel takes late.
fn tap_at(panel: &mut WallPanel<Rgb565>, (x, y): (f32, f32), at: u64) {
    for phase in [TouchPhase::Down, TouchPhase::Up] {
        panel.touch_at(rc_player::TouchEvent { phase, x, y }, Some(at));
    }
}

#[test]
fn taps_on_a_button_count_while_the_page_above_is_drawn() {
    let (mut panel, mut screen) = started(3);
    panel.shown(0);
    tap_at(&mut panel, FREE, 10);
    // It isn't on the glass before it is drawn, so this was a tap on the card.
    tap_at(&mut panel, (372.0, 376.0), 20);
    assert_eq!(panel.client().screen(), Some("s0"));
    draw(&mut panel, &mut screen, 100);
    panel.shown(200);
    tap_at(&mut panel, (372.0, 376.0), 190);
    assert_eq!(panel.client().screen(), Some("s0"));
    tap_at(&mut panel, (372.0, 376.0), 210);
    tap_at(&mut panel, (372.0, 376.0), 220);
    assert_eq!(panel.client().screen(), Some("s2"));
    // But not what is above it.
    draw(&mut panel, &mut screen, 300);
    panel.shown(1400);
    tap_at(&mut panel, (80.0, 50.0), 1000);
    assert!(!matches!(panel.step(), Step::Request(request) if request.method == Method::Post));
    tap_at(&mut panel, (80.0, 50.0), 1500);
    assert!(posted(&mut panel).0.contains("/actions/"));
}

#[test]
fn a_tap_on_a_bar_that_has_gone_is_not_one_on_the_card_under_it() {
    let document = controls();
    // The last of the button is where the bar was.
    let size = Size::new(400, 90);
    let mut panel = panel(size, &[(&document[..], "{}")]);
    let mut screen = Screen::new(400, 90);
    draw(&mut panel, &mut screen, 0);
    panel.shown(0);
    tap_at(&mut panel, (300.0, 10.0), 10);
    draw(&mut panel, &mut screen, 100);
    panel.shown(100);
    draw(&mut panel, &mut screen, 5100);
    panel.shown(5200);
    tap_at(&mut panel, (80.0, 60.0), 5190);
    assert!(!panel.is_waiting());
    tap_at(&mut panel, (80.0, 60.0), 5210);
    assert!(panel.is_waiting());
}

#[test]
fn a_late_finger_does_not_move_a_slider_but_turns_the_page() {
    let (mut panel, mut screen) = started(3);
    panel.shown(0);
    panel.page(true);
    draw(&mut panel, &mut screen, 100);
    panel.shown(1000);
    let red = color(0xFF_0000);
    assert!(at(&screen, 40, 150) == red && at(&screen, 240, 150) != red);
    tap_at(&mut panel, (300.0, 150.0), 500);
    draw(&mut panel, &mut screen, 1100);
    assert_ne!(at(&screen, 240, 150), red);
    for (phase, x) in [
        (TouchPhase::Down, 300.0),
        (TouchPhase::Drag, 200.0),
        (TouchPhase::Up, 200.0),
    ] {
        panel.touch_at(rc_player::TouchEvent { phase, x, y: 150.0 }, Some(500));
    }
    assert_eq!(panel.client().screen(), Some("s2"));
}

#[test]
fn a_style_is_picked_only_from_the_page_of_the_list_that_is_on_the_glass() {
    let mut on = picking();
    on.0.shown(200);
    tap_at(&mut on.0, NEXT, 210);
    tap_at(&mut on.0, CLASSIC, 220);
    show_at(&mut on, 300);
    on.0.shown(600);
    tap_at(&mut on.0, CLASSIC, 500);
    assert_eq!(on.0.picked_style(), None);
    tap_at(&mut on.0, CLASSIC, 610);
    assert!(on.0.picked_style().is_some());
}

/// A finger that goes this far aside, in so many steps, and is back where it came down as it goes up.
fn strays(panel: &mut WallPanel<Rgb565>, (x, y): (f32, f32), [across, down]: [f32; 2]) {
    touch(panel, TouchPhase::Down, x, y);
    for part in [0.5, 1.0, 0.5, 0.0] {
        touch(panel, TouchPhase::Drag, x + across * part, y + down * part);
    }
    touch(panel, TouchPhase::Up, x, y);
}

/// Each way a finger can stray without turning the page, from just too far for a tap on.
const ASIDE: [[f32; 2]; 8] = [
    [9.0, 0.0],
    [-9.0, 0.0],
    [0.0, 9.0],
    [0.0, -9.0],
    [55.0, 0.0],
    [-55.0, 0.0],
    [30.0, 30.0],
    [-20.0, 19.0],
];
/// A press that isn't steady.
const WOBBLES: [[f32; 2]; 4] = [[4.0, 0.0], [-6.0, 2.0], [5.0, -5.0], [0.0, 6.0]];
/// The controls' button.
const BUTTON: (f32, f32) = (80.0, 50.0);

#[test]
fn a_finger_that_was_aside_and_comes_back_does_not_tap_a_card() {
    // With no other screen, and with one that isn't ready.
    for screens in [1, 3] {
        for aside in ASIDE {
            let (mut panel, mut screen) = started(screens);
            strays(&mut panel, BUTTON, aside);
            assert!(!panel.is_waiting(), "{aside:?} with {screens}");
            draw(&mut panel, &mut screen, 1000);
            assert!(!has_bar(&screen), "{aside:?} with {screens}");
            assert_eq!(panel.client().screen(), Some("s0"));
            // The next one does.
            tap(&mut panel, BUTTON.0, BUTTON.1);
            assert!(posted(&mut panel).0.contains("/actions/"));
        }
    }
}

#[test]
fn a_press_that_wobbles_is_a_tap() {
    for aside in WOBBLES {
        let (mut panel, mut screen) = started(3);
        strays(&mut panel, BUTTON, aside);
        assert!(posted(&mut panel).0.contains("/actions/"), "{aside:?}");
        strays(&mut panel, FREE, aside);
        draw(&mut panel, &mut screen, 1000);
        assert!(has_bar(&screen), "{aside:?}");
        strays(&mut panel, (372.0, 376.0), aside);
        assert_eq!(panel.client().screen(), Some("s1"), "{aside:?}");
    }
}

#[test]
fn a_finger_that_was_aside_and_comes_back_presses_no_button_of_the_bar() {
    let next = (372.0, 376.0);
    for aside in ASIDE {
        for button in [next, PIN_AT_1, DASHBOARDS] {
            let (mut panel, mut screen) = started(3);
            tap(&mut panel, FREE.0, FREE.1);
            draw(&mut panel, &mut screen, 100);
            let before = screen.pixels.clone();
            strays(&mut panel, button, aside);
            draw(&mut panel, &mut screen, 200);
            assert!(screen.pixels == before, "{aside:?} on {button:?}");
            assert_eq!(panel.client().screen(), Some("s0"));
            assert_eq!(panel.picked_bar(), None);
        }
    }
}

#[test]
fn a_finger_that_was_aside_and_comes_back_picks_nothing_from_a_list() {
    for aside in ASIDE {
        let (mut panel, _) = choosing();
        strays(&mut panel, D2, aside);
        assert_eq!(panel.client().place().0, "d", "{aside:?}");
        strays(&mut panel, D2, [5.0, -4.0]);
        assert_eq!(panel.client().place().0, "d2");

        // The same in dp.
        let aside = aside.map(|by| by * 1.5);
        let mut on = picking();
        let list = on.1.pixels.clone();
        for at in [CLASSIC, CLOSE, NEXT] {
            strays(&mut on.0, at, aside);
        }
        assert_eq!(on.0.picked_style(), None, "{aside:?}");
        show_at(&mut on, 300);
        assert!(on.1.pixels == list, "{aside:?}");
    }
}

#[test]
fn a_slider_follows_a_finger_there_and_back() {
    let (mut panel, mut screen) = started(2);
    let red = color(0xFF_0000);
    touch(&mut panel, TouchPhase::Down, 100.0, 150.0);
    touch(&mut panel, TouchPhase::Drag, 300.0, 150.0);
    draw(&mut panel, &mut screen, 1000);
    assert_eq!(at(&screen, 240, 150), red);
    touch(&mut panel, TouchPhase::Drag, 200.0, 150.0);
    touch(&mut panel, TouchPhase::Up, 200.0, 150.0);
    draw(&mut panel, &mut screen, 2000);
    assert!(at(&screen, 140, 150) == red && at(&screen, 240, 150) != red);
}
