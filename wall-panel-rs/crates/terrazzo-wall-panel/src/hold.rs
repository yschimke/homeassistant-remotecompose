//! Tells a finger held on the card from a tap, a drag or a swipe.
use rc_player::{TouchEvent, TouchPhase};

/// How long a finger stays before it is a hold, in milliseconds.
const LONG: u64 = 500;
/// How far a finger strays before it is a drag, in dp.
const SLOP: f32 = 8.0;

/// The finger that may be holding.
#[derive(Clone, Copy, Debug, Default)]
pub(crate) enum Hold {
    /// None is, or it has moved.
    #[default]
    No,
    /// It is down here, since then, or else since the first frame after it came.
    Maybe(TouchEvent, Option<u64>),
    /// It has been a hold, and is still down: the rest of the touch does nothing.
    Done,
}

impl Hold {
    /// Takes the next touch, wherever it is, and when it was if that is known. False when nothing else
    /// is to get it.
    pub(crate) fn follow(&mut self, touch: TouchEvent, at: Option<u64>) -> bool {
        match (touch.phase, *self) {
            (TouchPhase::Down, _) => *self = Self::Maybe(touch, at),
            (TouchPhase::Drag, Self::Done) => return false,
            (TouchPhase::Drag, Self::Maybe(start, _)) => {
                let strayed = (touch.x - start.x).abs().max((touch.y - start.y).abs());
                if strayed > SLOP {
                    *self = Self::No;
                }
            }
            (TouchPhase::Drag, Self::No) => {}
            (_, was) => {
                *self = Self::No;
                return !matches!(was, Self::Done);
            }
        }
        true
    }

    /// Where the finger is held, once, when it has been long enough.
    pub(crate) fn at(&mut self, now: u64) -> Option<TouchEvent> {
        let Self::Maybe(start, since) = *self else {
            return None;
        };
        let since = since.unwrap_or(now);
        *self = Self::Maybe(start, Some(since));
        if now.saturating_sub(since) < LONG {
            return None;
        }
        *self = Self::Done;
        Some(start)
    }

    /// When to look again, in milliseconds. None: there is nothing to wait for.
    pub(crate) fn wait(&self, now: u64) -> Option<u32> {
        let Self::Maybe(_, since) = *self else {
            return None;
        };
        let left = LONG.saturating_sub(now.saturating_sub(since.unwrap_or(now)));
        u32::try_from(left).ok()
    }
}
