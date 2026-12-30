//! Tells a swipe in from the screen's edge from a touch on the card.
use rc_player::{TouchEvent, TouchPhase};

/// How near the edge a swipe starts, in dp.
const EDGE: f32 = 24.0;
/// How far it goes before the screen turns.
const FAR: f32 = 60.0;
/// How far a finger strays before it is a drag of something on the card.
const SLOP: f32 = 8.0;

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
}

/// The finger that may be swiping.
#[derive(Debug, Default)]
pub(crate) enum Swipe {
    /// None is.
    #[default]
    No,
    /// It came down here at an edge. The card doesn't know of it.
    Maybe(TouchEvent),
    /// It has turned the page, and is still down.
    Done,
}

impl Swipe {
    /// Takes the next touch on a screen this wide.
    pub(crate) fn follow(&mut self, touch: TouchEvent, width: f32) -> Touched {
        if touch.phase == TouchPhase::Down {
            let at_edge = touch.x < EDGE || touch.x >= width - EDGE;
            *self = if at_edge {
                Self::Maybe(touch)
            } else {
                Self::No
            };
            return if at_edge {
                Touched::Kept
            } else {
                Touched::Card(None)
            };
        }
        let is_up = touch.phase != TouchPhase::Drag;
        match *self {
            Self::No => Touched::Card(None),
            Self::Done => {
                if is_up {
                    *self = Self::No;
                }
                Touched::Kept
            }
            Self::Maybe(start) => {
                let forward = start.x >= EDGE;
                let across = if forward {
                    start.x - touch.x
                } else {
                    touch.x - start.x
                };
                let down = (touch.y - start.y).abs();
                if across >= FAR && across > down {
                    *self = if is_up { Self::No } else { Self::Done };
                    Touched::Page { forward }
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
            Self::Maybe(start) => Some(start),
            Self::No | Self::Done => None,
        }
    }
}
