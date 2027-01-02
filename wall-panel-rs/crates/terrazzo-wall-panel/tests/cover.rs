//! The bar, its outlines and the status line come and go on the glass without the document.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::panic,
    clippy::unwrap_used,
    reason = "a test stops at the first surprise"
)]
mod common;

use common::{Screen, change, config, design, scaled_by, tap, values};
use embedded_graphics::geometry::Size;
use embedded_graphics::pixelcolor::Rgb565;
use rc_device::MonoFonts;
use rc_player::Time;
use terrazzo_wall_client::Config;
use terrazzo_wall_panel::{PanelFonts, Prepared, WallPanel};

const SIZE: Size = Size::new(400, 400);

/// A host with two frames, which makes them the same when it `evens`, as the board does while nothing
/// happens.
struct Frames {
    shown: Screen,
    back: Screen,
    spare: Screen,
    age: u8,
    drawn: usize,
}

impl Frames {
    fn new(size: Size) -> Self {
        let [shown, back, spare] = [(); 3].map(|()| Screen::new(size.width, size.height));
        Self {
            shown,
            back,
            spare,
            age: 0,
            drawn: 0,
        }
    }

    fn even(&mut self) {
        self.back.pixels.clone_from(&self.shown.pixels);
        self.age = 1;
    }

    /// Some rows only.
    fn even_half(&mut self) {
        let half = self.shown.pixels.len() / 2;
        let from = self.shown.pixels[half..].to_vec();
        self.back.pixels[half..].copy_from_slice(&from);
    }

    fn prepare(&mut self, panel: &mut WallPanel<Rgb565>, ms: u64) {
        let fonts = PanelFonts::new(MonoFonts);
        while panel.prepare(true, Time::at(ms), &mut self.spare, &fonts) == Ok(Prepared::Some) {}
    }

    /// True if what is on the glass changed there.
    fn turn(&mut self, panel: &mut WallPanel<Rgb565>, ms: u64) -> bool {
        let fonts = PanelFonts::new(MonoFonts);
        self.shown.painted.fill(false);
        let Ok(is_new) = panel.mark(Time::at(ms), &mut self.shown, &fonts);
        let is_turned = panel.take_turned() == Some(true);
        if is_turned {
            std::mem::swap(&mut self.back, &mut self.spare);
            self.age = 1;
        }
        let Ok(frame) = panel.draw(Time::at(ms), &mut self.back, &fonts, self.age);
        if frame.is_drawn || is_turned {
            std::mem::swap(&mut self.back, &mut self.shown);
            let Ok(()) = panel.swapped(&mut self.back);
            self.age = 2;
            self.drawn += 1;
        }
        is_new
    }
}

fn two_cards(size: Size, keeps_bar: bool) -> WallPanel<Rgb565> {
    let card = (&design("entities")[..], &values("entities")[..]);
    let config = Config {
        keeps_bar,
        ..config(size)
    };
    scaled_by(config, &[card, card])
}

fn entities(keeps_bar: bool) -> (WallPanel<Rgb565>, Frames) {
    drawn(SIZE, keeps_bar)
}

fn drawn(size: Size, keeps_bar: bool) -> (WallPanel<Rgb565>, Frames) {
    let mut panel = two_cards(size, keeps_bar);
    let mut frames = Frames::new(size);
    for ms in 0..4 {
        frames.turn(&mut panel, ms);
    }
    (panel, frames)
}

/// Where there is nothing to tap.
const FREE: [f32; 2] = [200.0, 5.0];
/// The button that keeps the bar.
const PIN: [f32; 2] = [172.0, 376.0];

#[test]
fn it_all_comes_and_goes_without_the_document() {
    let (mut panel, mut frames) = entities(false);
    let (drawn, clean) = (frames.drawn, frames.shown.pixels.clone());

    tap(&mut panel, FREE[0], FREE[1]);
    assert!(frames.turn(&mut panel, 500));
    assert!(frames.shown.pixels != clean);
    let bar = 400 * 48;
    let painted = frames.shown.painted();
    assert!(painted > bar && painted < 2 * bar, "{painted}");
    assert!(!frames.turn(&mut panel, 600), "once");

    panel.say("no Wi-Fi");
    let without = frames.shown.pixels.clone();
    assert!(frames.turn(&mut panel, 700));
    assert!(frames.shown.pixels != without);
    panel.say("");
    assert!(frames.turn(&mut panel, 800));
    assert!(frames.shown.pixels == without);

    assert!(frames.turn(&mut panel, 5600));
    assert!(frames.shown.pixels == clean);
    assert_eq!(frames.drawn, drawn, "the card stayed as it was");
}

/// The line is on top of some outlines. It stays as it is when those come and go.
#[test]
fn what_stays_is_not_painted_again() {
    // So low that the line is over the last row of the card.
    let (mut panel, mut frames) = drawn(Size::new(400, 236), true);
    panel.say("no Wi-Fi");
    frames.turn(&mut panel, 100);
    for ms in [200, 6000] {
        if ms == 200 {
            tap(&mut panel, FREE[0], FREE[1]);
        }
        assert!(frames.turn(&mut panel, ms));
        // The bar, and the line above it.
        let below = &frames.shown.painted[400 * 163..];
        assert!(below.iter().all(|painted| !painted), "{ms}");
    }
}

/// The same outline goes twice, and the line that was on it in between. What the line hid was the
/// outline, which must not come back.
#[test]
fn what_went_twice_stays_gone() {
    let size = Size::new(400, 236);
    let (mut panel, mut frames) = drawn(size, true);
    let (mut one, mut single) = (two_cards(size, true), Screen::new(size.width, size.height));
    for ms in 0..4 {
        common::draw(&mut one, &mut single, ms);
    }
    type Do = fn(&mut WallPanel<Rgb565>);
    let shows: Do = |panel| tap(panel, FREE[0], FREE[1]);
    let steps: [(u64, Do); 9] = [
        // For both frames to have it all.
        (50, |panel| change(panel, r#"{"light.s0.name": "Den"}"#)),
        (60, |panel| change(panel, r#"{"light.s0.name": "Attic"}"#)),
        (100, shows),
        (6000, |_| {}),
        (6100, shows),
        (6200, |panel| panel.say("no Wi-Fi")),
        (6300, |panel| panel.say("")),
        (12_000, |_| {}),
        (12_100, |panel| {
            change(panel, r#"{"light.s0.name": "Hall"}"#)
        }),
    ];
    for (ms, step) in steps {
        step(&mut panel);
        step(&mut one);
        frames.turn(&mut panel, ms);
        common::draw(&mut one, &mut single, ms);
        assert!(frames.shown.pixels == single.pixels, "{ms}");
    }
}

/// As its pin goes in and out, no pixel of the bar is anything else meanwhile.
#[test]
fn a_bar_is_pinned_in_one_go() {
    let (mut panel, mut frames) = entities(true);
    tap(&mut panel, FREE[0], FREE[1]);
    frames.turn(&mut panel, 100);
    for ms in [200, 300, 400] {
        tap(&mut panel, PIN[0], PIN[1]);
        frames.shown.painted_again.fill(false);
        assert!(frames.turn(&mut panel, ms));
        let bar = &frames.shown.painted_again[400 * 352..];
        assert!(bar.iter().all(|again| !again), "{ms}");
    }
}

/// Whatever the other frame had, and whenever it was made the same, a change to the document leaves
/// what it would have on a single one.
#[test]
fn the_other_frame_keeps_nothing_of_it() {
    same_as_on_one(false);
}

#[test]
fn nor_with_a_bar_that_stays() {
    same_as_on_one(true);
}

fn same_as_on_one(keeps_bar: bool) {
    type Do = fn(&mut WallPanel<Rgb565>);
    let steps: [Do; 20] = [
        |panel| tap(panel, FREE[0], FREE[1]),
        |panel| panel.say("no Wi-Fi"),
        |panel| panel.say("no answer"),
        |panel| change(panel, r#"{"light.s0.name": "Hall"}"#),
        |panel| panel.say(""),
        // It goes.
        |_| {},
        |panel| change(panel, r#"{"light.s0.name": "Den"}"#),
        |panel| panel.say("no Wi-Fi"),
        // There and back again. One that is ready has the line too.
        |panel| panel.page(true),
        |panel| panel.page(true),
        |panel| panel.say(""),
        |panel| change(panel, r#"{"light.s0.name": "Attic"}"#),
        |panel| tap(panel, FREE[0], FREE[1]),
        |panel| tap(panel, FREE[0], FREE[1]),
        |panel| change(panel, r#"{"light.s0.name": "Hall"}"#),
        // Its pin: the bar stays from now on, or is let go. No other design comes for that.
        |panel| tap(panel, FREE[0], FREE[1]),
        |panel| tap(panel, PIN[0], PIN[1]),
        |panel| panel.say("no Wi-Fi"),
        |_| {},
        |panel| panel.say(""),
    ];
    // After which step it is made the same, all of it or some. And when the next screen is made ready:
    // never, or in each step or every second one.
    for case in 0..steps.len() * 2 {
        let (evens, is_half, every) = (case / 2, case % 2 == 1, case % 3);
        let (mut panel, mut frames) = entities(keeps_bar);
        let mut one = two_cards(SIZE, keeps_bar);
        let mut single = Screen::new(SIZE.width, SIZE.height);
        for ms in 0..4 {
            common::draw(&mut one, &mut single, ms);
        }
        let mut ms = 1000;
        for (nth, step) in steps.iter().enumerate() {
            ms += if nth == 5 || nth == 18 { 6000 } else { 100 };
            step(&mut one);
            step(&mut panel);
            common::draw(&mut one, &mut single, ms);
            frames.turn(&mut panel, ms);
            let is_same = frames.shown.pixels == single.pixels;
            assert!(is_same, "bar {keeps_bar}, case {case}, step {nth}");
            match (nth == evens, is_half) {
                (true, false) => frames.even(),
                (true, true) => frames.even_half(),
                _ => {}
            }
            if every > 0 && nth % every == 0 {
                frames.prepare(&mut panel, ms);
            }
        }
    }
}

/// Another line is written on a screen that is ready, and the card there stays as it was.
#[test]
fn a_line_changes_on_a_screen_drawn_ahead_without_its_document() {
    let (mut panel, mut frames) = entities(false);
    frames.prepare(&mut panel, 100);
    let clean = frames.spare.pixels.clone();
    panel.say("no Wi-Fi");
    frames.spare.painted.fill(false);
    frames.prepare(&mut panel, 200);
    let painted = frames.spare.painted();
    assert!(painted > 0 && painted < 400 * 40, "{painted}");
    panel.say("");
    frames.prepare(&mut panel, 300);
    assert!(frames.spare.pixels == clean);
}
