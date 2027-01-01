//! The list of card styles that the overlay's button opens, over the whole screen. The panel draws it
//! itself, so it is there with any integration, and when a style's designs are not.
use embedded_graphics::draw_target::DrawTarget;
use rc_player::{Fonts, PanelColor, TouchEvent, TouchPhase};
use terrazzo_wall_client::{RECOMMENDED, STYLES};

use crate::overlay::{
    ACCENT, BAR, BUTTON, FAINT, GROUND, LIGHT, LINE, Pen, SLOP, TEXT, font, write,
};
use crate::touchable::{Area, is_in};

/// How long it shows after the last touch, in milliseconds.
const SHOWS: u64 = 30_000;
/// How far a finger goes to turn the page, in dp.
const SWIPE: f32 = 40.0;
/// How high a name's tile is, in dp, and how far from the next.
const ROW: f32 = 40.0;
const GAP: f32 = 4.0;
/// How far a name is from its tile's edge, in dp.
const INSET: f32 = 10.0;
/// How wide a tile is at least, in dp, for each time the text is larger: the longest name fits.
const WIDE: f32 = 190.0;

/// What a touch on it asks for.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Picked {
    /// Nothing yet.
    Kept,
    /// Draw it again.
    Turned,
    /// Back to the overlay.
    Close,
    /// This style's id.
    Style(&'static str),
}

#[derive(Debug)]
pub(crate) struct Picker {
    /// The screen's width and height in dp.
    size: [f32; 2],
    font_scale: f32,
    page: usize,
    /// Where the finger came down.
    start: Option<TouchEvent>,
    /// Since the first frame after the last touch.
    since: Option<u64>,
}

impl Picker {
    /// Opens it where the style in use is.
    pub(crate) fn new(size: [f32; 2], font_scale: f32, style: &str) -> Self {
        let mut picker = Self {
            size,
            font_scale,
            page: 0,
            start: None,
            since: None,
        };
        let at = STYLES.iter().position(|(id, _)| *id == style);
        let holds = |page: &usize| {
            let (first, end) = picker.range(*page);
            at.is_some_and(|at| (first..end).contains(&at))
        };
        picker.page = (0..picker.pages()).find(holds).unwrap_or(0);
        picker
    }

    /// How many tiles there are across and down.
    fn grid(&self) -> [usize; 2] {
        let [width, height] = self.size;
        let across = (width - GAP) / (WIDE * self.font_scale + GAP);
        let down = (height - BAR - GAP) / (ROW + GAP);
        [across, down].map(|count| (count as usize).max(1))
    }

    fn on_a_page(&self) -> usize {
        let [across, down] = self.grid();
        across.saturating_mul(down)
    }

    /// How many pages have the recommended ones, which share none with the others.
    fn recommended(&self) -> usize {
        RECOMMENDED.div_ceil(self.on_a_page())
    }

    fn pages(&self) -> usize {
        let others = STYLES.len().saturating_sub(RECOMMENDED);
        let others = others.div_ceil(self.on_a_page());
        self.recommended().saturating_add(others)
    }

    /// Which of the styles a page has, from the first to before the last.
    fn range(&self, page: usize) -> (usize, usize) {
        let (count, recommended) = (self.on_a_page(), self.recommended());
        let (from, end) = match page.checked_sub(recommended) {
            None => (page.saturating_mul(count), RECOMMENDED),
            Some(page) => (
                RECOMMENDED.saturating_add(page.saturating_mul(count)),
                STYLES.len(),
            ),
        };
        (from, from.saturating_add(count).min(end))
    }

    /// The page's styles, each with its tile, in dp.
    fn tiles(&self) -> impl Iterator<Item = (&'static str, &'static str, Area)> {
        let [across, _] = self.grid();
        let [width, _] = self.size;
        let wide = (width - GAP) / across as f32;
        let (from, end) = self.range(self.page);
        let styles = STYLES.get(from..end).unwrap_or_default();
        styles.iter().enumerate().map(move |(n, (id, name))| {
            let column = n.checked_rem(across).unwrap_or(0) as f32;
            let row = n.checked_div(across).unwrap_or(0) as f32;
            let (left, top) = (GAP + column * wide, GAP + row * (ROW + GAP));
            (*id, *name, [left, top, left + wide - GAP, top + ROW])
        })
    }

    pub(crate) fn page(&self) -> usize {
        self.page
    }

    fn turn(&mut self, forward: bool) -> Picked {
        let page = if forward {
            self.page.saturating_add(1)
        } else {
            self.page.saturating_sub(1)
        };
        let page = page.min(self.pages().saturating_sub(1));
        if page == self.page {
            return Picked::Kept;
        }
        self.page = page;
        Picked::Turned
    }

    /// Takes the next touch, in dp. A finger does what is under it when it goes up where it came down,
    /// unless it `is_late`: then it can only turn the page.
    pub(crate) fn follow(&mut self, touch: TouchEvent, is_late: bool) -> Picked {
        self.since = None;
        match touch.phase {
            TouchPhase::Down => {
                self.start = Some(touch);
                return Picked::Kept;
            }
            TouchPhase::Drag => return Picked::Kept,
            TouchPhase::Cancel => {
                self.start = None;
                return Picked::Kept;
            }
            TouchPhase::Up => {}
        }
        let Some(start) = self.start.take() else {
            return Picked::Kept;
        };
        let (across, down) = (touch.x - start.x, touch.y - start.y);
        if across.abs() >= SWIPE && across.abs() > down.abs() {
            return self.turn(across < 0.0);
        }
        if is_late || across.abs().max(down.abs()) > SLOP {
            return Picked::Kept;
        }
        let [width, height] = self.size;
        if start.y >= height - BAR {
            return if start.x < BUTTON {
                Picked::Close
            } else if start.x >= width - BUTTON {
                self.turn(true)
            } else if start.x >= width - 2.0 * BUTTON {
                self.turn(false)
            } else {
                Picked::Kept
            };
        }
        let mut tiles = self.tiles();
        let tapped = tiles.find(|(_, _, area)| is_in(*area, start.x, start.y));
        tapped.map_or(Picked::Kept, |(id, _, _)| Picked::Style(id))
    }

    /// Whether nobody has touched it for long enough.
    pub(crate) fn is_over(&mut self, now: u64) -> bool {
        let since = *self.since.get_or_insert(now);
        self.start.is_none() && now.saturating_sub(since) >= SHOWS
    }

    /// When to look again, in milliseconds.
    pub(crate) fn wait(&self, now: u64) -> u32 {
        let since = self.since.unwrap_or(now);
        let left = SHOWS.saturating_sub(now.saturating_sub(since));
        u32::try_from(left).unwrap_or(u32::MAX)
    }

    /// Draws it over the whole screen, with the style in use outlined.
    pub(crate) fn draw<D, F: Fonts>(
        &self,
        style: &str,
        scale: f32,
        target: &mut D,
        fonts: &F,
    ) -> Result<(), D::Error>
    where
        D: DrawTarget<Color: PanelColor>,
    {
        let [width, height] = self.size;
        let area = target.bounding_box();
        target.fill_solid(&area, D::Color::from_rgb8(0, 0, 0))?;
        let font = font(TEXT * scale * self.font_scale);
        let metrics = fonts.metrics(&font);
        let baseline = |middle: f32| middle * scale + (metrics.ascent - metrics.descent) / 2.0;
        for (id, name, tile) in self.tiles() {
            let [left, top, right, bottom] = tile;
            let mut pen = Pen { target, scale };
            if id == style {
                pen.fill(tile, ACCENT)?;
                let inner = [left + LINE, top + LINE, right - LINE, bottom - LINE];
                pen.fill(inner, GROUND)?;
            } else {
                pen.fill(tile, GROUND)?;
            }
            let room = [(left + INSET) * scale, (right - LINE) * scale];
            write(
                name,
                &font,
                room,
                baseline((top + bottom) / 2.0),
                target,
                fonts,
            )?;
        }

        let top = height - BAR;
        let middle = top + BAR / 2.0;
        let mut pen = Pen { target, scale };
        pen.fill([0.0, top, width, height], GROUND)?;
        pen.arrow([BUTTON / 2.0, middle], false, true, LIGHT)?;
        let color = |works: bool| if works { LIGHT } else { FAINT };
        let pages = self.pages();
        let number = self.page.saturating_add(1);
        pen.arrow(
            [width - 1.5 * BUTTON, middle],
            false,
            false,
            color(number > 1),
        )?;
        pen.arrow(
            [width - 0.5 * BUTTON, middle],
            true,
            false,
            color(number < pages),
        )?;
        let title = if self.page < self.recommended() {
            "Recommended"
        } else {
            "More styles"
        };
        let position = alloc::format!("{number} of {pages}");
        let wide: f32 = position.chars().map(|c| fonts.advance(&font, c)).sum();
        let right = (width - 2.0 * BUTTON - 8.0) * scale;
        let room = [right - wide, right + 1.0];
        write(&position, &font, room, baseline(middle), target, fonts)?;
        let room = [BUTTON * scale, right - wide - 12.0 * scale];
        write(title, &font, room, baseline(middle), target, fonts)
    }
}

#[cfg(test)]
mod tests {
    use alloc::vec::Vec;

    use rc_device::MonoFonts;

    use super::*;
    use crate::PanelFonts;

    /// The panel's own size: 800 by 480 pixels at a scale of 1.5, with text at 4/3.
    const LARGE: ([f32; 2], f32) = ([800.0 / 1.5, 480.0 / 1.5], 1.333_33);
    const SIZES: [([f32; 2], f32); 4] = [
        LARGE,
        ([800.0, 480.0], 1.0),
        ([800.0 / 1.5, 480.0 / 1.5], 1.0),
        ([400.0, 240.0], 1.0),
    ];

    fn pages(size: [f32; 2], font_scale: f32) -> Vec<Picker> {
        let count = Picker::new(size, font_scale, "").pages();
        let on = |page| Picker {
            page,
            ..Picker::new(size, font_scale, "")
        };
        (0..count).map(on).collect()
    }

    #[test]
    fn every_style_is_on_one_page_in_order() {
        for (size, font_scale) in SIZES {
            let pages = pages(size, font_scale);
            let shown: Vec<_> = pages.iter().flat_map(Picker::tiles).collect();
            let shown: Vec<_> = shown.iter().map(|(id, name, _)| (*id, *name)).collect();
            assert_eq!(shown, STYLES, "{size:?}");
        }
        assert_eq!(pages(LARGE.0, LARGE.1).len(), 3);
    }

    #[test]
    fn every_name_fits_its_tile_and_every_tile_the_screen() {
        for (size, font_scale) in SIZES {
            let scale = 800.0 / size[0];
            let fonts = PanelFonts::for_scale(MonoFonts, scale, font_scale);
            let font = font(TEXT * scale * font_scale);
            let metrics = fonts.metrics(&font);
            for picker in pages(size, font_scale) {
                for (_, name, [left, top, right, bottom]) in picker.tiles() {
                    let wide: f32 = name.chars().map(|c| fonts.advance(&font, c)).sum();
                    let room = (right - left - INSET - LINE) * scale;
                    assert!(wide <= room, "{name} at {size:?}: {wide} in {room}");
                    assert!(metrics.ascent + metrics.descent <= (bottom - top) * scale);
                    assert!(left >= 0.0 && right <= size[0]);
                    assert!(top >= 0.0 && bottom <= size[1] - BAR);
                }
            }
        }
    }

    #[test]
    fn it_opens_where_the_style_in_use_is() {
        let page = |style| Picker::new(LARGE.0, LARGE.1, style).page;
        assert_eq!(page("lcd"), 0);
        assert_eq!(page("expressive"), 1);
        assert_eq!(page("rugged"), 2);
        assert_eq!(page("steampunk"), 0);
    }
}
