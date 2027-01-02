//! Touches on their way from the task that reads the touch controller to the one that draws, which
//! takes them between two frames: each is known from when it began, however long a frame takes.
use rc_player::{TouchEvent, TouchPhase};

/// How many wait. A finger that moves for 1.8 s fills this.
const MOST: usize = 48;
/// While nobody takes them, a move less than this after the last but one takes the place of the last,
/// in milliseconds. That leaves one each 40 ms.
const APART: u32 = 50;
/// How long until the next look, in milliseconds: as often as the controller looks itself, or less often
/// while a frame is drawn and no finger is down. Each look costs the frame about a millisecond, as both
/// cores share the cache for code and the bus behind it. A tap takes longer than the time between two.
const OFTEN: u64 = 10;
const SELDOM: u64 = 40;
/// After this long without [`Touches::take`], in milliseconds, a frame is being drawn.
const DRAWN: u64 = 20;
/// Longer than this between two looks at the controller, in milliseconds, and a finger that is down
/// may have been anywhere before. A write to flash takes that long.
const GAP: u64 = 50;
/// One that is found then and stays within so many pixels for so many milliseconds is no swipe that
/// goes on, which would be further: it came down there.
const NEAR: f32 = 10.0;
const WATCHED: u64 = 30;

/// A touch, and when.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Seen {
    /// What the finger did.
    pub touch: TouchEvent,
    /// From when on it may have done that, in milliseconds. `None`: it isn't known where the finger
    /// came down. See [`WallPanel::touch_at`](crate::WallPanel::touch_at).
    pub at: Option<u64>,
}

#[derive(Clone, Copy)]
struct Entry {
    touch: TouchEvent,
    /// The time's lower half, as there are many of these in little memory.
    at: u32,
    is_known: bool,
}

/// What the finger does with what it has done so far.
#[derive(Clone, Copy, PartialEq, Eq)]
enum Finger {
    Up,
    Down,
    /// There was no room for all of it.
    Lost,
}

/// The touches that wait. A touch is there whole or ends in a [`TouchPhase::Cancel`], so that one
/// without its middle is no tap.
pub struct Touches {
    entries: [Entry; MOST],
    first: usize,
    count: usize,
    finger: Finger,
    /// Where it came down, and how far from there it has been in the moves that stay.
    start: [f32; 2],
    furthest: f32,
    /// How a finger that was found after a gap began, until it is known whether that was there, and when
    /// it was found.
    found: Option<(Entry, u64)>,
    /// When the controller was asked last.
    looked_at: Option<u64>,
    /// When somebody last wanted to have one.
    taken_at: u64,
}

impl Default for Touches {
    fn default() -> Self {
        Self::new()
    }
}

impl core::fmt::Debug for Touches {
    fn fmt(&self, f: &mut core::fmt::Formatter<'_>) -> core::fmt::Result {
        f.debug_struct("Touches")
            .field("count", &self.count)
            .finish_non_exhaustive()
    }
}

impl Touches {
    /// None yet.
    pub const fn new() -> Self {
        const NONE: Entry = Entry {
            touch: TouchEvent {
                phase: TouchPhase::Cancel,
                x: 0.0,
                y: 0.0,
            },
            at: 0,
            is_known: false,
        };
        Self {
            entries: [NONE; MOST],
            first: 0,
            count: 0,
            finger: Finger::Up,
            start: [0.0; 2],
            furthest: 0.0,
            found: None,
            looked_at: None,
            taken_at: 0,
        }
    }

    /// Takes what one look at the controller gave, also if that is nothing. Don't call it for a look
    /// that failed.
    pub fn look(&mut self, touch: Option<TouchEvent>, now: u64) {
        let before = self.looked_at.replace(now);
        if let Some((began, at)) = self.found {
            let is_near = touch.is_none_or(|touch| {
                let [x, y] = [touch.x - began.touch.x, touch.y - began.touch.y];
                touch.phase != TouchPhase::Cancel && x.abs().max(y.abs()) <= NEAR
            });
            let is_watched = now.saturating_sub(at) >= WATCHED;
            let is_down = touch.is_none_or(|touch| touch.phase == TouchPhase::Drag);
            if is_near && is_down && !is_watched {
                return;
            }
            self.found = None;
            let is_known = began.is_known && is_near && is_watched;
            self.begin(Entry { is_known, ..began });
        }
        let Some(touch) = touch else { return };
        let entry = Entry {
            touch,
            at: before.unwrap_or(now) as u32,
            is_known: before.is_some(),
        };
        let left = MOST.saturating_sub(self.count);
        match (touch.phase, self.finger) {
            (TouchPhase::Down, _) => {
                if before.is_some_and(|before| now.saturating_sub(before) > GAP) {
                    self.found = Some((entry, now));
                } else {
                    self.begin(entry);
                }
            }
            (_, Finger::Up | Finger::Lost) => {}
            (TouchPhase::Drag, Finger::Down) => {
                if self.replace(entry) {
                } else if left >= 2 {
                    self.push(entry);
                } else {
                    let phase = TouchPhase::Cancel;
                    let touch = TouchEvent { phase, ..touch };
                    self.push(Entry { touch, ..entry });
                    self.finger = Finger::Lost;
                }
            }
            (TouchPhase::Up | TouchPhase::Cancel, Finger::Down) => {
                self.push(entry);
                self.finger = Finger::Up;
            }
        }
    }

    /// In how many milliseconds to look again.
    pub fn next_look(&self, now: u64) -> u64 {
        let is_up = self.finger == Finger::Up && self.found.is_none();
        if is_up && now.saturating_sub(self.taken_at) > DRAWN {
            SELDOM
        } else {
            OFTEN
        }
    }

    /// A finger came down.
    fn begin(&mut self, entry: Entry) {
        self.start = [entry.touch.x, entry.touch.y];
        self.furthest = 0.0;
        // With room for its end.
        self.finger = if MOST.saturating_sub(self.count) >= 2 {
            self.push(entry);
            Finger::Down
        } else {
            Finger::Lost
        };
    }

    /// Whether a finger came down that wasn't taken yet.
    pub fn has_press(&self) -> bool {
        (0..self.count).any(|nth| {
            let entry = self.entries.get(place(self.first, nth));
            entry.is_some_and(|entry| entry.touch.phase == TouchPhase::Down)
        })
    }

    /// The next one, in order.
    pub fn take(&mut self, now: u64) -> Option<Seen> {
        self.taken_at = now;
        self.count = self.count.checked_sub(1)?;
        let entry = self.entries.get(self.first)?;
        let age = (now as u32).wrapping_sub(entry.at);
        let seen = Seen {
            touch: entry.touch,
            at: entry.is_known.then_some(now.saturating_sub(u64::from(age))),
        };
        self.first = place(self.first, 1);
        Some(seen)
    }

    /// How far this is from where the finger came down, along the axis where that is more.
    fn far(&self, touch: TouchEvent) -> f32 {
        let [x, y] = self.start;
        (touch.x - x).abs().max((touch.y - y).abs())
    }

    /// Puts a move in the place of the last, if that came just before it. Where the finger was furthest
    /// from its start stays, however soon it came back: it was no tap then.
    fn replace(&mut self, entry: Entry) -> bool {
        let at = |back: usize| {
            let nth = self.count.checked_sub(back)?;
            Some(place(self.first, nth))
        };
        let (Some(last), Some(before)) = (at(1), at(2)) else {
            return false;
        };
        let Some(since) = self.entries.get(before).map(|before| before.at) else {
            return false;
        };
        let far = self.entries.get(last).map(|last| self.far(last.touch));
        if let Some(far) = far.filter(|&far| far > self.furthest && far > self.far(entry.touch)) {
            self.furthest = far;
            return false;
        }
        match self.entries.get_mut(last) {
            Some(last)
                if last.touch.phase == TouchPhase::Drag && entry.at.wrapping_sub(since) < APART =>
            {
                *last = entry;
                true
            }
            _ => false,
        }
    }

    fn push(&mut self, entry: Entry) {
        if let Some(free) = self.entries.get_mut(place(self.first, self.count)) {
            *free = entry;
            self.count = self.count.saturating_add(1).min(MOST);
        }
    }
}

/// The place this many after another, as the last is before the first.
fn place(first: usize, after: usize) -> usize {
    let at = first.saturating_add(after);
    at.checked_sub(MOST).unwrap_or(at)
}

#[cfg(test)]
#[allow(clippy::arithmetic_side_effects, reason = "a test stops at a surprise")]
mod tests {
    extern crate std;
    use std::vec::Vec;

    use super::*;

    fn touch(phase: TouchPhase, x: f32) -> Option<TouchEvent> {
        Some(TouchEvent { phase, x, y: 0.0 })
    }

    fn all(touches: &mut Touches, now: u64) -> Vec<Seen> {
        core::iter::from_fn(|| touches.take(now)).collect()
    }

    /// A swipe as the controller sees it, from `from` on.
    fn swipe(touches: &mut Touches, from: u64) {
        touches.look(None, from);
        touches.look(touch(TouchPhase::Down, 700.0), from + 10);
        for step in 2..30 {
            let x = 700.0 - step as f32 * 15.0;
            touches.look(touch(TouchPhase::Drag, x), from + step * 10);
        }
        touches.look(touch(TouchPhase::Up, 265.0), from + 300);
    }

    #[test]
    fn a_swipe_during_a_long_frame_is_known_from_its_start() {
        let mut touches = Touches::new();
        // Later than the lower half of the time can tell.
        let start = u64::from(u32::MAX) - 100;
        swipe(&mut touches, start);
        let seen = all(&mut touches, start + 1300);
        let [first, .., last] = &seen[..] else {
            panic!("{seen:?}")
        };
        assert_eq!(first.touch.phase, TouchPhase::Down);
        assert_eq!((first.touch.x, first.at), (700.0, Some(start)));
        assert_eq!((last.touch.phase, last.touch.x), (TouchPhase::Up, 265.0));
        assert!(seen.len() < 15, "{}", seen.len());
    }

    #[test]
    fn four_swipes_during_a_long_frame_are_all_there() {
        let mut touches = Touches::new();
        for n in 0..4 {
            swipe(&mut touches, n * 330);
        }
        let seen = all(&mut touches, 1400);
        let count = |phase| seen.iter().filter(|seen| seen.touch.phase == phase).count();
        assert_eq!((count(TouchPhase::Down), count(TouchPhase::Up)), (4, 4));
        assert_eq!(count(TouchPhase::Cancel), 0);
    }

    #[test]
    fn moves_that_are_taken_at_once_are_all_there() {
        let mut touches = Touches::new();
        touches.look(None, 0);
        touches.look(touch(TouchPhase::Down, 0.0), 10);
        for step in 2..100 {
            touches.look(touch(TouchPhase::Drag, step as f32), step * 10);
            let seen = all(&mut touches, step * 10);
            assert_eq!(seen.last().map(|seen| seen.touch.x), Some(step as f32));
        }
    }

    #[test]
    fn a_finger_that_goes_far_and_comes_back_has_been_there() {
        let mut touches = Touches::new();
        touches.look(None, 0);
        touches.look(touch(TouchPhase::Down, 0.0), 10);
        for step in 1..=20_u16 {
            let x = f32::from(10 - step.abs_diff(10)) * 20.0;
            touches.look(touch(TouchPhase::Drag, x), 10 + u64::from(step) * 10);
        }
        touches.look(touch(TouchPhase::Up, 0.0), 220);
        let seen = all(&mut touches, 300);
        assert!(seen.iter().any(|seen| seen.touch.x >= 160.0), "{seen:?}");
    }

    #[test]
    fn a_finger_that_is_back_at_once_has_been_there_too() {
        // Each time at another moment of the 40 ms that one move is left of.
        for before in 0..5_u64 {
            let mut touches = Touches::new();
            touches.look(None, 0);
            touches.look(touch(TouchPhase::Down, 0.0), 10);
            let mut now = 10;
            for _ in 0..before {
                now += 10;
                touches.look(touch(TouchPhase::Drag, 1.0), now);
            }
            for x in [9.0, 20.0, 11.0, 2.0, 0.0] {
                now += 10;
                touches.look(touch(TouchPhase::Drag, x), now);
            }
            touches.look(touch(TouchPhase::Up, 0.0), now + 10);
            let seen = all(&mut touches, 300);
            assert!(seen.iter().any(|seen| seen.touch.x == 20.0), "{seen:?}");
        }
    }

    #[test]
    fn a_finger_that_trembles_takes_little_more_room() {
        let mut touches = Touches::new();
        touches.look(None, 0);
        touches.look(touch(TouchPhase::Down, 0.0), 10);
        for step in 1..120_u64 {
            let x = [0.0, 3.0, 1.0, 5.0, 2.0, 6.0, 1.0][step as usize % 7];
            touches.look(touch(TouchPhase::Drag, x), 10 + step * 10);
        }
        touches.look(touch(TouchPhase::Up, 1.0), 1300);
        let seen = all(&mut touches, 1400);
        assert_eq!(
            seen.last().map(|seen| seen.touch.phase),
            Some(TouchPhase::Up)
        );
        assert!(seen.len() < 40, "{}", seen.len());
    }

    /// When a finger began that was found after a gap, and then did this, a look each 10 ms.
    fn found(then: &[Option<TouchEvent>]) -> Option<u64> {
        let mut touches = Touches::new();
        touches.look(None, 100);
        touches.look(touch(TouchPhase::Down, 5.0), 200);
        assert_eq!(touches.take(200), None);
        for (look, now) in then.iter().zip((210..).step_by(10)) {
            touches.look(*look, now);
        }
        let seen = all(&mut touches, 300);
        let phases: Vec<_> = seen.iter().map(|seen| seen.touch.phase).collect();
        assert_eq!(phases.first(), Some(&TouchPhase::Down));
        assert_eq!(phases.last(), Some(&TouchPhase::Up));
        seen[0].at
    }

    #[test]
    fn a_finger_found_after_a_gap_that_stays_there_began_there() {
        let up = touch(TouchPhase::Up, 5.0);
        let drag = |x| touch(TouchPhase::Drag, x);
        assert_eq!(found(&[None, None, None, up]), Some(100));
        assert_eq!(
            found(&[drag(6.0), None, drag(8.0), drag(9.0), up]),
            Some(100)
        );
        // It was down for too short to tell, or goes on to somewhere.
        assert_eq!(found(&[None, up]), None);
        assert_eq!(found(&[drag(14.0), drag(28.0), drag(42.0), up]), None);
    }

    #[test]
    fn a_finger_that_is_down_at_the_first_look_began_nobody_knows_where() {
        let mut touches = Touches::new();
        touches.look(touch(TouchPhase::Down, 5.0), 10);
        touches.look(touch(TouchPhase::Up, 5.0), 60);
        touches.look(touch(TouchPhase::Down, 5.0), 100);
        let began: Vec<_> = all(&mut touches, 300).iter().map(|seen| seen.at).collect();
        assert_eq!(began, [None, Some(10), Some(60)]);
    }

    #[test]
    fn looks_are_fewer_during_a_frame_until_a_finger_is_down() {
        let mut touches = Touches::new();
        touches.take(1000);
        assert_eq!(touches.next_look(1010), 10);
        assert_eq!(touches.next_look(1050), 40);
        touches.look(None, 1050);
        touches.look(touch(TouchPhase::Down, 5.0), 1080);
        assert_eq!(touches.next_look(1080), 10);
        touches.look(touch(TouchPhase::Up, 5.0), 1200);
        assert_eq!(touches.next_look(1200), 40);
        // It was found after a gap.
        touches.look(touch(TouchPhase::Down, 5.0), 1300);
        assert_eq!(touches.next_look(1300), 10);
    }

    #[test]
    fn one_without_room_is_cancelled_or_not_there() {
        let mut touches = Touches::new();
        touches.look(None, 0);
        touches.look(touch(TouchPhase::Down, 0.0), 10);
        let mut now = 10;
        for step in 1..400 {
            now = 10 + step * 10;
            touches.look(touch(TouchPhase::Drag, step as f32), now);
        }
        touches.look(touch(TouchPhase::Up, 0.0), now + 10);
        touches.look(touch(TouchPhase::Down, 0.0), now + 20);
        touches.look(touch(TouchPhase::Up, 0.0), now + 30);
        let seen = all(&mut touches, now + 40);
        assert_eq!(seen.len(), MOST);
        let ends = seen
            .iter()
            .filter(|seen| !matches!(seen.touch.phase, TouchPhase::Down | TouchPhase::Drag));
        let ends: Vec<_> = ends.map(|seen| seen.touch.phase).collect();
        assert_eq!(ends, [TouchPhase::Cancel]);
        // There is room again.
        touches.look(touch(TouchPhase::Down, 0.0), now + 50);
        touches.look(touch(TouchPhase::Up, 0.0), now + 60);
        assert_eq!(all(&mut touches, now + 70).len(), 2);
    }
}
