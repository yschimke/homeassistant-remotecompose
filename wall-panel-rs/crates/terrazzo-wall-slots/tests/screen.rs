//! A screen that stops, comes back, or doesn't.
use terrazzo_wall_slots::screen::{GONE_MS, STEADY_MS, Screen, Seen};

const LOOK: u64 = 500;

#[test]
fn a_screen_is_steady_after_three_minutes_without_a_break() {
    let mut screen = Screen::new(1_000);
    for now in (1_000..1_000 + STEADY_MS).step_by(LOOK as usize) {
        assert_eq!(screen.look(19, now), Seen::Same);
        assert!(!screen.is_steady(now));
    }
    assert!(screen.is_steady(1_000 + STEADY_MS));
}

#[test]
fn a_stop_is_told_once_and_starts_the_three_minutes_again() {
    let mut screen = Screen::new(0);
    assert_eq!(screen.look(19, STEADY_MS), Seen::Same);
    assert!(screen.is_steady(STEADY_MS));

    assert_eq!(screen.look(0, STEADY_MS + LOOK), Seen::Stopped);
    assert_eq!(screen.look(0, STEADY_MS + 2 * LOOK), Seen::Same);
    assert!(!screen.is_on() && !screen.is_steady(STEADY_MS + 2 * LOOK));

    let back = STEADY_MS + 3 * LOOK;
    assert_eq!(screen.look(1, back), Seen::Back(3 * LOOK));
    assert!(screen.is_on() && !screen.is_steady(back + STEADY_MS - 1));
    assert!(screen.is_steady(back + STEADY_MS));
    assert_eq!(screen.stops, 1);
}

#[test]
fn a_screen_that_stays_away_is_gone() {
    let mut screen = Screen::new(0);
    assert_eq!(screen.look(0, LOOK), Seen::Stopped);
    assert_eq!(screen.look(0, GONE_MS - 1), Seen::Same);
    assert_eq!(screen.look(0, GONE_MS), Seen::Gone);
}

/// Whoever looks may be busy for long, such as with a large picture.
#[test]
fn a_late_look_that_finds_pictures_is_no_stop() {
    let mut screen = Screen::new(0);
    assert_eq!(screen.look(700, 2 * GONE_MS), Seen::Same);
    assert_eq!(screen.stops, 0);
}
