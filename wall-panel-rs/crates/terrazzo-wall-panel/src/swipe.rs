//! Tells a swipe across the screen from a touch on the card.
use rc_player::{TouchEvent, TouchPhase};

/// How near the edge a swipe starts that begins on something to drag, in dp.
const EDGE: f32 = 24.0;
/// How far it goes before the screen turns.
const FAR: f32 = 60.0;
/// How far a finger strays before it is a drag of something on the card.
const SLOP: f32 = 8.0;
/// A finger that has come back this far from where it was furthest doesn't want the other screen.
const BACK: f32 = 24.0;
/// How long the screens take to settle once the finger is up, in milliseconds, and how much longer if
/// they have all of the way to go.
const SETTLES: f32 = 100.0;
const ALL_THE_WAY: f32 = 200.0;
/// After this long in one place, in milliseconds, it isn't a finger, or nobody cares: the screen goes back.
const RESTS: u64 = 5000;

/// What to do about a touch.
#[derive(Debug, PartialEq)]
pub(crate) enum Touched {
    /// Nothing yet, or nothing more.
    Kept,
    /// The card gets it, after the start of it that was kept back.
    Card(Option<TouchEvent>),
    /// Go to the next screen, or the one before.
    Page {
        /// To the next.
        forward: bool,
    },
    /// The screens move with it, or have begun to settle. See [`Swipe::slide`].
    Slides,
}

/// Two screens that move with the finger.
#[derive(Clone, Copy, Debug)]
pub(crate) struct Sliding {
    /// Where the finger came down, and is now.
    start: f32,
    x: f32,
    /// How far it has been from there, on the side it is on now.
    furthest: f32,
    /// Since when it is there, once that was asked for.
    since: Option<u64>,
    /// Whether the screen on the left is there to be shown, and the one on the right.
    is_there: [bool; 2],
}

impl Sliding {
    fn new(start: f32, is_there: [bool; 2]) -> Self {
        Self {
            start,
            x: start,
            furthest: 0.0,
            since: None,
            is_there,
        }
    }

    fn follow(&mut self, x: f32) {
        if (x < self.start) != (self.x < self.start) {
            self.furthest = 0.0;
        }
        if x.to_bits() != self.x.to_bits() {
            self.since = None;
        }
        self.x = x;
        self.furthest = self.furthest.max((x - self.start).abs());
    }

    fn is_there(&self, forward: bool) -> bool {
        let [left, right] = self.is_there;
        if forward { right } else { left }
    }

    /// Which screen is beside the one on the glass. One of them is there: on the side of another, that
    /// one stays, with nothing of it to be seen.
    fn is_forward(&self) -> bool {
        let forward = self.x < self.start;
        forward == self.is_there(forward)
    }

    /// How far the screens are from their place. It starts from nothing, though the finger has gone a
    /// bit by then.
    fn far(&self) -> f32 {
        if self.is_there(self.x < self.start) {
            ((self.x - self.start).abs() - SLOP).max(0.0)
        } else {
            0.0
        }
    }

    /// What is left to do without the finger. It turns the page if it `may`.
    fn let_go(&self, may: bool) -> Settling {
        let across = (self.x - self.start).abs();
        let from = self.far();
        Settling {
            forward: self.is_forward(),
            from,
            turns: may && from > 0.0 && across >= FAR && across >= self.furthest - BACK,
            since: None,
        }
    }
}

/// Two screens on their way to where they stay.
#[derive(Clone, Copy, Debug)]
pub(crate) struct Settling {
    forward: bool,
    from: f32,
    /// To the other screen, not back.
    turns: bool,
    /// Since when, once it has been asked for.
    since: Option<u64>,
}

/// Where the screens are while one takes the other's place.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) enum Place {
    /// Apart from where they belong by this much, in dp, with the next one in the room that leaves, or
    /// the one before.
    Aside { forward: bool, far: f32 },
    /// Turn the page now.
    Turned { forward: bool },
    /// As if nothing had been.
    Still,
}

/// The finger that may be swiping.
#[derive(Debug, Default)]
pub(crate) enum Swipe {
    /// None is.
    #[default]
    No,
    /// It came down here. The card doesn't know of it.
    Maybe {
        start: TouchEvent,
        /// It has been too far from there for a tap, wherever it is now.
        has_strayed: bool,
    },
    /// It has turned the page, and is still down.
    Done,
    /// It moves the screens.
    Sliding(Sliding),
    /// It did.
    Settling(Settling),
}

impl Swipe {
    /// Takes the next touch on a screen this wide. `is_dragging` says whether the card has something
    /// to drag where a finger comes down: a swipe then starts only at the edge. `is_there` says which
    /// screens can move with the finger: the one before, and the next. To another, the page turns as soon
    /// as the finger has gone far enough.
    pub(crate) fn follow(
        &mut self,
        touch: TouchEvent,
        width: f32,
        is_dragging: impl FnOnce() -> bool,
        is_there: [bool; 2],
    ) -> Touched {
        if touch.phase == TouchPhase::Down {
            let at_edge = touch.x < EDGE || touch.x >= width - EDGE;
            let can_swipe = at_edge || !is_dragging();
            *self = if can_swipe {
                Self::Maybe {
                    start: touch,
                    has_strayed: false,
                }
            } else {
                Self::No
            };
            return if can_swipe {
                Touched::Kept
            } else {
                Touched::Card(None)
            };
        }
        let is_up = touch.phase != TouchPhase::Drag;
        if let Self::Maybe { start, has_strayed } = self {
            let start = *start;
            let across = (touch.x - start.x).abs();
            *has_strayed |= across.max((touch.y - start.y).abs()) > SLOP;
            let [left, right] = is_there;
            let can_slide = if touch.x < start.x { right } else { left };
            if can_slide && across > SLOP && across > (touch.y - start.y).abs() {
                *self = Self::Sliding(Sliding::new(start.x, is_there));
            }
        }
        match self {
            Self::No => Touched::Card(None),
            Self::Settling(_) => Touched::Kept,
            Self::Sliding(sliding) => {
                sliding.follow(touch.x);
                if is_up {
                    let settling = sliding.let_go(touch.phase == TouchPhase::Up);
                    *self = Self::Settling(settling);
                }
                Touched::Slides
            }
            Self::Done => {
                if is_up {
                    *self = Self::No;
                }
                Touched::Kept
            }
            &mut Self::Maybe { start, has_strayed } => {
                let across = (touch.x - start.x).abs();
                let down = (touch.y - start.y).abs();
                if across >= FAR && across > down {
                    *self = if is_up { Self::No } else { Self::Done };
                    Touched::Page {
                        forward: touch.x < start.x,
                    }
                } else if is_up && has_strayed {
                    // It may be back where it began, where the card would take it for a tap.
                    *self = Self::No;
                    Touched::Kept
                } else if is_up || (down > SLOP && down > across) {
                    *self = Self::No;
                    Touched::Card(Some(start))
                } else {
                    Touched::Kept
                }
            }
        }
    }

    /// Stops waiting for a swipe. What it kept from the card, if anything.
    pub(crate) fn give_up(&mut self) -> Option<TouchEvent> {
        match core::mem::take(self) {
            Self::Maybe { start, .. } => Some(start),
            Self::No | Self::Done | Self::Sliding(_) | Self::Settling(_) => None,
        }
    }

    /// Where the screens are at this time, in milliseconds, on a screen this wide.
    pub(crate) fn slide(&mut self, now: u64, width: f32) -> Place {
        if let Self::Sliding(sliding) = self {
            let since = *sliding.since.get_or_insert(now);
            if now.saturating_sub(since) < RESTS {
                return Place::Aside {
                    forward: sliding.is_forward(),
                    far: sliding.far(),
                };
            }
            *self = Self::Settling(sliding.let_go(false));
        }
        let Self::Settling(settling) = self else {
            return Place::Still;
        };
        let Settling { forward, from, .. } = *settling;
        let to = if settling.turns { width } else { 0.0 };
        let since = *settling.since.get_or_insert(now);
        let takes = SETTLES + ALL_THE_WAY * (to - from).abs() / width;
        let left = 1.0 - now.saturating_sub(since) as f32 / takes;
        if left <= 0.0 {
            return self.settle();
        }
        // Slower and slower.
        let far = to + (from - to) * left * left * left;
        Place::Aside { forward, far }
    }

    /// Has the screens where they stay at once, if the finger is up.
    pub(crate) fn settle(&mut self) -> Place {
        let Self::Settling(Settling { forward, turns, .. }) = *self else {
            return Place::Still;
        };
        *self = Self::No;
        if turns {
            Place::Turned { forward }
        } else {
            Place::Still
        }
    }

    /// What was on the screen has gone, and doesn't move any more.
    pub(crate) fn stop(&mut self) {
        match self {
            Self::Sliding(_) => *self = Self::Done,
            Self::Settling(_) => *self = Self::No,
            Self::No | Self::Maybe { .. } | Self::Done => {}
        }
    }
}
