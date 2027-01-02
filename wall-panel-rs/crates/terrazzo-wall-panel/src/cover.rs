//! What the panel itself has on top of a document: the bar, its arrows and outlines, and the status
//! line. Each is a patch, and what it hides is kept. So it comes and goes without the document, which
//! may take a second to draw: on a host with two frames right on the glass, as a mark does.
use alloc::string::String;
use alloc::vec::Vec;

use embedded_graphics::Pixel;
use embedded_graphics::draw_target::DrawTarget;
use embedded_graphics::geometry::{Dimensions, Point, Size};
use embedded_graphics::primitives::{PointsIter as _, Rectangle};
use rc_player::{Fonts, PanelColor, ReadPixels};

use crate::overlay::{ACCENT, Bar, draw_arrow, draw_bar};
use crate::write_line;

/// What a patch shows.
#[derive(Clone, Debug, PartialEq)]
pub(crate) enum Look {
    /// The bar, and whether it stays.
    Bar(Bar, bool),
    Line(String),
    Arrow {
        is_right: bool,
    },
    /// A side of an outline.
    Edge,
}

#[derive(Clone, Debug, PartialEq)]
pub(crate) struct Patch {
    /// In pixels, inside the screen.
    pub(crate) area: Rectangle,
    pub(crate) look: Look,
}

/// A patch that a frame has, and what it hides, row by row. That is empty if there was no memory for
/// it: the patch isn't there then.
#[derive(Debug)]
pub(crate) struct Painted<C> {
    patch: Patch,
    under: Vec<C>,
    /// It is below the document, and hides nothing.
    is_apart: bool,
}

impl<C: PanelColor> Painted<C> {
    /// Whether it was drawn.
    fn is_there(&self) -> bool {
        self.is_apart || !self.under.is_empty()
    }

    fn undo<D: DrawTarget<Color = C>>(&self, frame: &mut D) -> Result<(), D::Error> {
        if self.under.is_empty() {
            return Ok(());
        }
        frame.fill_contiguous(&self.patch.area, self.under.iter().copied())
    }

    /// Has it be below the document or on it, as it is. False if there is no memory for that.
    fn set_apart(&mut self, is_apart: bool) -> bool {
        if self.is_apart && !is_apart {
            let black = C::from_rgb8(0, 0, 0);
            let Some(under) = filled(self.patch.area.size, black) else {
                return false;
            };
            self.under = under;
        } else if is_apart {
            self.under = Vec::new();
        }
        self.is_apart = is_apart;
        true
    }

    /// The same for one that isn't to come back. Below the document it is black.
    fn remove<D: DrawTarget<Color = C>>(&self, frame: &mut D) -> Result<(), D::Error> {
        if self.is_apart {
            return frame.fill_solid(&self.patch.area, C::from_rgb8(0, 0, 0));
        }
        self.undo(frame)
    }
}

/// What a frame holds that is about to be drawn on.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Holds {
    /// What was drawn on it last: the host has no other, or it was drawn ahead.
    Own,
    /// The same as the glass.
    Glass,
    /// The frame before that, with some rows of the glass maybe.
    Older,
    /// Nothing of use.
    Nothing,
}

/// How to write, in pixels for each dp, and how much larger text is.
pub(crate) type Scales = [f32; 2];

#[derive(Debug)]
pub(crate) struct Cover<C> {
    shown: Vec<Painted<C>>,
    pub(crate) drawn: Vec<Painted<C>>,
    /// What has gone from the glass since the frames changed places. The other frame may have been
    /// made the same before, and have it still.
    gone: Vec<Painted<C>>,
    /// The bar below the document has changed on the glass since then: nobody knows which one the other
    /// frame has.
    is_apart_new: bool,
    /// The host has two frames.
    pub(crate) is_two: bool,
}

impl<C> Default for Cover<C> {
    fn default() -> Self {
        Self::of(Vec::new())
    }
}

impl<C> Cover<C> {
    /// For a frame that has these.
    pub(crate) fn of(drawn: Vec<Painted<C>>) -> Self {
        Self {
            shown: Vec::new(),
            drawn,
            gone: Vec::new(),
            is_apart_new: false,
            is_two: false,
        }
    }
}

impl<C: PanelColor> Cover<C> {
    /// Takes all out of the frame to draw on, but for what is below the document.
    pub(crate) fn lift<D: DrawTarget<Color = C>>(
        &mut self,
        frame: &mut D,
        holds: Holds,
    ) -> Result<(), D::Error> {
        if holds == Holds::Nothing {
            self.drawn.clear();
            return Ok(());
        }
        for painted in self.drawn.iter().rev() {
            painted.undo(frame)?;
        }
        self.drawn.retain(|painted| painted.is_apart);
        if holds == Holds::Own {
            return Ok(());
        }
        // Newer than what the frame has, so what it lacks is drawn over that.
        for painted in self.gone.iter().chain(self.shown.iter().rev()) {
            painted.undo(frame)?;
        }
        if self.is_apart_new {
            self.drawn.clear();
            return Ok(());
        }
        let shown = &self.shown;
        let on_glass = |patch: &Patch| {
            let is_it = |painted: &Painted<C>| painted.is_apart && painted.patch == *patch;
            shown.iter().any(is_it)
        };
        if holds == Holds::Older {
            self.drawn.retain(|painted| on_glass(&painted.patch));
            return Ok(());
        }
        let apart = shown.iter().filter(|painted| painted.is_apart);
        self.drawn = apart
            .map(|painted| Painted {
                patch: painted.patch.clone(),
                under: Vec::new(),
                is_apart: true,
            })
            .collect();
        Ok(())
    }

    /// The frame to draw on was drawn on below the document too.
    pub(crate) fn forget_apart(&mut self) {
        self.drawn.retain(|painted| !painted.is_apart);
    }

    /// The frame to draw on is another one.
    pub(crate) fn forget_drawn(&mut self) {
        self.drawn.clear();
    }

    /// Whether the glass has these.
    pub(crate) fn is_shown(&self, wanted: &[Patch]) -> bool {
        is_same(&self.shown, wanted)
    }

    /// The two frames changed places. Takes what is on the document out of the one to draw on next.
    pub(crate) fn swapped<D: DrawTarget<Color = C>>(
        &mut self,
        next: &mut D,
    ) -> Result<(), D::Error> {
        self.is_two = true;
        self.gone = Vec::new();
        self.is_apart_new = false;
        core::mem::swap(&mut self.shown, &mut self.drawn);
        self.lift(next, Holds::Own)
    }

    /// Has the frame on the glass show these, each in one go. `document` is how high that is.
    pub(crate) fn paint_shown<D: ReadPixels<Color = C>, F: Fonts>(
        &mut self,
        wanted: Vec<Patch>,
        document: u32,
        scales: Scales,
        frame: &mut D,
        fonts: &F,
    ) -> Result<bool, D::Error> {
        let apart = |painted: &[Painted<C>]| {
            let apart = painted.iter().find(|painted| painted.is_apart);
            apart.map(|painted| painted.patch.clone())
        };
        let before = apart(&self.shown);
        let gone = Some(&mut self.gone);
        let pen = (scales, true);
        let done = change(&mut self.shown, gone, wanted, document, pen, frame, fonts)?;
        self.is_apart_new |= apart(&self.shown) != before;
        Ok(done)
    }

    /// The same for the one that is drawn. That may be on the glass too, if it `is_seen`.
    pub(crate) fn paint_drawn<D: ReadPixels<Color = C>, F: Fonts>(
        &mut self,
        wanted: Vec<Patch>,
        document: u32,
        (scales, is_seen): (Scales, bool),
        frame: &mut D,
        fonts: &F,
    ) -> Result<bool, D::Error> {
        let pen = (scales, is_seen);
        change(&mut self.drawn, None, wanted, document, pen, frame, fonts)
    }
}

fn is_same<C>(painted: &[Painted<C>], wanted: &[Patch]) -> bool {
    painted.iter().map(|painted| &painted.patch).eq(wanted)
}

/// Takes what isn't wanted out of a frame, and puts in what is. What stays isn't touched, also where
/// something below it changes: on the glass, it would flicker. True if anything changed.
fn change<C: PanelColor, D: ReadPixels<Color = C>, F: Fonts>(
    painted: &mut Vec<Painted<C>>,
    mut gone: Option<&mut Vec<Painted<C>>>,
    wanted: Vec<Patch>,
    document: u32,
    (scales, in_one_go): (Scales, bool),
    frame: &mut D,
    fonts: &F,
) -> Result<bool, D::Error> {
    if is_same(painted, &wanted) {
        return Ok(false);
    }
    let is_apart = |patch: &Patch| match patch.look {
        Look::Bar(_, stays) => stays && patch.area.top_left.y >= document as i32,
        _ => false,
    };
    // What isn't to be there any more goes before anything new comes.
    let mut left = wanted.iter();
    let mut nth = 0_usize;
    while let Some(old) = painted.get_mut(nth) {
        let mut rest = left.clone();
        let same = rest.find(|patch| patch.area == old.patch.area);
        if same.is_some_and(|patch| old.set_apart(is_apart(patch))) {
            left = rest;
            nth = nth.saturating_add(1);
            continue;
        }
        let old = painted.remove(nth);
        let above = painted.get_mut(nth..).unwrap_or_default();
        old.remove(&mut Below { frame, above })?;
        // One that came and went before hid the same. The last one counts: what was on top of it, and went
        // before it, may have hidden it.
        if let Some(gone) = &mut gone {
            gone.retain(|one| one.patch.area != old.patch.area);
            gone.push(old);
        }
    }
    for (nth, patch) in wanted.into_iter().enumerate() {
        let is_there = |old: &&mut Painted<C>| old.patch.area == patch.area;
        if let Some(old) = painted.get_mut(nth).filter(is_there) {
            if old.patch == patch {
                continue;
            }
            old.patch = patch.clone();
        } else {
            let above = painted.get_mut(nth..).unwrap_or_default();
            let is_apart = is_apart(&patch);
            let under = if is_apart {
                Vec::new()
            } else {
                read(patch.area, &Below { frame, above })
            };
            let new = Painted {
                patch: patch.clone(),
                under,
                is_apart,
            };
            painted.insert(nth.min(painted.len()), new);
        }
        let Some((new, above)) = painted
            .get_mut(nth..)
            .and_then(|from| from.split_first_mut())
        else {
            continue;
        };
        if new.is_there() {
            let mut below = Below { frame, above };
            paint(&patch, scales, in_one_go, &mut below, fonts)?;
        }
    }
    Ok(true)
}

/// A frame as it is below these: where one of them is, the pixels are in what that hides.
struct Below<'a, D, C> {
    frame: &'a mut D,
    above: &'a mut [Painted<C>],
}

impl<D: DrawTarget<Color = C>, C: PanelColor> Below<'_, D, C> {
    /// Whether one of them is there.
    fn is_hidden(&self, area: &Rectangle) -> bool {
        let is_on = |painted: &Painted<C>| {
            painted.is_there() && !painted.patch.area.intersection(area).is_zero_sized()
        };
        self.above.iter().any(is_on)
    }

    fn set(&mut self, at: Point, color: C) -> Result<(), D::Error> {
        let mut above = self.above.iter_mut();
        match above.find(|one| one.is_there() && one.patch.area.contains(at)) {
            Some(one) => {
                let nth = place(&one.patch.area, at);
                if let Some(pixel) = nth.and_then(|nth| one.under.get_mut(nth)) {
                    *pixel = color;
                }
                Ok(())
            }
            None => self.frame.draw_iter([Pixel(at, color)]),
        }
    }
}

impl<D: Dimensions, C> Dimensions for Below<'_, D, C> {
    fn bounding_box(&self) -> Rectangle {
        self.frame.bounding_box()
    }
}

impl<D: DrawTarget<Color = C>, C: PanelColor> DrawTarget for Below<'_, D, C> {
    type Color = C;
    type Error = D::Error;

    fn draw_iter<I>(&mut self, pixels: I) -> Result<(), Self::Error>
    where
        I: IntoIterator<Item = Pixel<C>>,
    {
        if self.above.is_empty() {
            return self.frame.draw_iter(pixels);
        }
        pixels
            .into_iter()
            .try_for_each(|Pixel(at, color)| self.set(at, color))
    }

    fn fill_contiguous<I>(&mut self, area: &Rectangle, colors: I) -> Result<(), Self::Error>
    where
        I: IntoIterator<Item = C>,
    {
        if !self.is_hidden(area) {
            return self.frame.fill_contiguous(area, colors);
        }
        let pixels = area.points().zip(colors);
        self.draw_iter(pixels.map(|(at, color)| Pixel(at, color)))
    }

    fn fill_solid(&mut self, area: &Rectangle, color: C) -> Result<(), Self::Error> {
        if !self.is_hidden(area) {
            return self.frame.fill_solid(area, color);
        }
        self.fill_contiguous(area, core::iter::repeat(color))
    }
}

impl<D: ReadPixels<Color = C>, C: PanelColor> ReadPixels for Below<'_, D, C> {
    fn read_pixels(&self, at: Point, into: &mut [C]) {
        self.frame.read_pixels(at, into);
        for one in self.above.iter().rev() {
            for (x, pixel) in (at.x..).zip(&mut *into) {
                let nth = place(&one.patch.area, Point::new(x, at.y));
                if let Some(&under) = nth.and_then(|nth| one.under.get(nth)) {
                    *pixel = under;
                }
            }
        }
    }
}

/// Which pixel of an area this is, row by row, if it is in there.
fn place(area: &Rectangle, at: Point) -> Option<usize> {
    let x = usize::try_from(at.x.checked_sub(area.top_left.x)?).ok()?;
    let y = usize::try_from(at.y.checked_sub(area.top_left.y)?).ok()?;
    let width = area.size.width as usize;
    (x < width).then_some(y.checked_mul(width)?.checked_add(x)?)
}

/// As many pixels as that has, if there is memory for them.
fn filled<C: PanelColor>(Size { width, height }: Size, color: C) -> Option<Vec<C>> {
    let count = (width as usize).checked_mul(height as usize)?;
    let mut pixels = Vec::new();
    pixels.try_reserve_exact(count).ok()?;
    pixels.resize(count, color);
    Some(pixels)
}

/// The pixels there, or none if there is no memory for them.
fn read<C: PanelColor, D: ReadPixels<Color = C>>(area: Rectangle, frame: &D) -> Vec<C> {
    let mut pixels = filled(area.size, C::from_rgb8(0, 0, 0)).unwrap_or_default();
    let width = (area.size.width as usize).max(1);
    for (y, row) in (area.top_left.y..).zip(pixels.chunks_exact_mut(width)) {
        frame.read_pixels(Point::new(area.top_left.x, y), row);
    }
    pixels
}

fn paint<C: PanelColor, D: DrawTarget<Color = C>, F: Fonts>(
    patch: &Patch,
    scales: Scales,
    in_one_go: bool,
    frame: &mut D,
    fonts: &F,
) -> Result<(), D::Error> {
    let [r, g, b] = ACCENT;
    if patch.look == Look::Edge {
        return frame.fill_solid(&patch.area, C::from_rgb8(r, g, b));
    }
    if in_one_go && let Some(mut sheet) = Sheet::new(patch.area, frame.bounding_box()) {
        let Ok(()) = draw(patch, scales, &mut sheet, fonts);
        return frame.fill_contiguous(&patch.area, sheet.pixels);
    }
    draw(patch, scales, frame, fonts)
}

fn draw<D: DrawTarget<Color: PanelColor>, F: Fonts>(
    patch: &Patch,
    scales: Scales,
    target: &mut D,
    fonts: &F,
) -> Result<(), D::Error> {
    match &patch.look {
        Look::Bar(bar, stays) => draw_bar(bar, *stays, scales, target, fonts),
        Look::Line(line) => write_line(line, patch.area, scales, target, fonts),
        Look::Arrow { is_right } => draw_arrow(patch.area, *is_right, scales[0], target),
        Look::Edge => Ok(()),
    }
}

/// A part of the screen that is drawn elsewhere first, as what is drawn on the glass would flicker.
struct Sheet<C> {
    area: Rectangle,
    screen: Rectangle,
    pixels: Vec<C>,
}

impl<C: PanelColor> Sheet<C> {
    fn new(area: Rectangle, screen: Rectangle) -> Option<Self> {
        let pixels = filled(area.size, C::from_rgb8(0, 0, 0))?;
        Some(Self {
            area,
            screen,
            pixels,
        })
    }
}

impl<C> Dimensions for Sheet<C> {
    fn bounding_box(&self) -> Rectangle {
        self.screen
    }
}

impl<C: PanelColor> DrawTarget for Sheet<C> {
    type Color = C;
    type Error = core::convert::Infallible;

    fn draw_iter<I>(&mut self, pixels: I) -> Result<(), Self::Error>
    where
        I: IntoIterator<Item = Pixel<C>>,
    {
        for Pixel(at, color) in pixels {
            if let Some(pixel) = place(&self.area, at).and_then(|nth| self.pixels.get_mut(nth)) {
                *pixel = color;
            }
        }
        Ok(())
    }

    fn fill_solid(&mut self, area: &Rectangle, color: C) -> Result<(), Self::Error> {
        let area = area.intersection(&self.area);
        let width = area.size.width as usize;
        for y in area.rows() {
            let from = place(&self.area, Point::new(area.top_left.x, y));
            let row = from.and_then(|from| self.pixels.get_mut(from..from.saturating_add(width)));
            if let Some(row) = row {
                row.fill(color);
            }
        }
        Ok(())
    }
}
