//! The list that a button of the overlay opens, over the whole screen: the card styles, or the
//! dashboards. The panel draws it itself, so it is there with any integration, and when what was picked
//! can't be fetched.
use alloc::string::String;
use alloc::vec::Vec;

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
#[derive(Clone, Debug, PartialEq, Eq)]
pub(crate) enum Picked {
    /// Nothing yet.
    Kept,
    /// Draw it again.
    Turned,
    /// Back to the overlay.
    Close,
    /// This style's id.
    Style(&'static str),
    /// This dashboard's `url_path`.
    Dashboard(String),
}

/// What there is to pick from.
#[derive(Clone, Debug, PartialEq, Eq)]
pub(crate) enum List {
    Styles,
    /// Each one's `url_path` and title.
    Dashboards(Vec<(String, String)>),
}

impl List {
    fn len(&self) -> usize {
        match self {
            Self::Styles => STYLES.len(),
            Self::Dashboards(dashboards) => dashboards.len(),
        }
    }

    /// How many of them come first, on pages of their own.
    fn recommended(&self) -> usize {
        match self {
            Self::Styles => RECOMMENDED,
            Self::Dashboards(_) => 0,
        }
    }

    /// One's id and name.
    fn get(&self, at: usize) -> Option<(&str, &str)> {
        match self {
            Self::Styles => STYLES.get(at).copied(),
            Self::Dashboards(dashboards) => {
                let (path, title) = dashboards.get(at)?;
                Some((path, if title.is_empty() { path } else { title }))
            }
        }
    }

    fn picked(&self, at: usize) -> Picked {
        match self {
            Self::Styles => STYLES.get(at).map(|(id, _)| Picked::Style(id)),
            Self::Dashboards(dashboards) => dashboards
                .get(at)
                .map(|(path, _)| Picked::Dashboard(path.clone())),
        }
        .unwrap_or(Picked::Kept)
    }
}

#[derive(Debug)]
pub(crate) struct Picker {
    list: List,
    /// The screen's width and height in dp.
    size: [f32; 2],
    font_scale: f32,
    page: usize,
    /// Counts the changes of the list.
    revision: u32,
    /// Where the finger came down.
    start: Option<TouchEvent>,
    /// It has been too far from there for a tap, wherever it is now.
    has_strayed: bool,
    /// Since the first frame after the last touch.
    since: Option<u64>,
}

impl Picker {
    /// Opens it where the one in use is.
    pub(crate) fn new(list: List, size: [f32; 2], font_scale: f32, in_use: &str) -> Self {
        let mut picker = Self {
            list,
            size,
            font_scale,
            page: 0,
            revision: 0,
            start: None,
            has_strayed: false,
            since: None,
        };
        let mut all = 0..picker.list.len();
        let at = all.find(|at| picker.list.get(*at).is_some_and(|(id, _)| id == in_use));
        let holds = |page: &usize| {
            let (first, end) = picker.range(*page);
            at.is_some_and(|at| (first..end).contains(&at))
        };
        picker.page = (0..picker.pages()).find(holds).unwrap_or(0);
        picker
    }

    pub(crate) fn list(&self) -> &List {
        &self.list
    }

    /// Takes the dashboards as they are now, if it is a list of those. True if that changes it.
    pub(crate) fn renew(&mut self, now: &[(String, String)]) -> bool {
        match &mut self.list {
            List::Dashboards(dashboards) if dashboards != now => {
                *dashboards = now.to_vec();
                self.revision = self.revision.wrapping_add(1);
                self.page = self.page.min(self.pages().saturating_sub(1));
                // A finger that is down was on what may be elsewhere now.
                self.start = None;
                true
            }
            _ => false,
        }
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
        self.list.recommended().div_ceil(self.on_a_page())
    }

    fn pages(&self) -> usize {
        let others = self.list.len().saturating_sub(self.list.recommended());
        let others = others.div_ceil(self.on_a_page());
        self.recommended().saturating_add(others).max(1)
    }

    /// Which of them a page has, from the first to before the last.
    fn range(&self, page: usize) -> (usize, usize) {
        let (count, recommended) = (self.on_a_page(), self.recommended());
        let (from, end) = match page.checked_sub(recommended) {
            None => (page.saturating_mul(count), self.list.recommended()),
            Some(page) => (
                self.list
                    .recommended()
                    .saturating_add(page.saturating_mul(count)),
                self.list.len(),
            ),
        };
        (from, from.saturating_add(count).min(end))
    }

    /// Where the page's are in the list, each with its tile, in dp.
    fn tiles(&self) -> impl Iterator<Item = (usize, Area)> {
        let [across, _] = self.grid();
        let [width, _] = self.size;
        let wide = (width - GAP) / across as f32;
        let (from, end) = self.range(self.page);
        (from..end).enumerate().map(move |(n, at)| {
            let column = n.checked_rem(across).unwrap_or(0) as f32;
            let row = n.checked_div(across).unwrap_or(0) as f32;
            let (left, top) = (GAP + column * wide, GAP + row * (ROW + GAP));
            (at, [left, top, left + wide - GAP, top + ROW])
        })
    }

    /// Which tiles it has: the revision of the list and the page.
    pub(crate) fn face(&self) -> (u32, usize) {
        (self.revision, self.page)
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
        if let Some(start) = self.start {
            let (across, down) = (touch.x - start.x, touch.y - start.y);
            self.has_strayed |= across.abs().max(down.abs()) > SLOP;
        }
        match touch.phase {
            TouchPhase::Down => {
                self.start = Some(touch);
                self.has_strayed = false;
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
        if is_late || self.has_strayed {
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
        let tapped = tiles.find(|(_, area)| is_in(*area, start.x, start.y));
        tapped.map_or(Picked::Kept, |(at, _)| self.list.picked(at))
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

    /// Draws it over the whole screen, with the one in use outlined.
    pub(crate) fn draw<D, F: Fonts>(
        &self,
        in_use: &str,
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
        for (at, tile) in self.tiles() {
            let Some((id, name)) = self.list.get(at) else {
                continue;
            };
            let [left, top, right, bottom] = tile;
            let mut pen = Pen { target, scale };
            if id == in_use {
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
        let title = match &self.list {
            List::Dashboards(_) => "Dashboards",
            List::Styles if self.page < self.recommended() => "Recommended",
            List::Styles => "More styles",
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

    fn pages(list: &List, size: [f32; 2], font_scale: f32) -> Vec<Picker> {
        let first = || Picker::new(list.clone(), size, font_scale, "");
        let count = first().pages();
        let on = |page| Picker { page, ..first() };
        (0..count).map(on).collect()
    }

    #[test]
    fn every_style_is_on_one_page_in_order() {
        for (size, font_scale) in SIZES {
            let pages = pages(&List::Styles, size, font_scale);
            let shown = pages.iter().flat_map(Picker::tiles);
            let shown: Vec<_> = shown.filter_map(|(at, _)| List::Styles.get(at)).collect();
            assert_eq!(shown, STYLES, "{size:?}");
        }
        assert_eq!(pages(&List::Styles, LARGE.0, LARGE.1).len(), 3);
    }

    fn dashboards(count: usize) -> List {
        let name = |n| (alloc::format!("d{n}"), alloc::format!("Dashboard {n}"));
        List::Dashboards((0..count).map(name).collect())
    }

    #[test]
    fn every_dashboard_is_on_one_page_in_order() {
        for (size, font_scale) in SIZES {
            for count in [0, 1, 12, 13, 40] {
                let pages = pages(&dashboards(count), size, font_scale);
                let shown = pages.iter().flat_map(Picker::tiles);
                let shown: Vec<_> = shown.map(|(at, _)| at).collect();
                assert_eq!(shown, (0..count).collect::<Vec<_>>(), "{size:?}");
                assert!(!pages.is_empty());
            }
        }
        assert_eq!(pages(&dashboards(12), LARGE.0, LARGE.1).len(), 1);
    }

    #[test]
    fn a_dashboard_without_a_title_has_its_path() {
        let list = List::Dashboards(alloc::vec![("wall".into(), String::new())]);
        assert_eq!(list.get(0), Some(("wall", "wall")));
    }

    #[test]
    fn a_shorter_list_goes_to_a_page_it_has() {
        let mut picker = Picker::new(dashboards(13), LARGE.0, LARGE.1, "d12");
        assert_eq!(picker.page, 1);
        let List::Dashboards(fewer) = dashboards(3) else {
            return;
        };
        assert!(picker.renew(&fewer));
        assert!(!picker.renew(&fewer));
        assert_eq!(picker.page, 0);
    }

    #[test]
    fn every_name_fits_its_tile_and_every_tile_the_screen() {
        for (size, font_scale) in SIZES {
            let scale = 800.0 / size[0];
            let fonts = PanelFonts::for_scale(MonoFonts, scale, font_scale);
            let font = font(TEXT * scale * font_scale);
            let metrics = fonts.metrics(&font);
            for picker in pages(&List::Styles, size, font_scale) {
                for (at, [left, top, right, bottom]) in picker.tiles() {
                    let (_, name) = STYLES[at];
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
        let page = |style| Picker::new(List::Styles, LARGE.0, LARGE.1, style).page;
        assert_eq!(page("lcd"), 0);
        assert_eq!(page("expressive"), 1);
        assert_eq!(page("rugged"), 2);
        assert_eq!(page("steampunk"), 0);
    }
}
