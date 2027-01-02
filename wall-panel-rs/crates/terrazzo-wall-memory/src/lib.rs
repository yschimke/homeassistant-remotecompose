//! Who gets the internal memory of a wall panel's chip, which is small and fast, and who gets PSRAM,
//! which is large and slow.
//!
//! The radio can do with internal memory only. Without enough of it, the panel never joins Wi-Fi, or
//! loses it. So nothing that grows with a home may take what the radio needs, whatever its size and
//! whichever core works on it, from the first moment on.
#![no_std]

/// What drawing and the home leave to the radio, and to what runs beside it, on top of what they have
/// when the radio is up. On a panel they have taken 18 KB of it at their busiest. Packets that wait
/// are at most 14 KB of that: see `queues` in the board's `wifi.rs`. Drawing soon fills whatever is
/// above this, but hardly gains from it: with 16 KB less, a frame took 1 to 2% longer at most in the
/// simulator.
pub const RESERVE: usize = 48 * 1024;
/// More than any lock or queue of the radio's takes while it starts.
const LARGE_AT_FIRST: usize = 8 * 1024;
/// The same, once it's up.
pub const LARGE: usize = 4 * 1024;

/// Who asks for memory.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Asker {
    /// The radio, and what else runs beside it. Its locks may be in there, for which PSRAM may not
    /// be fit.
    System,
    /// What is kept of a home: its layout, values and designs, and the requests for them. That can
    /// be any size, in any number of pieces.
    Home,
    /// What draws. It is faster in internal memory, so it gets what the radio won't miss.
    Drawing,
}

/// How things are with internal memory.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Internal {
    /// The bytes of it that are free.
    pub free: usize,
    /// The radio has what it starts with.
    pub is_radio_up: bool,
}

impl Internal {
    /// Whether to look for `size` bytes in PSRAM first.
    pub fn is_for_psram(self, asker: Asker, size: usize) -> bool {
        match asker {
            Asker::System if self.is_radio_up => size > LARGE,
            Asker::System => size >= LARGE_AT_FIRST,
            Asker::Home => true,
            Asker::Drawing => !self.can_spare(size),
        }
    }

    /// Whether `size` bytes may come from internal memory when PSRAM has no room for them. If not,
    /// there is no memory: one screen less is better than a panel nobody can reach.
    pub fn may_help_out(self, asker: Asker, size: usize) -> bool {
        asker == Asker::System || self.can_spare(size)
    }

    fn can_spare(self, size: usize) -> bool {
        self.is_radio_up && self.free > size.saturating_add(RESERVE)
    }
}
