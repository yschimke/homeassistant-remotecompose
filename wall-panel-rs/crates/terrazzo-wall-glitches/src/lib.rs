//! Finds what annoys on a screen, from the pictures on its glass: for a debug build, not for a wall.
//!
//! [`Watch::frame`] takes each picture, and [`Watch::take`] says what was wrong, a moment later, since
//! some of it is only known by what comes next. [`What`] lists what is looked for.
//!
//! It knows only pixels and touches, nothing of the design, so it guesses:
//!
//! - Something that changes several times in a row is an animation, and nothing in it counts as a jump,
//!   a flicker or a gap. So a real one beside a spinner isn't seen.
//! - What changes right after a touch is what the touch asked for.
//! - Rows are found again only higher or lower, not further left or right, and only if they have enough
//!   in them that is nowhere else on the screen.
//!
//! It can't see what never gets to the picture, such as rows that the display itself shows out of
//! step, nor what is wrong all the time, such as letters that are cut off.
#![no_std]
extern crate alloc;

use alloc::string::String;
use alloc::vec::Vec;
use core::fmt;

/// The screen is looked at in this many strips from left to right.
const STRIPS: usize = 8;
/// A cell, the least that is told apart for what changes in place, is a strip wide and this many rows
/// high.
const CELL_ROWS: usize = 16;
/// Changes closer together than this belong to each other.
const TOGETHER_MS: u64 = 400;
/// More changes than that are an animation.
const ANIMATION: u32 = 3;
/// A change that is undone in this time is a flicker.
const FLICKER_MS: u64 = 700;
/// How many rows of a strip have to be found again elsewhere.
const MOVED_ROWS: usize = 8;
/// Less far is an animation that settles, or a line of text that is centered anew.
const MOVED_BY: i32 = 4;
/// For how long a change is a touch's doing.
const TOUCHED_MS: u64 = 1000;
/// Smaller gaps are where something passed by.
const BLANK_CELLS: usize = 8;
/// A page should be as it stays from its first picture on. This is how long that is watched.
const LATE_MS: u64 = 3000;
/// How much of it may still change, in percent: a value may be new by chance.
const LATE_PERCENT: usize = 3;
/// A touch that shows later feels slow.
const SLOW_MS: u64 = 400;
/// What changes later than this isn't its answer.
const ANSWER_MS: u64 = 3000;
/// A finger may wait for that long before it counts.
const STUCK_MS: u64 = 400;
/// How many are kept until they are taken, at most.
const MOST: usize = 16;

/// What was wrong.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum What {
    /// Rows that were on the screen are higher (less than 0) or lower, on a page nobody turned.
    Moved {
        /// By so many pixels.
        by: i32,
        /// They went back after so many milliseconds, if they did at once.
        back_after: Option<u64>,
    },
    /// Something changed and was the same again so many milliseconds later.
    Flickered(u64),
    /// There was nothing in its place for so many milliseconds.
    Blank(u64),
    /// So much of a page changed after it was there.
    Late {
        /// How long after its first picture.
        ms: u64,
        /// How much of the screen.
        percent: usize,
    },
    /// So many milliseconds went by from the end of a touch to the first change or mark.
    Slow(u64),
    /// A finger came down or went up while the panel did one thing for so many milliseconds.
    Stuck(u64),
}

/// A part of the screen, in pixels.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Area {
    /// From the left.
    pub x: usize,
    /// From the top.
    pub y: usize,
    /// Its width.
    pub width: usize,
    /// Its height.
    pub height: usize,
}

/// Something that annoys.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Glitch {
    /// When the picture that began it was there.
    pub at_ms: u64,
    /// The page's name.
    pub page: String,
    /// What it was.
    pub what: What,
    /// Where. `None`: the whole screen.
    pub area: Option<Area>,
}

impl fmt::Display for Glitch {
    fn fmt(&self, to: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self.what {
            What::Moved { by, back_after } => {
                let way = if by < 0 { "up" } else { "down" };
                write!(to, "moved {} px {way}", by.unsigned_abs())?;
                if let Some(ms) = back_after {
                    write!(to, ", and back after {ms} ms")?;
                }
            }
            What::Flickered(ms) => write!(to, "flickered for {ms} ms")?,
            What::Blank(ms) => write!(to, "blank for {ms} ms")?,
            What::Late { ms, percent } => {
                write!(to, "{percent}% came {ms} ms after the rest of the page")?;
            }
            What::Slow(ms) => write!(to, "a touch showed after {ms} ms")?,
            What::Stuck(ms) => write!(to, "a finger waited while it did one thing for {ms} ms")?,
        }
        if let Some(Area {
            x,
            y,
            width,
            height,
        }) = self.area
        {
            write!(to, ", at {x},{y} {width}x{height}")?;
        }
        write!(to, ", on {}, at {} ms", self.page, self.at_ms)
    }
}

/// A picture on the glass.
#[derive(Clone, Copy, Debug)]
pub struct Picture<'a> {
    /// Since when it is there, in milliseconds.
    pub at_ms: u64,
    /// The page's name, for what is said of it.
    pub page: &'a str,
    /// Another number for each page that somebody turned to. Within one, things should stay where they
    /// are, also if the page gets another name.
    pub turn: u32,
    /// There are marks in it, over what the page shows, of what is touched.
    pub is_marked: bool,
    /// The screen's rows, one after the other.
    pub pixels: &'a [u16],
}

/// A strip of one row: a hash of its pixels, whose lowest bit says that they are all the same.
type Line = u32;

/// What is known of one cell.
#[derive(Clone, Copy, Default)]
struct Cell {
    now: u32,
    is_flat: bool,
    /// What was there before the last change, and when that was.
    before: u32,
    was_flat: bool,
    changed_at: u64,
}

/// Watches a screen. It keeps hashes, about 20 KB for 800 by 480 pixels, and takes as much again for a
/// moment.
pub struct Watch {
    width: usize,
    /// Of the last picture, [`STRIPS`] for each row.
    lines: Vec<Line>,
    cells: Vec<Cell>,
    page: String,
    turn: Option<u32>,
    page_at: u64,
    /// Something of this page came late, or can't any more.
    is_settled: bool,
    changed_at: u64,
    /// Changes in a row.
    streak: u32,
    touched_at: Option<u64>,
    /// When a finger last came down.
    pressed_at: Option<u64>,
    /// When the glass last showed what is touched.
    marked_at: Option<u64>,
    /// The last picture had marks, and since when that is so or not.
    has_marks: bool,
    marks_at: u64,
    is_down: bool,
    /// How often a finger came down that no change has answered yet.
    presses: u32,
    /// The end of a touch that hasn't shown yet.
    waiting: Option<u64>,
    /// When the panel last did one thing for long, and for how long.
    stuck: Option<(u64, u64)>,
    /// Only glitches if this isn't an animation.
    maybe: Vec<Glitch>,
    found: Vec<Glitch>,
}

impl Watch {
    /// For a screen that is so many pixels wide.
    pub fn new(width: usize) -> Self {
        Self {
            width: width.max(1),
            lines: Vec::new(),
            cells: Vec::new(),
            page: String::new(),
            turn: None,
            page_at: 0,
            is_settled: true,
            changed_at: 0,
            streak: 0,
            touched_at: None,
            pressed_at: None,
            marked_at: None,
            has_marks: false,
            marks_at: 0,
            is_down: false,
            presses: 0,
            waiting: None,
            stuck: None,
            maybe: Vec::new(),
            found: Vec::new(),
        }
    }

    /// A finger came down, moved or went up.
    pub fn touched(&mut self, at_ms: u64, is_down: bool) {
        if is_down != self.is_down
            && let Some((from, ms)) = self.stuck
            && at_ms >= from
            && at_ms.saturating_sub(from) <= ms
        {
            self.stuck = None;
            self.find(from, What::Stuck(ms), None);
        }
        if is_down && !self.is_down {
            self.waiting = None;
            self.pressed_at = Some(at_ms);
            self.presses = self.presses.saturating_add(1);
        } else if !is_down && self.is_down {
            // What changed while it was down was its answer.
            let is_answered = self
                .touched_at
                .is_some_and(|at| self.changed_at >= at || self.marked_at >= Some(at));
            self.waiting = (!is_answered).then_some(at_ms);
        }
        if !is_down || !self.is_down {
            self.touched_at = Some(at_ms);
        }
        self.is_down = is_down;
    }

    /// A mark on what is touched came or went. It is over what the page shows, and answers a touch before
    /// anything in that changes.
    pub fn marked(&mut self, at_ms: u64) {
        self.marked_at = Some(at_ms);
        self.answer(at_ms);
    }

    /// From `at_ms` on, the panel did one thing for so long, and looked for no finger. To be called before
    /// it hears of those that came meanwhile.
    pub fn busy(&mut self, at_ms: u64, ms: u64) {
        if ms > STUCK_MS {
            self.stuck = Some((at_ms, ms));
        }
    }

    /// What was wrong, as far as it is known by now. To be called now and then, also when nothing
    /// changes.
    pub fn take(&mut self, now_ms: u64) -> Vec<Glitch> {
        if now_ms.saturating_sub(self.changed_at) >= TOGETHER_MS {
            self.end_streak();
        }
        core::mem::take(&mut self.found)
    }

    /// Takes the next picture.
    pub fn frame(&mut self, picture: Picture<'_>) {
        let Picture {
            at_ms,
            page,
            turn,
            is_marked,
            pixels,
        } = picture;
        if self.has_marks != is_marked {
            self.has_marks = is_marked;
            self.marks_at = at_ms;
        }
        let lines = lines(pixels, self.width);
        let is_first = self.lines.len() != lines.len();
        let is_turned = is_first || self.turn != Some(turn);
        if self.page != page {
            self.page = page.into();
        }
        if !is_first && self.lines == lines {
            if is_turned {
                // The page that was left is still on the glass.
                self.end_streak();
            }
            return;
        }
        if at_ms.saturating_sub(self.changed_at) >= TOGETHER_MS {
            self.end_streak();
        }
        self.answer(at_ms);

        // Each change answers one press. One that did nothing isn't waited for.
        let is_recent = self
            .touched_at
            .is_some_and(|at| at_ms.saturating_sub(at) <= TOUCHED_MS);
        let is_pressed = is_recent && self.presses > 0;
        self.presses = if is_recent {
            self.presses.saturating_sub(1)
        } else {
            0
        };

        let before = core::mem::replace(&mut self.lines, lines);
        if is_turned {
            self.end_streak();
            self.turn = Some(turn);
            self.page_at = at_ms;
            // At the start, everything is late.
            self.is_settled = is_first;
            self.cells = cells(&self.lines).map(Cell::new).collect();
        } else {
            self.streak = self.streak.saturating_add(1);
            self.compare(&before, at_ms, is_pressed);
        }
        self.changed_at = at_ms;
    }

    /// Something shows, which a touch may have waited for.
    fn answer(&mut self, at_ms: u64) {
        if let Some(ms) = self.waiting.take().map(|at| at_ms.saturating_sub(at))
            && ms > SLOW_MS
            && ms <= ANSWER_MS
        {
            self.find(at_ms, What::Slow(ms), None);
        }
    }

    /// Looks for what is wrong with a change within a page. `is_pressed`: a press asked for it.
    fn compare(&mut self, before: &[Line], at_ms: u64, is_pressed: bool) {
        let is_asked = self.is_down
            || self
                .touched_at
                .is_some_and(|at| at_ms.saturating_sub(at) <= TOUCHED_MS);
        let moved = moved(before, &self.lines).filter(|_| !is_asked);

        let (mut changed, mut back, mut filled) =
            (Cells::default(), Cells::default(), Cells::default());
        let (mut back_ms, mut filled_ms) = (0, 0);
        let touched_at = self.touched_at;
        for (at, (cell, (now, is_flat))) in
            self.cells.iter_mut().zip(cells(&self.lines)).enumerate()
        {
            if cell.now == now {
                continue;
            }
            changed.add(at);
            let last = *cell;
            *cell = Cell {
                now,
                is_flat,
                before: last.now,
                was_flat: last.is_flat,
                changed_at: at_ms,
            };
            let ms = at_ms.saturating_sub(last.changed_at);
            // With a touch in between, both may be what it asked for. If marks came or went, one may be that.
            if last.changed_at == 0
                || ms > FLICKER_MS
                || is_pressed
                || self.marks_at >= last.changed_at
                || touched_at.is_some_and(|at| at >= last.changed_at)
            {
                continue;
            }
            if last.is_flat && !is_flat && !last.was_flat {
                filled.add(at);
                filled_ms = ms.max(filled_ms);
            } else if last.before == now {
                back.add(at);
                back_ms = ms.max(back_ms);
            }
        }

        let percent = percent(changed.count, self.cells.len());
        let ms = at_ms.saturating_sub(self.page_at);
        let is_mostly_back = back.count.saturating_mul(2) >= changed.count;
        // Not since the finger that turned to it went up, which may be after the page is there.
        let is_late = !self.is_settled && !is_asked_since(self.pressed_at, self.page_at);
        if let Some((by, area)) = moved {
            // All else that changed did so for this.
            let what = What::Moved {
                by,
                back_after: None,
            };
            self.maybe(at_ms, what, self.in_pixels(area));
        } else if filled.count >= BLANK_CELLS {
            let begun = at_ms.saturating_sub(filled_ms);
            self.maybe(begun, What::Blank(filled_ms), self.in_pixels(filled.area()));
        } else if is_late && ms <= LATE_MS && percent >= LATE_PERCENT && !is_mostly_back {
            self.is_settled = true;
            let area = self.in_pixels(changed.area());
            self.find(at_ms, What::Late { ms, percent }, Some(area));
        } else if back.count > 0 {
            let begun = at_ms.saturating_sub(back_ms);
            self.maybe(begun, What::Flickered(back_ms), self.in_pixels(back.area()));
        }
    }

    fn maybe(&mut self, at_ms: u64, what: What, area: Area) {
        let page = self.page.clone();
        if self.maybe.len() < MOST {
            self.maybe.push(Glitch {
                at_ms,
                page,
                what,
                area: Some(area),
            });
        }
    }

    fn find(&mut self, at_ms: u64, what: What, area: Option<Area>) {
        if self.found.len() < MOST {
            self.found.push(Glitch {
                at_ms,
                page: self.page.clone(),
                what,
                area,
            });
        }
    }

    /// What changed has come to rest.
    fn end_streak(&mut self) {
        let is_animation = core::mem::take(&mut self.streak) > ANIMATION;
        let maybe = core::mem::take(&mut self.maybe);
        if is_animation {
            return;
        }
        for glitch in maybe {
            if let What::Moved { by, .. } = glitch.what
                && let Some(Glitch {
                    at_ms,
                    what:
                        What::Moved {
                            by: there,
                            back_after,
                        },
                    ..
                }) = self.found.last_mut()
                && back_after.is_none()
                && there.saturating_add(by) == 0
            {
                let ms = glitch.at_ms.saturating_sub(*at_ms);
                if ms <= TOGETHER_MS.saturating_mul(ANIMATION.into()) {
                    *back_after = Some(ms);
                    continue;
                }
            }
            if self.found.len() < MOST {
                self.found.push(glitch);
            }
        }
    }

    /// An area in strips and rows.
    fn in_pixels(&self, area: Area) -> Area {
        let strip = self.width.div_ceil(STRIPS);
        let x = area.x.saturating_mul(strip);
        let width = area.width.saturating_mul(strip);
        Area {
            x,
            width: width.min(self.width.saturating_sub(x)),
            ..area
        }
    }
}

impl Cell {
    fn new((now, is_flat): (u32, bool)) -> Self {
        Self {
            now,
            is_flat,
            ..Self::default()
        }
    }
}

fn is_asked_since(pressed_at: Option<u64>, page_at: u64) -> bool {
    pressed_at.is_some_and(|at| at > page_at)
}

fn percent(part: usize, all: usize) -> usize {
    part.saturating_mul(100).checked_div(all).unwrap_or(0)
}

/// Some cells, and where they are.
#[derive(Default)]
struct Cells {
    count: usize,
    left: usize,
    top: usize,
    right: usize,
    bottom: usize,
}

impl Cells {
    fn add(&mut self, at: usize) {
        let (x, y) = (at % STRIPS, at / STRIPS);
        if self.count == 0 {
            (self.left, self.top) = (x, y);
        }
        self.count = self.count.saturating_add(1);
        self.left = self.left.min(x);
        self.top = self.top.min(y);
        self.right = self.right.max(x.saturating_add(1));
        self.bottom = self.bottom.max(y.saturating_add(1));
    }

    /// In strips and rows.
    fn area(&self) -> Area {
        Area {
            x: self.left,
            y: self.top.saturating_mul(CELL_ROWS),
            width: self.right.saturating_sub(self.left),
            height: self
                .bottom
                .saturating_sub(self.top)
                .saturating_mul(CELL_ROWS),
        }
    }
}

/// The screen's strips, each row's from left to right.
fn lines(pixels: &[u16], width: usize) -> Vec<Line> {
    let strip = width.div_ceil(STRIPS);
    let mut lines = Vec::new();
    let rows = pixels.len().checked_div(width).unwrap_or(0);
    lines.reserve_exact(rows.saturating_mul(STRIPS));
    for row in pixels.chunks_exact(width) {
        let before = lines.len();
        lines.extend(row.chunks(strip).map(line));
        // A screen that is narrower than it has strips.
        lines.resize(before.saturating_add(STRIPS), 1);
    }
    lines
}

/// Two pixels at a time, as this reads all of a screen from slow memory.
fn line(pixels: &[u16]) -> Line {
    let first = pixels.first().copied().unwrap_or(0);
    let both = u32::from(first) << 16 | u32::from(first);
    let (pairs, rest) = pixels.as_chunks::<2>();
    let (mut hash, mut differs) = (0, 0);
    for [left, right] in pairs {
        let pair = u32::from(*left) << 16 | u32::from(*right);
        differs |= pair ^ both;
        hash = mix(hash, pair);
    }
    for pixel in rest {
        differs |= u32::from(*pixel ^ first);
        hash = mix(hash, u32::from(*pixel));
    }
    // The highest bits of a product depend on all of it, the lowest one hardly.
    let hash = hash ^ hash >> 15;
    if differs == 0 { hash | 1 } else { hash & !1 }
}

fn mix(hash: u32, with: u32) -> u32 {
    (hash.rotate_left(5) ^ with).wrapping_mul(0x9E37_79B1)
}

fn is_flat(line: Line) -> bool {
    line & 1 == 1
}

/// The cells of a screen: a hash of each, and whether it is all one colour.
fn cells(lines: &[Line]) -> impl Iterator<Item = (u32, bool)> + '_ {
    lines
        .chunks(CELL_ROWS.saturating_mul(STRIPS))
        .flat_map(|rows| {
            (0..STRIPS).map(move |strip| {
                let column = rows.iter().skip(strip).step_by(STRIPS);
                let first = rows.get(strip).copied().unwrap_or(1);
                let is_flat = is_flat(first) && column.clone().all(|line| *line == first);
                (column.fold(0, |hash, line| mix(hash, *line)), is_flat)
            })
        })
}

/// By how much most of what moved did, and where it is now, in strips and rows.
fn moved(before: &[Line], now: &[Line]) -> Option<(i32, Area)> {
    /// The rows of a strip that are so far from where they were.
    struct Group {
        by: i32,
        strip: usize,
        count: usize,
        first: usize,
        last: usize,
    }
    let mut groups: Vec<Group> = Vec::new();
    let mut known: Vec<(Line, usize)> = Vec::new();
    for strip in 0..STRIPS {
        let old = || before.iter().skip(strip).step_by(STRIPS).copied();
        let new = || now.iter().skip(strip).step_by(STRIPS).copied();
        // What is still where it was hasn't moved, even if the same is now elsewhere too.
        known.clear();
        known.extend(
            old()
                .zip(new())
                .enumerate()
                .filter(|(_, (old, _))| !is_flat(*old))
                .map(|(row, (old, new))| (old, if old == new { usize::MAX } else { row })),
        );
        known.sort_unstable();
        let begun = groups.len();
        for (row, (_, line)) in old().zip(new()).enumerate().filter(|(_, (a, b))| a != b) {
            let at = known.partition_point(|(known, _)| *known < line);
            // Once only: two lines that look the same, such as a card's sides, don't say which went where.
            let mut same = known
                .iter()
                .skip(at)
                .take_while(|(known, _)| *known == line);
            let (Some((_, from)), None) = (same.next(), same.next()) else {
                continue;
            };
            let (Ok(from), Ok(to)) = (i32::try_from(*from), i32::try_from(row)) else {
                continue;
            };
            let by = to.saturating_sub(from);
            let mut ours = groups.iter_mut().skip(begun);
            if let Some(group) = ours.find(|group| group.by == by) {
                group.count = group.count.saturating_add(1);
                group.last = row;
            } else {
                groups.push(Group {
                    by,
                    strip,
                    count: 1,
                    first: row,
                    last: row,
                });
            }
        }
    }
    groups.retain(|group| {
        group.count >= MOVED_ROWS && group.by.unsigned_abs() >= MOVED_BY.unsigned_abs()
    });
    let total = |by: i32| -> usize {
        let of = groups.iter().filter(|group| group.by == by);
        of.map(|group| group.count).sum()
    };
    let by = groups
        .iter()
        .map(|group| group.by)
        .max_by_key(|by| total(*by))?;
    // Two that changed places, such as a light that goes on as the one below goes off.
    if swapped(before, now, by).saturating_mul(2) >= total(by) {
        return None;
    }
    let most = || groups.iter().filter(|group| group.by == by);
    let (x, right) = (
        most().map(|group| group.strip).min()?,
        most().map(|group| group.strip).max()?,
    );
    let (y, bottom) = (
        most().map(|group| group.first).min()?,
        most().map(|group| group.last).max()?,
    );
    let area = Area {
        x,
        y,
        width: right.saturating_sub(x).saturating_add(1),
        height: bottom.saturating_sub(y).saturating_add(1),
    };
    Some((by, area))
}

/// How many different lines went the other way, as far. Here one may be anywhere else too.
fn swapped(before: &[Line], now: &[Line], by: i32) -> usize {
    let Ok(far) = usize::try_from(by.unsigned_abs()) else {
        return 0;
    };
    let far = far.saturating_mul(STRIPS);
    let (there, from) = if by < 0 { (far, 0) } else { (0, far) };
    let mut lines: Vec<Line> = (now.iter().zip(before).skip(there))
        .zip(before.iter().skip(from))
        .filter(|((now, before), from)| now != before && now == from && !is_flat(**now))
        .map(|((now, _), _)| *now)
        .collect();
    lines.sort_unstable();
    lines.dedup();
    lines.len()
}
