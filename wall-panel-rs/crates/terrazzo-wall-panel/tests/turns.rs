//! Turning back to the screen that was there before: its frame is kept.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::panic,
    clippy::unwrap_used,
    reason = "a test stops at the first surprise"
)]
mod common;

use common::{Screen, change, design, panel, tap, values};
use embedded_graphics::geometry::Size;
use embedded_graphics::pixelcolor::Rgb565;
use rc_device::MonoFonts;
use rc_player::Time;
use terrazzo_wall_panel::{PanelFonts, Prepared, WallPanel};

const SIZE: Size = Size::new(400, 400);

/// A host as the board is: two frames, and one for the screen on each side.
struct Host {
    shown: Screen,
    canvas: Screen,
    /// Back, and on.
    spares: [Screen; 2],
    age: u8,
    /// How much of the last frame was painted once it was to be shown.
    painted: usize,
}

impl Host {
    fn new() -> Self {
        let new = || Screen::new(SIZE.width, SIZE.height);
        Self {
            shown: new(),
            canvas: new(),
            spares: [new(), new()],
            age: 0,
            painted: 0,
        }
    }

    fn turn(&mut self, panel: &mut WallPanel<Rgb565>, ms: u64) {
        let (time, fonts) = (Time::at(ms), PanelFonts::new(MonoFonts));
        let Ok(_) = panel.mark(time, &mut self.shown, &fonts);
        let turned = panel.take_turned();
        if let Some(forward) = turned {
            std::mem::swap(&mut self.canvas, &mut self.spares[usize::from(forward)]);
            self.age = 1;
        }
        self.canvas.painted.fill(false);
        let Ok(frame) = panel.draw(time, &mut self.canvas, &fonts, self.age);
        if frame.is_drawn || turned.is_some() {
            self.painted = self.canvas.painted();
            std::mem::swap(&mut self.canvas, &mut self.shown);
            self.age = 2;
            let Ok(()) = panel.swapped(&mut self.canvas);
            panel.keep_gone(|forward| {
                std::mem::swap(&mut self.canvas, &mut self.spares[usize::from(forward)]);
                true
            });
        }
    }

    /// How many steps it took to have both ready.
    fn prepare(&mut self, panel: &mut WallPanel<Rgb565>, ms: u64) -> usize {
        let fonts = PanelFonts::new(MonoFonts);
        let mut steps = 0;
        for forward in [true, false] {
            let spare = &mut self.spares[usize::from(forward)];
            while panel.prepare(forward, Time::at(ms), spare, &fonts) == Ok(Prepared::Some) {
                steps += 1;
            }
        }
        steps
    }
}

fn three() -> WallPanel<Rgb565> {
    let cards = ["entities", "thermostat", "tile"].map(|name| (design(name), values(name)));
    let [a, b, c] = &cards;
    panel(SIZE, &[(&a.0, &a.1), (&b.0, &b.1), (&c.0, &c.1)])
}

fn started() -> (WallPanel<Rgb565>, Host) {
    let (mut panel, mut host) = (three(), Host::new());
    for ms in 0..4 {
        host.turn(&mut panel, ms);
    }
    (panel, host)
}

#[test]
fn the_screen_just_left_is_there_at_once() {
    for is_ready in [false, true] {
        let (mut panel, mut host) = started();
        let first = host.shown.pixels.clone();
        if is_ready {
            host.prepare(&mut panel, 100);
        }
        panel.page(true);
        host.turn(&mut panel, 200);
        assert!(host.shown.pixels != first);
        let second = host.shown.pixels.clone();

        panel.page(false);
        host.turn(&mut panel, 300);
        assert_eq!(host.painted, 0, "{is_ready}");
        assert!(host.shown.pixels == first);
        // And on again.
        panel.page(true);
        host.turn(&mut panel, 400);
        assert_eq!(host.painted, 0, "{is_ready}");
        assert!(host.shown.pixels == second);
    }
}

#[test]
fn after_a_turn_only_the_screen_ahead_is_made_ready() {
    let (mut panel, mut host) = started();
    let both = host.prepare(&mut panel, 100);
    panel.page(true);
    host.turn(&mut panel, 200);
    let one = host.prepare(&mut panel, 300);
    assert!(one < both, "{one} steps of {both}");
}

/// Through turns either way, with what changes in between, and whatever is ready.
#[test]
fn it_shows_the_same_as_when_all_is_drawn_anew() {
    type Do = fn(&mut WallPanel<Rgb565>);
    let on: Do = |panel| panel.page(true);
    let back: Do = |panel| panel.page(false);
    let hall: Do = |panel| change(panel, r#"{"light.s0.name": "Hall"}"#);
    let den: Do = |panel| change(panel, r#"{"light.s0.name": "Den"}"#);
    let says: Do = |panel| panel.say("no Wi-Fi");
    let quiet: Do = |panel| panel.say("");
    let taps: Do = |panel| tap(panel, 200.0, 5.0);
    let steps = [
        on, hall, back, says, on, quiet, back, den, on, on, back, back, taps, on, says, back, hall,
        taps, quiet, on, on, on, den, back, back, back, on,
    ];
    // Which steps the others are made ready after: none, each, or every so many.
    for every in 0..4 {
        let (mut panel, mut host) = started();
        let (mut one, mut single) = (three(), Screen::new(SIZE.width, SIZE.height));
        for ms in 0..4 {
            common::draw(&mut one, &mut single, ms);
        }
        let mut ms = 1000;
        for (nth, step) in steps.iter().enumerate() {
            // Long enough for what moves to be still.
            ms += 2000;
            step(&mut panel);
            step(&mut one);
            for ms in ms..ms + 3 {
                host.turn(&mut panel, ms);
                common::draw(&mut one, &mut single, ms);
            }
            host.turn(&mut panel, ms + 1500);
            common::draw(&mut one, &mut single, ms + 1500);
            assert!(host.shown.pixels == single.pixels, "{every}, step {nth}");
            if every > 0 && nth % every == 0 {
                host.prepare(&mut panel, ms + 1600);
            }
        }
    }
}
