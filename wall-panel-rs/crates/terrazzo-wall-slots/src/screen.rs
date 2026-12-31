//! Whether a screen that has to be sent its picture all the time still gets it.
//!
//! One that doesn't shows something old, or nothing, while the rest of the firmware is fine. So a
//! build on trial isn't good before its screen has been for a while, and one whose screen stays away
//! has to end.

/// How long the screen may be gone before only a restart is left.
pub const GONE_MS: u64 = 10_000;
/// How long it has to be there without a break before a build is good.
pub const STEADY_MS: u64 = 3 * 60 * 1000;

/// What a look at the screen finds.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Seen {
    /// As it was the last time.
    Same,
    /// It has just stopped.
    Stopped,
    /// It is back, after so many milliseconds.
    Back(u64),
    /// It has been gone for [`GONE_MS`].
    Gone,
}

/// Follows a screen by how many pictures it was sent. Times are in milliseconds, by any clock.
#[derive(Clone, Copy, Debug)]
pub struct Screen {
    /// The last look that found pictures.
    shown_at: u64,
    /// Since when it has been there without a break.
    since: u64,
    is_stopped: bool,
    /// How often it has stopped.
    pub stops: u32,
}

impl Screen {
    /// A screen that has just been turned on.
    #[must_use]
    pub fn new(now: u64) -> Self {
        Self {
            shown_at: now,
            since: now,
            is_stopped: false,
            stops: 0,
        }
    }

    /// Notes how many pictures it was sent since the last look. Looks have to be so far apart that
    /// there is one each time.
    pub fn look(&mut self, pictures: u32, now: u64) -> Seen {
        let gone = now.saturating_sub(self.shown_at);
        if pictures > 0 {
            self.shown_at = now;
            if !self.is_stopped {
                return Seen::Same;
            }
            self.is_stopped = false;
            self.since = now;
            return Seen::Back(gone);
        }
        if gone >= GONE_MS {
            return Seen::Gone;
        }
        if self.is_stopped {
            return Seen::Same;
        }
        self.is_stopped = true;
        self.stops = self.stops.saturating_add(1);
        Seen::Stopped
    }

    /// It is sent pictures now.
    #[must_use]
    pub fn is_on(&self) -> bool {
        !self.is_stopped
    }

    /// It has been there without a break for [`STEADY_MS`].
    #[must_use]
    pub fn is_steady(&self, now: u64) -> bool {
        self.is_on() && now.saturating_sub(self.since) >= STEADY_MS
    }
}
