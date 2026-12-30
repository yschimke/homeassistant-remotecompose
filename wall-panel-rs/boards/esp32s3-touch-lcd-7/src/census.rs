//! What internal memory is in use for, by the size of the pieces, and how that was when the least
//! was free. The heap calls this for each piece, also those the radio's driver takes, so the sizes
//! tell who has them: a thread's stack, a packet, a table.
use alloc::string::String;
use core::cell::{Cell, RefCell};
use core::fmt::Write as _;

use embassy_sync::blocking_mutex::Mutex;
use embassy_sync::blocking_mutex::raw::CriticalSectionRawMutex;
use esp_hal::system::Cpu;
use esp_hal::time::Instant;

use portable_atomic::{AtomicBool, Ordering::Relaxed};

use crate::memory;

/// Pieces from this size on are counted by their size, and smaller ones together.
const SMALL: usize = 512;
/// How many sizes there is room for. The rest counts as small.
const SIZES: usize = 40;
/// The chip's own memory, as the processor's data sees it.
const INTERNAL: core::ops::Range<usize> = 0x3fc8_8000..0x3fd0_0000;

/// Nothing but the radio's start should take more than this at once from internal memory, on the core
/// that has to leave it to the radio.
const LARGE: usize = terrazzo_wall_memory::LARGE;
/// Whether the pieces are only taken to see which fit, and given back at once.
static IS_PROBING: AtomicBool = AtomicBool::new(false);

/// How many pieces there are of a size.
#[derive(Clone, Copy)]
struct Pieces {
    size: usize,
    count: usize,
}

#[derive(Clone, Copy)]
struct Census {
    /// Of those that aren't small. A count of 0 leaves room for another size.
    pieces: [Pieces; SIZES],
    /// The bytes in all others.
    small: usize,
}

/// The moment when the least was free.
#[derive(Clone, Copy)]
pub(crate) struct Low {
    pub(crate) free: usize,
    /// The panel's clock.
    pub(crate) at_ms: u64,
    /// The piece that was taken then, and on which core.
    pub(crate) size: usize,
    pub(crate) is_first_core: bool,
    census: Census,
}

const EMPTY: Census = Census {
    pieces: [Pieces { size: 0, count: 0 }; SIZES],
    small: 0,
};

/// The largest piece that the first core took since the radio is up: its size, and when.
static LARGEST: Mutex<CriticalSectionRawMutex, Cell<(usize, u64)>> = Mutex::new(Cell::new((0, 0)));

static NOW: Mutex<CriticalSectionRawMutex, RefCell<(Census, Low)>> = Mutex::new(RefCell::new((
    EMPTY,
    Low {
        free: usize::MAX,
        at_ms: 0,
        size: 0,
        is_first_core: true,
        census: EMPTY,
    },
)));

impl Census {
    fn of(&self, size: usize) -> usize {
        let same = self.pieces.iter().find(|p| p.count > 0 && p.size == size);
        same.map_or(0, |p| p.count)
    }

    fn add(&mut self, size: usize) {
        if size >= SMALL {
            let same = |p: &&mut Pieces| p.count > 0 && p.size == size;
            if let Some(same) = self.pieces.iter_mut().find(same) {
                same.count = same.count.saturating_add(1);
                return;
            }
            if let Some(empty) = self.pieces.iter_mut().find(|p| p.count == 0) {
                *empty = Pieces { size, count: 1 };
                return;
            }
        }
        self.small = self.small.saturating_add(size);
    }

    fn remove(&mut self, size: usize) {
        let same = |p: &&mut Pieces| p.count > 0 && p.size == size;
        match self.pieces.iter_mut().find(same) {
            Some(same) => same.count = same.count.saturating_sub(1),
            None => self.small = self.small.saturating_sub(size),
        }
    }
}

/// Leaves out what `work` takes and gives back. Nothing else may ask for memory meanwhile.
pub(crate) fn without<T>(work: impl FnOnce() -> T) -> T {
    IS_PROBING.store(true, Relaxed);
    let result = work();
    IS_PROBING.store(false, Relaxed);
    result
}

/// The largest piece of more than 4 KB that the first core took of internal memory since the radio
/// is up, and when.
pub(crate) fn largest() -> Option<(usize, u64)> {
    let largest = LARGEST.lock(Cell::get);
    (largest.0 > 0).then_some(largest)
}

/// Counts a piece, wherever it is. Address 0: there was no memory for it.
pub(crate) fn taken(place: usize, size: usize) {
    if !INTERNAL.contains(&place) || IS_PROBING.load(Relaxed) {
        return;
    }
    let free = memory::free();
    let is_first_core = Cpu::current() == Cpu::ProCpu;
    let at_ms = Instant::now().duration_since_epoch().as_millis();
    if size > LARGE && is_first_core && memory::is_shared() {
        LARGEST.lock(|cell| {
            if size > cell.get().0 {
                cell.set((size, at_ms));
            }
        });
    }
    NOW.lock(|cell| {
        let (now, low) = &mut *cell.borrow_mut();
        now.add(size);
        if free < low.free {
            *low = Low {
                free,
                at_ms,
                size,
                is_first_core,
                census: *now,
            };
        }
    });
}

pub(crate) fn given_back(place: usize, size: usize) {
    if INTERNAL.contains(&place) && !IS_PROBING.load(Relaxed) {
        NOW.lock(|cell| cell.borrow_mut().0.remove(size));
    }
}

pub(crate) fn low() -> Low {
    NOW.lock(|cell| cell.borrow().1)
}

impl Low {
    /// What was in use then, as `<count>x<bytes>`, the largest pieces first.
    pub(crate) fn in_use(&self) -> String {
        list(&self.census, |_| 0, 0)
    }

    /// What of that has been given back since.
    pub(crate) fn given_back(&self) -> String {
        let now = NOW.lock(|cell| cell.borrow().0);
        list(&self.census, |size| now.of(size), now.small)
    }
}

/// The pieces in `census`, but for those that are still there.
fn list(census: &Census, still: impl Fn(usize) -> usize, still_small: usize) -> String {
    let mut pieces = census.pieces;
    pieces.sort_unstable_by_key(|p| core::cmp::Reverse(p.size));
    let mut text = String::new();
    for Pieces { size, count } in pieces {
        let count = count.saturating_sub(still(size));
        if count > 0 {
            let _ = write!(text, "{count}x{size} ");
        }
    }
    let small = census.small.saturating_sub(still_small);
    let _ = write!(text, "and {small} in small ones");
    text
}
