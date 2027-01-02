//! What a finger taps is marked at once, until Home Assistant has answered.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::panic,
    clippy::unwrap_used,
    reason = "a test stops at the first surprise"
)]
mod common;

use common::{Screen, answer, change, design, panel, scaled, tap, touch, values};
use embedded_graphics::geometry::Size;
use embedded_graphics::pixelcolor::Rgb565;
use rc_device::MonoFonts;
use rc_player::{Time, TouchPhase};
use terrazzo_wall_client::{Method, Request, Step};
use terrazzo_wall_panel::{PanelFonts, WallPanel};

const TILE: Size = Size::new(400, 56);
const ROUND: Size = Size::new(400, 400);

/// A host with two frames, as the board is.
struct Frames {
    shown: Screen,
    back: Screen,
    is_even: bool,
    drawn: usize,
}

impl Frames {
    fn new(size: Size) -> Self {
        let [shown, back] = [(); 2].map(|()| Screen::new(size.width, size.height));
        Self {
            shown,
            back,
            is_even: false,
            drawn: 0,
        }
    }

    /// The time it takes to see a touch: nothing is drawn but the mark.
    fn mark(&mut self, panel: &mut WallPanel<Rgb565>, ms: u64) -> bool {
        self.shown.painted.fill(false);
        let Ok(is_new) = panel.mark(Time::at(ms), &mut self.shown, &PanelFonts::new(MonoFonts));
        is_new
    }

    fn turn(&mut self, panel: &mut WallPanel<Rgb565>, ms: u64) {
        self.mark(panel, ms);
        let age = if self.is_even { 1 } else { 2 };
        let fonts = PanelFonts::new(MonoFonts);
        let Ok(frame) = panel.draw(Time::at(ms), &mut self.back, &fonts, age);
        if frame.is_drawn {
            std::mem::swap(&mut self.back, &mut self.shown);
            let Ok(()) = panel.swapped(&mut self.back);
            self.is_even = false;
            self.drawn += 1;
        } else if !panel.is_marked() {
            self.back.pixels.clone_from(&self.shown.pixels);
            self.is_even = true;
        }
    }
}

/// A card that is on both frames, and how it looks.
fn on_the_glass(name: &str, size: Size) -> (WallPanel<Rgb565>, Frames, Vec<Rgb565>) {
    let mut panel = panel(size, &[(&design(name), &values(name))]);
    let mut frames = Frames::new(size);
    for ms in 0..4 {
        frames.turn(&mut panel, ms);
    }
    let clean = frames.shown.pixels.clone();
    (panel, frames, clean)
}

fn tile() -> (WallPanel<Rgb565>, Frames, Vec<Rgb565>) {
    on_the_glass("tile", TILE)
}

fn next_post(panel: &mut WallPanel<Rgb565>) -> Request {
    let Step::Request(request) = panel.step() else {
        panic!("waits")
    };
    assert_eq!(request.method, Method::Post);
    request
}

#[test]
fn a_press_is_marked_at_once_and_a_tap_until_it_is_answered() {
    let (mut panel, mut frames, clean) = tile();
    let drawn = frames.drawn;
    touch(&mut panel, TouchPhase::Down, 200.0, 28.0);
    assert!(!frames.mark(&mut panel, 40), "it may become a swipe");
    assert!(frames.mark(&mut panel, 100), "before anything is drawn");
    let pressed = frames.shown.pixels.clone();
    assert!(pressed != clean);
    // A ring, and nothing in it.
    assert!(!frames.shown.painted[28 * 400 + 200]);
    assert!(frames.shown.painted() < 400 * 56 / 4);

    touch(&mut panel, TouchPhase::Up, 200.0, 28.0);
    let request = next_post(&mut panel);
    frames.turn(&mut panel, 499);
    assert!(
        frames.shown.pixels == pressed,
        "an answer may be there soon"
    );
    frames.turn(&mut panel, 500);
    let sending = frames.shown.pixels.clone();
    assert!(sending != pressed && sending != clean, "it is on its way");
    frames.turn(&mut panel, 5000);
    assert!(frames.shown.pixels == sending, "for as long as that takes");
    panel.handle(&request, 200, b"{}");
    frames.turn(&mut panel, 5010);
    assert!(frames.shown.pixels == clean);
    assert_eq!(frames.drawn, drawn, "the card itself wasn't drawn");
}

#[test]
fn an_answer_that_comes_soon_leaves_only_the_press() {
    let (mut panel, mut frames, clean) = tile();
    tap(&mut panel, 200.0, 28.0);
    assert!(frames.mark(&mut panel, 100), "also if it was up by then");
    let pressed = frames.shown.pixels.clone();
    let request = next_post(&mut panel);
    panel.handle(&request, 200, b"{}");
    frames.turn(&mut panel, 200);
    assert!(frames.shown.pixels == pressed);
    frames.turn(&mut panel, 250);
    assert!(frames.shown.pixels == clean);
}

#[test]
fn a_tap_that_fails_says_so_for_a_while() {
    let (mut panel, mut frames, clean) = tile();
    tap(&mut panel, 200.0, 28.0);
    frames.mark(&mut panel, 100);
    let request = next_post(&mut panel);
    frames.mark(&mut panel, 300);
    let sending = frames.shown.pixels.clone();
    panel.handle(&request, 0, b"");
    assert!(frames.mark(&mut panel, 400));
    assert!(frames.shown.pixels != sending && frames.shown.pixels != clean);
    // The status line is there too, until something is answered.
    assert!(!panel.status().is_empty());
    change(&mut panel, "{}");
    assert_eq!(panel.status(), "");
    assert!(frames.mark(&mut panel, 3400));
    assert!(frames.shown.pixels == clean);
}

#[test]
fn a_finger_that_slides_away_takes_the_mark_with_it_and_sends_nothing() {
    for x in [212.0, 320.0] {
        let (mut panel, mut frames, clean) = tile();
        touch(&mut panel, TouchPhase::Down, 200.0, 28.0);
        frames.mark(&mut panel, 40);
        assert!(frames.mark(&mut panel, 100));
        touch(&mut panel, TouchPhase::Drag, x, 28.0);
        assert!(frames.mark(&mut panel, 110), "at once");
        assert!(frames.shown.pixels == clean);
        touch(&mut panel, TouchPhase::Up, x, 28.0);
        assert!(!frames.mark(&mut panel, 120));
        assert!(!panel.is_waiting());
    }
}

#[test]
fn a_finger_that_is_held_asks_for_details_and_is_no_tap() {
    let (mut panel, mut frames, clean) = tile();
    touch(&mut panel, TouchPhase::Down, 200.0, 28.0);
    frames.turn(&mut panel, 100);
    frames.turn(&mut panel, 700);
    frames.turn(&mut panel, 710);
    assert!(next_post(&mut panel).path.contains("/details/"));
    assert!(frames.shown.pixels == clean);
}

#[test]
fn three_quick_taps_send_three_in_order_and_wait_for_all() {
    let (mut panel, mut frames, clean) = tile();
    for ms in [100, 200, 300] {
        tap(&mut panel, 200.0, 28.0);
        frames.turn(&mut panel, ms);
    }
    for (left, ms) in [(2, 1000), (1, 1200), (0, 1400)] {
        let request = next_post(&mut panel);
        assert!(request.path.contains("/actions/"));
        panel.handle(&request, 200, b"{}");
        frames.turn(&mut panel, ms);
        assert_eq!(frames.shown.pixels == clean, left == 0, "{left} left");
    }
    // What they did is asked for next.
    assert!(answer(&mut panel, 200, br#"{"cursor": "2", "etag": "e"}"#).contains("/values/"));
}

#[test]
fn what_is_late_or_sends_nothing_is_not_marked() {
    let (mut panel, mut frames, clean) = tile();
    panel.shown(1000);
    for phase in [TouchPhase::Down, TouchPhase::Up] {
        let touch = rc_player::TouchEvent {
            phase,
            x: 200.0,
            y: 28.0,
        };
        panel.touch_at(touch, Some(900));
        assert!(!frames.mark(&mut panel, 1010));
    }
    assert!(frames.shown.pixels == clean);

    // A chart does nothing, and neither does a heading.
    let (mut panel, mut frames, _) = on_the_glass("heading", TILE);
    touch(&mut panel, TouchPhase::Down, 200.0, 28.0);
    assert!(!frames.mark(&mut panel, 100));
}

#[test]
fn a_card_that_changes_under_a_mark_is_drawn_right() {
    let (mut panel, mut frames, _) = tile();
    let (mut plain, mut other, _) = tile();
    tap(&mut panel, 200.0, 28.0);
    frames.turn(&mut panel, 100);
    let request = next_post(&mut panel);
    for (n, name) in ["A", "Kitchen", "B", "Hall"].into_iter().enumerate() {
        // So long that the card doesn't wait for it any more.
        let ms = 500 + n as u64 * 20;
        let value = format!(r#"{{"light.s0.name": "{name}"}}"#);
        change(&mut panel, &value);
        frames.turn(&mut panel, ms);
        assert!(panel.is_marked());
        change(&mut plain, &value);
        other.turn(&mut plain, ms);
        // Only what is marked is another.
        let differs = frames.shown.pixels.iter().zip(&other.shown.pixels);
        let differs = differs.filter(|(a, b)| a != b).count();
        assert!(differs > 0 && differs < 400 * 56 / 4, "{name}: {differs}");
    }
    panel.handle(&request, 200, b"{}");
    frames.turn(&mut panel, 1300);
    assert!(frames.shown.pixels == other.shown.pixels);
    for name in ["C", "D", "E"] {
        let value = format!(r#"{{"light.s0.name": "{name}"}}"#);
        for (panel, frames) in [(&mut panel, &mut frames), (&mut plain, &mut other)] {
            change(panel, &value);
            frames.turn(panel, 1400);
        }
        assert!(frames.shown.pixels == other.shown.pixels, "{name}");
    }
}

/// Where a tap on the thermostat does something, from the left of this row on.
fn buttons(panel: &mut WallPanel<Rgb565>, frames: &mut Frames) -> Vec<(u32, u32)> {
    let mut found = Vec::new();
    let mut ms = 1000;
    for y in (4..400).step_by(8) {
        for x in (4..400).step_by(8) {
            touch(panel, TouchPhase::Down, x as f32, y as f32);
            ms += 1;
            let all = frames.shown.painted.len();
            if frames.mark(panel, ms) && frames.shown.painted() < all / 10 {
                found.push((x, y));
            }
            touch(panel, TouchPhase::Cancel, x as f32, y as f32);
            frames.mark(panel, ms);
        }
    }
    found
}

#[test]
fn a_round_button_is_tinted_and_the_rest_of_the_card_is_not() {
    let (mut panel, mut frames, clean) = on_the_glass("thermostat", ROUND);
    let found = buttons(&mut panel, &mut frames);
    assert!(frames.shown.pixels == clean, "each mark went again");
    let &(x, y) = found.last().expect("it has buttons");
    touch(&mut panel, TouchPhase::Down, x as f32, y as f32);
    frames.mark(&mut panel, 90_000);
    let changed: Vec<_> = (0..clean.len())
        .filter(|&at| clean[at] != frames.shown.pixels[at])
        .collect();
    let [left, right] = [
        changed.iter().map(|at| at % 400).min().unwrap(),
        changed.iter().map(|at| at % 400).max().unwrap(),
    ];
    assert!(right - left < 72, "{left} to {right}");
    assert!((left..=right).contains(&(x as usize)));
}

#[test]
fn a_mark_is_right_at_any_scale_and_at_the_edge() {
    for scale in [1.0, 1.5, 2.0] {
        let size = Size::new((400.0 * scale) as u32, (56.0 * scale) as u32);
        let mut panel = scaled(scale, size, &[(&design("tile"), &values("tile"))]);
        let mut frames = Frames::new(size);
        frames.turn(&mut panel, 0);
        frames.turn(&mut panel, 1);
        let clean = frames.shown.pixels.clone();
        tap(&mut panel, 200.0 * scale, 28.0 * scale);
        frames.mark(&mut panel, 10);
        frames.mark(&mut panel, 500);
        assert!(frames.shown.pixels != clean);
        let request = next_post(&mut panel);
        panel.handle(&request, 200, b"{}");
        frames.mark(&mut panel, 650);
        assert!(frames.shown.pixels == clean, "{scale}");
    }
}

#[test]
fn a_finger_that_comes_down_stops_what_is_being_drawn() {
    use std::sync::atomic::{AtomicUsize, Ordering::Relaxed};
    static LEFT: AtomicUsize = AtomicUsize::new(usize::MAX);
    let (mut panel, mut frames, _) = tile();
    let (mut plain, mut other, _) = tile();
    for (panel, frames) in [(&mut panel, &mut frames), (&mut plain, &mut other)] {
        change(panel, r#"{"light.s0.name": "Attic"}"#);
        frames.is_even = true;
    }
    panel.set_touched(|| LEFT.fetch_sub(1, Relaxed) < usize::MAX / 2);
    for after in [1, 5, 20] {
        LEFT.store(usize::MAX / 2 + after, Relaxed);
        let drawn = frames.drawn;
        let before = frames.shown.pixels.clone();
        frames.turn(&mut panel, 100);
        assert_eq!(frames.drawn, drawn, "nothing of it is shown");
        assert!(frames.shown.pixels == before);
        // Now the touch is taken, and the mark is there before the rest.
        touch(&mut panel, TouchPhase::Down, 200.0, 28.0);
        assert!(!frames.mark(&mut panel, 101));
        assert!(frames.mark(&mut panel, 161));
        touch(&mut panel, TouchPhase::Cancel, 200.0, 28.0);
        assert!(frames.mark(&mut panel, 162));
    }
    LEFT.store(usize::MAX, Relaxed);
    frames.turn(&mut panel, 200);
    other.turn(&mut plain, 200);
    assert!(frames.shown.pixels == other.shown.pixels);
}

#[test]
fn a_card_is_drawn_once_a_tap_has_changed_it_and_not_before() {
    let (mut panel, mut frames, _) = tile();
    let drawn = frames.drawn;
    change(&mut panel, r#"{"light.s0.name": "Hall"}"#);
    tap(&mut panel, 200.0, 28.0);
    frames.turn(&mut panel, 100);
    frames.turn(&mut panel, 120);
    let request = next_post(&mut panel);
    panel.handle(&request, 200, b"{}");
    frames.turn(&mut panel, 260);
    assert_eq!(frames.drawn, drawn, "what it did isn't here yet");
    change(&mut panel, r#"{"light.s0.name": "Attic"}"#);
    frames.turn(&mut panel, 270);
    assert_eq!(frames.drawn, drawn + 1, "it is now");
}

#[test]
fn a_card_waits_for_a_tap_only_for_a_moment() {
    let (mut panel, mut frames, _) = tile();
    let drawn = frames.drawn;
    change(&mut panel, r#"{"light.s0.name": "Hall"}"#);
    tap(&mut panel, 200.0, 28.0);
    for ms in [100, 250, 399] {
        frames.turn(&mut panel, ms);
        assert_eq!(frames.drawn, drawn, "{ms}");
    }
    frames.turn(&mut panel, 400);
    assert_eq!(frames.drawn, drawn + 1, "without an answer too");
}

#[test]
fn a_card_doesnt_wait_for_a_swipe() {
    let (mut panel, mut frames, _) = tile();
    let drawn = frames.drawn;
    touch(&mut panel, TouchPhase::Down, 200.0, 28.0);
    change(&mut panel, r#"{"light.s0.name": "Hall"}"#);
    frames.turn(&mut panel, 100);
    assert_eq!(frames.drawn, drawn);
    touch(&mut panel, TouchPhase::Drag, 260.0, 28.0);
    frames.turn(&mut panel, 120);
    assert_eq!(frames.drawn, drawn + 1);
}

#[test]
fn a_mark_stays_as_it_is_while_another_comes_and_goes() {
    let (mut panel, mut frames, clean) = on_the_glass("thermostat", ROUND);
    let found = buttons(&mut panel, &mut frames);
    let (&first, &last) = (found.first().unwrap(), found.last().unwrap());
    let ends = |(x, y): (u32, u32)| (x as f32, y as f32);
    let ((x, y), (other_x, other_y)) = (ends(first), ends(last));
    assert!((other_x - x).hypot(other_y - y) > 72.0, "two buttons");
    tap(&mut panel, x, y);
    frames.mark(&mut panel, 90_000);
    frames.mark(&mut panel, 90_200);
    let sending = frames.shown.pixels.clone();
    touch(&mut panel, TouchPhase::Down, other_x, other_y);
    assert!(frames.mark(&mut panel, 90_300));
    let is_touched = frames.shown.painted.iter().zip(&sending).zip(&clean);
    let is_touched = is_touched.filter(|((painted, sending), clean)| **painted && sending != clean);
    assert_eq!(is_touched.count(), 0, "it isn't painted again");
    touch(&mut panel, TouchPhase::Cancel, other_x, other_y);
    frames.mark(&mut panel, 90_310);
    assert!(frames.shown.pixels == sending);
    let request = next_post(&mut panel);
    panel.handle(&request, 200, b"{}");
    frames.mark(&mut panel, 90_320);
    assert!(frames.shown.pixels == clean);
}

#[test]
fn nothing_flashes_up_when_an_answer_comes_just_as_it_says_that_it_waits() {
    let (mut panel, mut frames, clean) = tile();
    tap(&mut panel, 200.0, 28.0);
    frames.mark(&mut panel, 100);
    let request = next_post(&mut panel);
    frames.mark(&mut panel, 500);
    let sending = frames.shown.pixels.clone();
    panel.handle(&request, 200, b"{}");
    assert!(!frames.mark(&mut panel, 510));
    assert!(!frames.mark(&mut panel, 649));
    assert!(frames.shown.pixels == sending && sending != clean);
    assert!(frames.mark(&mut panel, 650));
    assert!(frames.shown.pixels == clean);
}

#[test]
fn a_swipe_that_begins_on_a_card_never_shows_a_ring() {
    let (mut panel, mut frames, clean) = tile();
    touch(&mut panel, TouchPhase::Down, 200.0, 28.0);
    assert!(!frames.mark(&mut panel, 100));
    touch(&mut panel, TouchPhase::Drag, 205.0, 28.0);
    assert!(!frames.mark(&mut panel, 120));
    // It is slow, and hasn't gone far enough to be one yet.
    assert!(!frames.mark(&mut panel, 300));
    touch(&mut panel, TouchPhase::Drag, 260.0, 28.0);
    assert!(!frames.mark(&mut panel, 320));
    touch(&mut panel, TouchPhase::Up, 260.0, 28.0);
    assert!(!frames.mark(&mut panel, 340));
    assert!(frames.shown.pixels == clean);
}

#[test]
fn a_finger_that_rests_on_a_card_gets_its_ring_after_a_moment() {
    let (mut panel, mut frames, clean) = tile();
    touch(&mut panel, TouchPhase::Down, 200.0, 28.0);
    assert!(!frames.mark(&mut panel, 100));
    touch(&mut panel, TouchPhase::Drag, 201.0, 29.0);
    assert!(!frames.mark(&mut panel, 159));
    assert!(frames.mark(&mut panel, 160));
    assert!(frames.shown.pixels != clean);
}

#[test]
fn a_short_tap_on_a_card_shows_as_soon_as_the_finger_lifts() {
    for strays in [0.0, 5.0] {
        let (mut panel, mut frames, clean) = tile();
        touch(&mut panel, TouchPhase::Down, 200.0, 28.0);
        assert!(!frames.mark(&mut panel, 100));
        touch(&mut panel, TouchPhase::Drag, 200.0 + strays, 28.0);
        touch(&mut panel, TouchPhase::Up, 200.0 + strays, 28.0);
        assert!(frames.mark(&mut panel, 130));
        assert!(frames.shown.pixels != clean);
        next_post(&mut panel);
    }
}

#[test]
fn a_ring_stays_when_its_card_is_tapped_again() {
    let (mut panel, mut frames, _) = tile();
    tap(&mut panel, 200.0, 28.0);
    assert!(frames.mark(&mut panel, 100));
    touch(&mut panel, TouchPhase::Down, 200.0, 28.0);
    assert!(!frames.mark(&mut panel, 180), "it doesn't go and come");
}
