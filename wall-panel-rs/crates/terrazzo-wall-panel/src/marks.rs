//! Shows a tap: what the finger is on is marked at once, and for as long as Home Assistant hasn't
//! answered.
//!
//! A document takes a fifth of a second to draw, and a tap's answer longer than that. So a mark
//! isn't drawn with the document but over it, in the frame that is on the glass already. What was
//! under it is kept, and put back when it goes or before the document draws in that frame again.
use alloc::collections::VecDeque;
use alloc::vec::Vec;

use embedded_graphics::draw_target::DrawTarget;
use embedded_graphics::geometry::{Point, Size};
use embedded_graphics::primitives::Rectangle;
use rc_player::{PanelColor, ReadPixels, Rgb888, TouchEvent};

use crate::overlay::{ACCENT, GROUND, LIGHT, SLOP};
use crate::touchable::{Area, is_in};

/// How long a mark stays at least, in milliseconds, so that a short tap is seen.
const SHOWS: u64 = 150;
/// An answer is there before this, mostly, in milliseconds. Until then a tap looks as the press did.
const SOON: u64 = 400;
/// How long the document isn't drawn for a tap that has no answer, in milliseconds: nothing can be
/// sent or marked meanwhile, and what is drawn is soon out of date.
const WAITS: u64 = 300;
/// How soon a host comes round again meanwhile.
pub(crate) const COMES_ROUND: u32 = 10;
/// And for a finger that stays down on something. Most ask for details before that.
const HELD: u64 = 1000;
/// How long it says that a tap failed.
const FAILS: u64 = 3000;
/// What is no larger than this, in dp, is tinted all over. Anything else gets a ring.
const SMALL: f32 = 72.0;
/// How long a finger is on that before it gets its ring, in milliseconds: swipes begin there too, and
/// most have moved by then. One that lifts before is a tap, and shows at once.
const SWIPES: u64 = 60;
/// A finger that has moved this far by then, in dp, gets none. One that rests moves less.
const MOVES: f32 = 3.0;
/// How thick a ring is, in dp, and how round the corners of something large are.
const RING: f32 = 3.0;
const CORNER: f32 = 12.0;
/// The radius of the sign, in dp.
const SIGN: f32 = 9.0;
/// How much of a tint is white or black, of 255.
const TINT: f32 = 80.0;
const STRONG: f32 = 190.0;
const RED: [u8; 3] = [0xD3, 0x2F, 0x2F];

/// What has become of a tap.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Sign {
    None,
    Sending,
    Failed,
}

/// How an area is marked.
#[derive(Clone, Copy, Debug, PartialEq)]
struct Look {
    area: Area,
    is_pressed: bool,
    sign: Sign,
}

/// The finger that may be tapping.
#[derive(Clone, Copy, Debug)]
struct Finger {
    area: Area,
    start: [f32; 2],
    /// It is where lifting it taps.
    is_on: bool,
    /// Since when it is down, once that is known.
    since: Option<u64>,
    /// What it is on was marked already, so that stays.
    is_again: bool,
    has_moved: bool,
}

impl Finger {
    /// Whether it may yet become a swipe, or already is on its way to one.
    fn may_swipe(&mut self, now: u64) -> bool {
        let since = now.saturating_sub(*self.since.get_or_insert(now));
        !self.is_again && !is_small(self.area) && (self.has_moved || since < SWIPES)
    }
}

#[derive(Debug)]
struct Mark {
    area: Area,
    /// Since when it is on the glass, once it is.
    since: Option<u64>,
    /// How many of its taps have no answer yet.
    waits: usize,
    /// Since when it says that a tap is on its way, once it does.
    sending: Option<u64>,
    /// The last one failed. Since when that is on the glass, once it is.
    failed: Option<Option<u64>>,
}

impl Mark {
    /// Also if the answer came right after that began: one that flashes up says nothing.
    fn says_sending(&self, now: u64) -> bool {
        self.sending
            .is_some_and(|at| now < at.saturating_add(SHOWS))
    }
}

/// A mark that a frame has, and what it hides.
#[derive(Debug)]
struct Painted<C> {
    look: Look,
    /// Parts of rows: where each begins, and its pixels one after the other.
    parts: Vec<(Point, usize)>,
    under: Vec<C>,
}

impl<C: PanelColor> Painted<C> {
    fn new(look: Look) -> Self {
        Self {
            look,
            parts: Vec::new(),
            under: Vec::new(),
        }
    }

    /// Takes it out of the frame.
    fn undo<D: DrawTarget<Color = C>>(self, frame: &mut D) -> Result<(), D::Error> {
        let mut from = 0_usize;
        for (at, count) in self.parts {
            let end = from.saturating_add(count);
            if let Some(row) = self.under.get(from..end) {
                let part = Rectangle::new(at, Size::new(count as u32, 1));
                frame.fill_contiguous(&part, row.iter().copied())?;
            }
            from = end;
        }
        Ok(())
    }
}

/// Takes all of them out of the frame. Where two are on each other, the one on top goes first.
fn undo_all<C: PanelColor, D: DrawTarget<Color = C>>(
    painted: &mut Vec<Painted<C>>,
    frame: &mut D,
) -> Result<(), D::Error> {
    while let Some(last) = painted.pop() {
        last.undo(frame)?;
    }
    Ok(())
}

/// Whether one of these is on another, or may be by a pixel.
fn is_any_on_another(areas: &[Area]) -> bool {
    areas.iter().enumerate().any(|(nth, one)| {
        areas.iter().skip(nth.saturating_add(1)).any(|other| {
            one != other
                && one[0] - 2.0 < other[2]
                && other[0] - 2.0 < one[2]
                && one[1] - 2.0 < other[3]
                && other[1] - 2.0 < one[3]
        })
    })
}

fn is_small([left, top, right, bottom]: Area) -> bool {
    (right - left).max(bottom - top) <= SMALL
}

/// Which of a host's two frames.
#[derive(Clone, Copy, Debug)]
pub(crate) enum Which {
    /// The one on the glass.
    Shown,
    /// The one that was drawn last, or is next.
    Drawn,
}

#[derive(Debug)]
pub(crate) struct Marks<C> {
    finger: Option<Finger>,
    marks: Vec<Mark>,
    /// The taps without an answer, in order, and where each was. `None` if that is gone.
    sent: VecDeque<Option<Area>>,
    /// A finger did something. Since when, once that is known.
    last: Option<Option<u64>>,
    shown: Vec<Painted<C>>,
    drawn: Vec<Painted<C>>,
}

impl<C> Default for Marks<C> {
    fn default() -> Self {
        Self {
            finger: None,
            marks: Vec::new(),
            sent: VecDeque::new(),
            last: None,
            shown: Vec::new(),
            drawn: Vec::new(),
        }
    }
}

impl<C: PanelColor> Marks<C> {
    fn of(&mut self, area: Area) -> Option<&mut Mark> {
        self.marks.iter_mut().find(|mark| mark.area == area)
    }

    /// A finger came down on what a tap does something in.
    pub(crate) fn down(&mut self, area: Area, touch: TouchEvent) {
        self.last = Some(None);
        self.finger = Some(Finger {
            area,
            start: [touch.x, touch.y],
            is_on: true,
            since: None,
            is_again: self.marks.iter().any(|mark| mark.area == area),
            has_moved: false,
        });
        if let Some(mark) = self.of(area) {
            mark.since = None;
            mark.sending = None;
            mark.failed = None;
        } else {
            self.marks.push(Mark {
                area,
                since: None,
                waits: 0,
                sending: None,
                failed: None,
            });
        }
    }

    /// What the finger does shows in what is drawn, so that doesn't wait.
    pub(crate) fn draw_now(&mut self) {
        self.last = None;
    }

    /// It moves, or goes up here: a tap is one only close to where it began, as the player has it.
    pub(crate) fn follow(&mut self, touch: TouchEvent) {
        let Some(finger) = &mut self.finger else {
            return;
        };
        let [x, y] = finger.start;
        let moved = (touch.x - x).abs().max((touch.y - y).abs());
        if moved > SLOP {
            self.drop_finger();
        } else {
            finger.has_moved |= moved > MOVES;
            finger.is_on = is_in(finger.area, touch.x, touch.y);
        }
    }

    /// The finger isn't tapping: its mark goes at once.
    pub(crate) fn drop_finger(&mut self) {
        if let Some(finger) = self.finger.take() {
            self.forget_press(finger.area);
        }
    }

    fn forget_press(&mut self, area: Area) {
        self.marks.retain_mut(|mark| {
            if mark.area == area {
                // No longer than that.
                mark.since = Some(0);
            }
            mark.area != area || mark.waits > 0
        });
    }

    /// It went up. `is_done` if that did something: the mark stays for a moment then.
    pub(crate) fn up(&mut self, is_done: bool) {
        if let Some(finger) = self.finger.take()
            && !(finger.is_on && is_done)
        {
            self.forget_press(finger.area);
        }
    }

    /// A tap waits to be sent, by the finger if that is down on something.
    pub(crate) fn sends(&mut self) {
        if let Some(last) = &mut self.last {
            *last = None;
        }
        let area = self
            .finger
            .filter(|finger| finger.is_on)
            .map(|finger| finger.area);
        if let Some(mark) = area.and_then(|area| self.of(area)) {
            mark.waits = mark.waits.saturating_add(1);
        }
        self.sent.push_back(area);
    }

    /// The oldest one has its answer.
    pub(crate) fn answered(&mut self, is_done: bool) {
        if let Some(area) = self.sent.pop_front().flatten()
            && let Some(mark) = self.of(area)
        {
            mark.waits = mark.waits.saturating_sub(1);
            mark.failed = (!is_done).then_some(None).or(mark.failed);
        }
    }

    /// Another document is there, or none.
    pub(crate) fn clear(&mut self) {
        self.finger = None;
        self.last = None;
        self.marks = Vec::new();
        self.sent.iter_mut().for_each(|area| *area = None);
    }

    /// Whether the frame on the glass has any: it isn't to be copied then.
    pub(crate) fn is_any(&self) -> bool {
        !self.shown.is_empty()
    }

    /// Whether the frame that was drawn last has any.
    pub(crate) fn is_any_drawn(&self) -> bool {
        !self.drawn.is_empty()
    }

    /// Whether the document can wait: a finger is tapping, or has just now. `is_behind` if what its
    /// tap did is yet to come.
    pub(crate) fn can_wait(&mut self, now: u64, is_behind: bool) -> bool {
        let Some(last) = &mut self.last else {
            return false;
        };
        let since = now.saturating_sub(*last.get_or_insert(now));
        let is_seen = |mark: &Mark| {
            let is_short = mark.since.is_none_or(|at| now < at.saturating_add(SHOWS));
            mark.waits > 0 || is_short
        };
        match self.finger {
            Some(_) => since < HELD,
            None => since < WAITS && (is_behind || self.marks.iter().any(is_seen)),
        }
    }

    /// What is to be marked now.
    fn looks(&mut self, now: u64) -> Vec<Look> {
        let may_swipe = (self.finger.as_mut()).is_some_and(|finger| finger.may_swipe(now));
        let finger = self.finger;
        self.marks.retain(|mark| {
            finger.is_some_and(|finger| finger.area == mark.area)
                || mark.waits > 0
                || mark.since.is_none_or(|at| now < at.saturating_add(SHOWS))
                || mark.says_sending(now)
                || mark.failed.is_some_and(|since| {
                    since.is_none_or(|since| now < since.saturating_add(FAILS))
                })
        });
        let looks = self.marks.iter_mut().filter_map(|mark| {
            let on = finger.filter(|finger| finger.area == mark.area);
            let lasts = if mark.waits > 0 { SOON } else { SHOWS };
            let is_pressed = on.map_or_else(
                || mark.since.is_none_or(|at| now < at.saturating_add(lasts)),
                |finger| finger.is_on && !(may_swipe && mark.since.is_none()),
            );
            let has_failed = mark
                .failed
                .as_mut()
                .is_some_and(|since| now < since.get_or_insert(now).saturating_add(FAILS));
            let sign = match () {
                () if has_failed => Sign::Failed,
                () if !is_pressed && (mark.waits > 0 || mark.says_sending(now)) => Sign::Sending,
                () => Sign::None,
            };
            if is_pressed {
                mark.since.get_or_insert(now);
            } else if sign == Sign::Sending {
                mark.sending.get_or_insert(now);
            }
            (is_pressed || sign != Sign::None).then_some(Look {
                area: mark.area,
                is_pressed,
                sign,
            })
        });
        looks.collect()
    }

    /// When they change by themselves, in milliseconds from now.
    pub(crate) fn wait(&self, now: u64) -> Option<u32> {
        let ends = self.marks.iter().flat_map(|mark| {
            let fails = mark.failed.flatten().map(|at| at.saturating_add(FAILS));
            let press = mark.since.map(|at| at.saturating_add(SHOWS));
            let soon = mark.since.map(|at| at.saturating_add(SOON));
            let sending = mark.sending.map(|at| at.saturating_add(SHOWS));
            [press, soon, sending, fails]
        });
        let ring = self.finger.and_then(|finger| finger.since);
        let ring = ring.map(|at| at.saturating_add(SWIPES));
        let next = ends.flatten().chain(ring).filter(|&end| end > now).min()?;
        u32::try_from(next.saturating_sub(now)).ok()
    }

    /// Has a frame show what is marked now, or nothing. True if it is another than before.
    pub(crate) fn paint<D: ReadPixels<Color = C>>(
        &mut self,
        which: Which,
        frame: &mut D,
        scale: f32,
        now: Option<u64>,
    ) -> Result<bool, D::Error> {
        let looks = now.map(|now| self.looks(now)).unwrap_or_default();
        let painted = match which {
            Which::Shown => &mut self.shown,
            Which::Drawn => &mut self.drawn,
        };
        if painted.iter().map(|one| &one.look).eq(&looks) {
            return Ok(false);
        }
        // The frame may be on the glass, where one that goes and comes again flickers.
        let areas = painted.iter().map(|one| one.look.area);
        let areas: Vec<Area> = areas.chain(looks.iter().map(|look| look.area)).collect();
        if is_any_on_another(&areas) {
            undo_all(painted, frame)?;
        }
        let mut before = core::mem::take(painted);
        for look in looks {
            let old = before.iter().position(|one| one.look.area == look.area);
            let old = old.map(|nth| before.swap_remove(nth));
            let new = match old {
                Some(same) if same.look == look => same,
                old => {
                    if let Some(old) = old {
                        old.undo(frame)?;
                    }
                    let mut new = Painted::new(look);
                    paint(&look, scale, &mut new, frame)?;
                    new
                }
            };
            painted.push(new);
        }
        undo_all(&mut before, frame)?;
        Ok(true)
    }

    /// The two frames changed places. Takes the marks out of the one to draw on next.
    pub(crate) fn swapped<D: DrawTarget<Color = C>>(
        &mut self,
        next: &mut D,
    ) -> Result<(), D::Error> {
        core::mem::swap(&mut self.shown, &mut self.drawn);
        undo_all(&mut self.drawn, next)
    }

    /// Takes them out of the frame on the glass, until it is painted again.
    pub(crate) fn lift<D: DrawTarget<Color = C>>(&mut self, shown: &mut D) -> Result<(), D::Error> {
        undo_all(&mut self.shown, shown)
    }

    /// Takes them out of the frame to draw on.
    pub(crate) fn undo<D: DrawTarget<Color = C>>(&mut self, next: &mut D) -> Result<(), D::Error> {
        undo_all(&mut self.drawn, next)
    }
}

/// An area with round corners, in pixels.
#[derive(Clone, Copy)]
struct Shape {
    area: Area,
    corner: f32,
}

impl Shape {
    fn within(self, by: f32) -> Self {
        let [left, top, right, bottom] = self.area;
        Self {
            area: [left + by, top + by, right - by, bottom - by],
            corner: (self.corner - by).max(0.0),
        }
    }

    /// From where to where it is in the row whose middle is at `y`.
    fn row(self, y: f32) -> Option<[f32; 2]> {
        let [left, top, right, bottom] = self.area;
        if y < top || y >= bottom {
            return None;
        }
        let into = (top + self.corner - y).max(y - (bottom - self.corner));
        let by = if into > 0.0 {
            self.corner - root(self.corner * self.corner - into * into)
        } else {
            0.0
        };
        let ends = [left + by, right - by];
        (ends[1] > ends[0]).then_some(ends)
    }
}

/// The square root, to a sixteenth of a pixel. `core` has none for fractions.
fn root(square: f32) -> f32 {
    ((square * 256.0) as u32).isqrt() as f32 / 16.0
}

/// How much of the pixel at `x` is between these, from 0 to 1.
fn covered(x: f32, ends: Option<[f32; 2]>) -> f32 {
    ends.map_or(0.0, |[from, to]| {
        ((x + 1.0).min(to) - x.max(from)).clamp(0.0, 1.0)
    })
}

/// What a dot of this radius covers of the pixel this far from its middle.
fn dot(across: f32, down: f32, radius: f32) -> f32 {
    (radius + 0.5 - root(across * across + down * down)).clamp(0.0, 1.0)
}

fn over<C: PanelColor>(color: [u8; 3], under: C, alpha: f32) -> C {
    let [r, g, b] = color;
    C::from_rgb8(r, g, b).over(under, alpha as u8)
}

/// Lighter if it is dark, and darker if it is light.
fn tinted<C: PanelColor>(under: C, alpha: f32) -> C {
    use embedded_graphics::pixelcolor::RgbColor;
    let color: Rgb888 = under.into();
    let light = [(color.r(), 77_u32), (color.g(), 150), (color.b(), 29)]
        .into_iter()
        .fold(0_u32, |sum, (part, weight)| {
            sum.saturating_add(u32::from(part).saturating_mul(weight))
        });
    let to = if light >= 128 * 256 { 0 } else { 255 };
    over([to; 3], under, alpha)
}

fn paint<C: PanelColor, D: ReadPixels<Color = C>>(
    look: &Look,
    scale: f32,
    painted: &mut Painted<C>,
    frame: &mut D,
) -> Result<(), D::Error> {
    let [left, top, right, bottom] = look.area.map(|side| side * scale);
    let (width, height) = (right - left, bottom - top);
    let is_small = is_small(look.area);
    let corner = if is_small {
        width.min(height)
    } else {
        (2.0 * CORNER * scale).min(height)
    };
    let corner = corner.min(width) / 2.0;
    let outer = Shape {
        area: [left, top, right, bottom],
        corner,
    };
    let inner = outer.within(RING * scale);
    let ring = match look.sign {
        Sign::None => None,
        Sign::Sending => Some(ACCENT),
        Sign::Failed => Some(RED),
    };
    // In the corner at the top right, where the round of something small is.
    let sign = SIGN * scale;
    let gap = (corner * 0.3).max(sign + 1.0);
    let [sign_x, sign_y] = [
        (right - gap).max(left + sign),
        (top + gap).min(bottom - sign),
    ];

    let size = frame.bounding_box().size;
    // The pixels that these sides are in, and the first ones after them.
    let begin = |side: f32, most: u32| side.clamp(0.0, most as f32) as i32;
    let end = |side: f32, most: u32| {
        let at = begin(side, most);
        at.saturating_add(i32::from(side.min(most as f32) > at as f32))
    };
    let mut row: Vec<C> = Vec::new();
    for y in begin(top, size.height)..end(bottom, size.height) {
        let middle = y as f32 + 0.5;
        let (out, hole) = (outer.row(middle), inner.row(middle));
        let has_sign = ring.is_some() && (middle - sign_y).abs() <= sign + 1.0;
        let mut ends = out;
        if has_sign {
            let of_sign = [sign_x - sign - 1.0, sign_x + sign + 1.0];
            ends = Some(ends.map_or(of_sign, |[from, to]| {
                [from.min(of_sign[0]), to.max(of_sign[1])]
            }));
        }
        let Some([from, to]) = ends else { continue };
        // What is inside the ring stays as it is, if there is nothing on it.
        let is_all = has_sign || is_small && look.is_pressed;
        let parts = match hole.filter(|_| !is_all) {
            Some([a, b]) => [[from, a], [b, to]],
            None => [[from, to], [0.0; 2]],
        };
        for [from, to] in parts {
            let first = begin(from, size.width);
            let Ok(count) = usize::try_from(end(to, size.width).saturating_sub(first)) else {
                continue;
            };
            if count == 0
                || painted.under.try_reserve(count).is_err()
                || painted.parts.try_reserve(1).is_err()
            {
                continue;
            }
            row.clear();
            row.resize(count, C::from_rgb8(0, 0, 0));
            let at = Point::new(first, y);
            frame.read_pixels(at, &mut row);
            painted.under.extend_from_slice(&row);
            painted.parts.push((at, count));
            for (x, pixel) in (first..).zip(&mut row) {
                let x = x as f32;
                let all = covered(x, out);
                let edge = all * (1.0 - covered(x, hole));
                if look.is_pressed {
                    let alpha = if is_small { all * TINT } else { edge * STRONG };
                    *pixel = tinted(*pixel, alpha);
                }
                if let Some(color) = ring {
                    *pixel = over(color, *pixel, edge * 255.0);
                }
                if has_sign {
                    let [across, down] = [x + 0.5 - sign_x, middle - sign_y];
                    *pixel = signed(look.sign, *pixel, [across, down], scale);
                }
            }
            let part = Rectangle::new(at, Size::new(count as u32, 1));
            frame.fill_contiguous(&part, row.iter().copied())?;
        }
    }
    Ok(())
}

/// A pixel of the sign, this far from its middle: three dots for a tap on its way, and an
/// exclamation mark for one that failed.
fn signed<C: PanelColor>(sign: Sign, under: C, [across, down]: [f32; 2], scale: f32) -> C {
    let (ground, ink) = match sign {
        Sign::None => return under,
        Sign::Sending => {
            let dots = [-4.5, 0.0, 4.5].map(|at| dot(across - at * scale, down, 1.5 * scale));
            (GROUND, dots.into_iter().fold(0.0, f32::max))
        }
        Sign::Failed => {
            let line = down.clamp(-5.0 * scale, 1.0 * scale);
            let line = dot(across, down - line, 1.2 * scale);
            (RED, line.max(dot(across, down - 4.8 * scale, 1.4 * scale)))
        }
    };
    let under = over(ground, under, dot(across, down, SIGN * scale) * 255.0);
    over(LIGHT, under, ink * 255.0)
}
