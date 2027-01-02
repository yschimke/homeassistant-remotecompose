//! What a tap on nothing shows for a while: where the panel is, where it can go, and what can be
//! tapped. Its bar can be kept there, below the cards.
use alloc::string::String;
use alloc::vec::Vec;

use embedded_graphics::draw_target::DrawTarget;
use embedded_graphics::geometry::{Point, Size};
use embedded_graphics::primitives::Rectangle;
use rc_player::{FontSpec, Fonts, PanelColor, TouchEvent, TouchPhase};

use crate::cover::{Look, Patch};
use crate::touchable::Area;

/// How long it shows, in milliseconds.
const SHOWS: u64 = 5000;
/// How far a finger strays before it is no tap, in dp.
pub(crate) const SLOP: f32 = 8.0;
/// How high the bar is, in dp, and how wide a button.
pub(crate) const BAR: f32 = terrazzo_wall_client::BAR_DP as f32;
pub(crate) const BUTTON: f32 = 56.0;
/// How wide the button with a word on it is.
const STYLE: f32 = 88.0;
/// As much of a long title is there at least, before it says which screen this is.
const TITLE: f32 = 80.0;
/// How wide and high an edge's mark is, in dp.
const MARK: [f32; 2] = [24.0, 56.0];
/// How thick an outline is, in dp, and an arrow's line.
pub(crate) const LINE: f32 = 2.0;
const ARROW: f32 = 3.0;
/// The text's size, in dp.
pub(crate) const TEXT: f32 = 18.0;

pub(crate) const GROUND: [u8; 3] = [0x20, 0x20, 0x20];
pub(crate) const LIGHT: [u8; 3] = [0xE6, 0xE6, 0xE6];
pub(crate) const FAINT: [u8; 3] = [0x60, 0x60, 0x60];
pub(crate) const ACCENT: [u8; 3] = [0x03, 0xA9, 0xF4];

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Button {
    Back,
    Previous,
    Next,
    /// Opens the list of dashboards. It has the title on it.
    Dashboards,
    /// Opens the list of card styles.
    Style,
    /// Keeps the bar on the screen, or lets it go again.
    Keep,
}

/// What the bar says, and which of its buttons do something.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub(crate) struct Bar {
    pub(crate) title: String,
    /// Which screen of how many, from 1.
    pub(crate) at: (usize, usize),
    pub(crate) can_go_back: bool,
    pub(crate) has_previous: bool,
    pub(crate) has_next: bool,
    /// There is another dashboard to go to.
    pub(crate) has_dashboards: bool,
}

impl Bar {
    /// The button at `x` on a screen this wide, in dp.
    fn button(&self, x: f32, width: f32) -> Option<Button> {
        if x < BUTTON && self.can_go_back {
            Some(Button::Back)
        } else if x >= width - BUTTON {
            self.has_next.then_some(Button::Next)
        } else if x >= width - 2.0 * BUTTON {
            self.has_previous.then_some(Button::Previous)
        } else if x >= width - 2.0 * BUTTON - STYLE {
            Some(Button::Style)
        } else if x >= width - 3.0 * BUTTON - STYLE {
            Some(Button::Keep)
        } else {
            self.has_dashboards.then_some(Button::Dashboards)
        }
    }
}

/// What to do about a touch.
#[derive(Debug, PartialEq, Eq)]
pub(crate) enum Touched {
    /// Nothing: a button may have it.
    Kept,
    Button(Button),
    /// It is on the card.
    Card,
    /// It is on the bar, over the card. It can only become a swipe.
    Bar,
}

#[derive(Clone, Copy, Debug, Default)]
enum Finger {
    #[default]
    Up,
    /// On this button since it came down there.
    Button(Button, TouchEvent),
    Elsewhere {
        start: TouchEvent,
        is_bar: bool,
        /// It has stayed in place, and hid nothing.
        shows: bool,
    },
}

#[derive(Debug, Default)]
pub(crate) struct Overlay {
    /// What the bar says.
    bar: Bar,
    /// All of it shows, for a while.
    is_out: bool,
    /// The bar stays when the rest goes.
    keeps_bar: bool,
    /// What can be tapped, once that was looked for.
    areas: Vec<Area>,
    is_outlined: bool,
    /// Since the first frame it was in.
    since: Option<u64>,
    finger: Finger,
    /// It asked for the next design itself.
    is_paging: bool,
}

impl Overlay {
    /// Whether all of it shows.
    pub(crate) fn is_out(&self) -> bool {
        self.is_out
    }

    /// Whether the bar is there, with or without the rest.
    pub(crate) fn has_bar(&self) -> bool {
        self.is_out || self.keeps_bar
    }

    /// Whether the bar stays.
    pub(crate) fn keeps_bar(&self) -> bool {
        self.keeps_bar
    }

    pub(crate) fn keep_bar(&mut self, keeps_bar: bool) {
        self.keeps_bar = keeps_bar;
    }

    pub(crate) fn show(&mut self) {
        self.is_out = true;
        self.since = None;
    }

    /// Leaves only a bar that stays. True when there was more.
    pub(crate) fn hide(&mut self) -> bool {
        self.is_paging = false;
        // Kept by nothing: the panel is short of memory.
        self.areas = Vec::new();
        self.is_outlined = false;
        core::mem::take(&mut self.is_out)
    }

    /// A button of its own turns the page: it stays, for as long as when it came.
    pub(crate) fn stay(&mut self) {
        self.is_paging = true;
        self.since = None;
    }

    /// The back button leads elsewhere: it goes once that is here.
    pub(crate) fn leave(&mut self) {
        self.is_paging = false;
    }

    /// Another design is on the screen.
    pub(crate) fn design_changed(&mut self) {
        self.is_outlined = false;
        if core::mem::take(&mut self.is_paging) && self.is_out {
            self.since = None;
        } else {
            self.hide();
        }
    }

    /// Hides it when it has been long enough.
    pub(crate) fn expire(&mut self, now: u64) {
        if !self.is_out {
            return;
        }
        let since = *self.since.get_or_insert(now);
        if now.saturating_sub(since) >= SHOWS {
            self.hide();
        }
    }

    /// When to look again, in milliseconds. None: there is nothing to wait for.
    pub(crate) fn wait(&self, now: u64) -> Option<u32> {
        let since = self.since.filter(|_| self.is_out)?;
        u32::try_from(SHOWS.saturating_sub(now.saturating_sub(since))).ok()
    }

    /// Takes what the bar is to say.
    pub(crate) fn say(&mut self, bar: Bar) {
        self.bar = bar;
    }

    /// Takes what can be tapped.
    pub(crate) fn outline(&mut self, areas: Vec<Area>) {
        self.areas = areas;
        self.is_outlined = true;
    }

    /// Whether it has yet to know that.
    pub(crate) fn needs_outline(&self) -> bool {
        self.is_out && !self.is_outlined
    }

    /// Takes the next touch, in dp, on a screen of this size.
    pub(crate) fn follow(&mut self, touch: TouchEvent, [width, height]: [f32; 2]) -> Touched {
        let is_bar = self.has_bar() && touch.y >= height - BAR;
        let button = self.bar.button(touch.x, width).filter(|_| is_bar);
        if touch.phase == TouchPhase::Down {
            if let Some(button) = button {
                self.finger = Finger::Button(button, touch);
                // That one takes up much of the bar, so a swipe can start on it.
                return if button == Button::Dashboards {
                    Touched::Bar
                } else {
                    Touched::Kept
                };
            }
            let shows = !self.is_out;
            self.finger = Finger::Elsewhere {
                start: touch,
                is_bar,
                shows,
            };
            return if is_bar { Touched::Bar } else { Touched::Card };
        }
        match &mut self.finger {
            Finger::Up => Touched::Card,
            Finger::Button(down, start) => {
                let (down, start) = (*down, *start);
                let strayed = (touch.x - start.x).abs().max((touch.y - start.y).abs());
                if strayed > SLOP {
                    // It presses nothing any more, also if it comes back.
                    self.finger = Finger::Elsewhere {
                        start,
                        is_bar: true,
                        shows: false,
                    };
                    return Touched::Bar;
                }
                if touch.phase == TouchPhase::Drag {
                    return if down == Button::Dashboards {
                        Touched::Bar
                    } else {
                        Touched::Kept
                    };
                }
                self.finger = Finger::Up;
                if touch.phase == TouchPhase::Up && button == Some(down) {
                    Touched::Button(down)
                } else {
                    Touched::Kept
                }
            }
            Finger::Elsewhere {
                start,
                is_bar,
                shows,
            } => {
                let strayed = (touch.x - start.x).abs().max((touch.y - start.y).abs());
                *shows &= strayed <= SLOP && touch.phase != TouchPhase::Cancel;
                if *is_bar { Touched::Bar } else { Touched::Card }
            }
        }
    }

    /// Whether the finger came down on a button.
    pub(crate) fn is_pressed(&self) -> bool {
        matches!(self.finger, Finger::Button(..))
    }

    /// The finger has done something that is no tap.
    pub(crate) fn forget(&mut self) {
        self.finger = Finger::Up;
    }

    /// Where a finger that has gone up tapped, if a tap on nothing there is to show this.
    pub(crate) fn tapped(&mut self) -> Option<TouchEvent> {
        match core::mem::take(&mut self.finger) {
            Finger::Elsewhere {
                start, shows: true, ..
            } => Some(start),
            _ => None,
        }
    }

    /// What of it is over the frame, from the bottom up.
    pub(crate) fn patches(&self, screen: Size, scale: f32) -> Vec<Patch> {
        let mut patches = Vec::new();
        if !self.has_bar() {
            return patches;
        }
        let (width, height) = (screen.width as f32 / scale, screen.height as f32 / scale);
        let top = height - BAR;
        let all = Rectangle::new(Point::zero(), screen);
        let mut add = |area: Area, look: Look| {
            let area = in_pixels(area, scale).intersection(&all);
            // One that another hides altogether would be taken for it.
            let is_there = patches.iter().any(|patch: &Patch| patch.area == area);
            if !area.is_zero_sized() && !is_there {
                patches.push(Patch { area, look });
            }
        };
        if self.is_out {
            for &[left, above, right, below] in &self.areas {
                // What the bar covers can't be tapped.
                let below = below.min(top);
                if below - above < 2.0 * LINE {
                    continue;
                }
                add([left, above, right, above + LINE], Look::Edge);
                add([left, below - LINE, right, below], Look::Edge);
                add([left, above + LINE, left + LINE, below - LINE], Look::Edge);
                add(
                    [right - LINE, above + LINE, right, below - LINE],
                    Look::Edge,
                );
            }
            let [wide, high] = MARK;
            let middle = top / 2.0;
            let (above, below) = (middle - high / 2.0, middle + high / 2.0);
            if self.bar.has_previous {
                add([0.0, above, wide, below], Look::Arrow { is_right: false });
            }
            if self.bar.has_next {
                add(
                    [width - wide, above, width, below],
                    Look::Arrow { is_right: true },
                );
            }
        }
        add(
            [0.0, top, width, height],
            Look::Bar(self.bar.clone(), self.keeps_bar),
        );
        patches
    }
}

/// Draws the mark at an edge that a swipe from there goes somewhere.
pub(crate) fn draw_arrow<D: DrawTarget<Color: PanelColor>>(
    area: Rectangle,
    is_right: bool,
    scale: f32,
    target: &mut D,
) -> Result<(), D::Error> {
    let screen = target.bounding_box().size;
    let (width, height) = (screen.width as f32 / scale, screen.height as f32 / scale);
    let [r, g, b] = GROUND;
    target.fill_solid(&area, D::Color::from_rgb8(r, g, b))?;
    let half = MARK[0] / 2.0;
    let x = if is_right { width - half } else { half };
    let middle = (height - BAR) / 2.0;
    Pen { target, scale }.arrow([x, middle], is_right, false, LIGHT)
}

/// Draws the bar along the bottom. One that `stays` has its pin in.
pub(crate) fn draw_bar<D, F: Fonts>(
    bar: &Bar,
    stays: bool,
    [scale, font_scale]: [f32; 2],
    target: &mut D,
    fonts: &F,
) -> Result<(), D::Error>
where
    D: DrawTarget<Color: PanelColor>,
{
    let screen = target.bounding_box().size;
    let (width, height) = (screen.width as f32 / scale, screen.height as f32 / scale);
    let top = height - BAR;
    let mut pen = Pen { target, scale };
    pen.fill([0.0, top, width, height], GROUND)?;
    let middle = top + BAR / 2.0;
    let color = |works: bool| if works { LIGHT } else { FAINT };
    let mut left = 12.0;
    if bar.can_go_back {
        pen.arrow([BUTTON / 2.0, middle], false, true, LIGHT)?;
        left = BUTTON;
    }
    let at = [width - 1.5 * BUTTON, middle];
    pen.arrow(at, false, false, color(bar.has_previous))?;
    let at = [width - 0.5 * BUTTON, middle];
    pen.arrow(at, true, false, color(bar.has_next))?;

    let font = font(TEXT * scale * font_scale);
    let metrics = fonts.metrics(&font);
    let baseline = middle * scale + (metrics.ascent - metrics.descent) / 2.0;
    let style = width - 2.0 * BUTTON - STYLE;
    // Lighter than the bar, as nothing else says that the word is a button.
    let button = [style + 4.0, top + 6.0, style + STYLE - 4.0, height - 6.0];
    pen.fill(button, FAINT)?;
    let keep = style - BUTTON;
    let color = if stays { ACCENT } else { LIGHT };
    pen.pin([keep + BUTTON / 2.0, middle], color)?;
    let word = "Style";
    let wide: f32 = word.chars().map(|c| fonts.advance(&font, c)).sum();
    let from = (style + STYLE / 2.0) * scale - wide / 2.0;
    let room = [from, (style + STYLE) * scale];
    write(word, &font, room, baseline, target, fonts)?;
    let mut right = (keep - 4.0) * scale;
    if bar.has_dashboards {
        let from = if bar.can_go_back { BUTTON } else { 0.0 };
        let mut pen = Pen { target, scale };
        pen.fill([from + 4.0, top + 6.0, keep, height - 6.0], FAINT)?;
        pen.grid([from + 20.0, middle], LIGHT)?;
        left = from + 34.0;
        right -= 4.0 * scale;
    }
    let (at, count) = bar.at;
    if at > 0 {
        let position = alloc::format!("{at} of {count}");
        let wide = |text: &str| text.chars().map(|c| fonts.advance(&font, c)).sum::<f32>();
        let from = right - wide(&position);
        let end = from - 8.0 * scale;
        // It gives way where next to nothing of the title would be left.
        if end - left * scale >= wide(&bar.title).min(TITLE * scale) {
            let room = [from, right + 1.0];
            write(&position, &font, room, baseline, target, fonts)?;
            right = end;
        }
    }
    let room = [left * scale, right];
    write(&bar.title, &font, room, baseline, target, fonts)
}

fn in_pixels(area: Area, scale: f32) -> Rectangle {
    let [left, top, right, bottom] = area.map(|dp| (dp * scale + 0.5) as i32);
    let size = [right.saturating_sub(left), bottom.saturating_sub(top)];
    let [width, height] = size.map(|side| u32::try_from(side).unwrap_or(0));
    Rectangle::new(Point::new(left, top), Size::new(width, height))
}

/// Draws in dp.
pub(crate) struct Pen<'a, D> {
    pub(crate) target: &'a mut D,
    pub(crate) scale: f32,
}

impl<D: DrawTarget<Color: PanelColor>> Pen<'_, D> {
    pub(crate) fn fill(&mut self, area: Area, [r, g, b]: [u8; 3]) -> Result<(), D::Error> {
        let area = in_pixels(area, self.scale);
        self.target.fill_solid(&area, D::Color::from_rgb8(r, g, b))
    }

    /// A drawing pin around `at`.
    fn pin(&mut self, [x, y]: [f32; 2], color: [u8; 3]) -> Result<(), D::Error> {
        // Half its width, and from where to where: the head, the neck, the collar and the needle.
        for (half, from, to) in [
            (6.0, -10.0, -7.0),
            (4.0, -7.0, 0.0),
            (8.0, 0.0, 3.0),
            (1.0, 3.0, 10.0),
        ] {
            self.fill([x - half, y + from, x + half, y + to], color)?;
        }
        Ok(())
    }

    /// Four tiles around `at`, as dashboards have them.
    fn grid(&mut self, [x, y]: [f32; 2], color: [u8; 3]) -> Result<(), D::Error> {
        for (left, top) in [(-8.0, -8.0), (1.0, -8.0), (-8.0, 1.0), (1.0, 1.0)] {
            let (left, top) = (x + left, y + top);
            self.fill([left, top, left + 7.0, top + 7.0], color)?;
        }
        Ok(())
    }

    /// An arrow to the left or the right around `at`: its head, or all of it.
    pub(crate) fn arrow(
        &mut self,
        [x, y]: [f32; 2],
        is_right: bool,
        has_tail: bool,
        color: [u8; 3],
    ) -> Result<(), D::Error> {
        /// Half the height of the head, which is as wide as that.
        const HALF: i8 = 8;
        if has_tail {
            // The head is a little to the left of the middle.
            let line = ARROW / 2.0;
            self.fill([x - 8.0, y - line, x + 10.0, y + line], color)?;
        }
        let half = f32::from(HALF);
        // A half dp a row, so that no scale up to 2 leaves a gap.
        for row in HALF.saturating_mul(-2)..HALF.saturating_mul(2) {
            let down = f32::from(row) / 2.0;
            let in_from_tip = down.abs();
            let left = if is_right {
                x + half / 2.0 - in_from_tip
            } else {
                x - half / 2.0 + in_from_tip
            };
            let shift = if has_tail { -half / 2.0 } else { 0.0 };
            let (left, top) = (left + shift - ARROW / 2.0, y + down);
            self.fill([left, top, left + ARROW, top + 0.5], color)?;
        }
        Ok(())
    }
}

/// The panel's own text, in pixels.
pub(crate) fn font(size: f32) -> FontSpec<'static> {
    FontSpec {
        family: Default::default(),
        weight: 400,
        italic: false,
        size,
    }
}

/// Writes a line from the start of `room` to its end, as much of it as fits.
pub(crate) fn write<D, F: Fonts>(
    text: &str,
    font: &FontSpec<'_>,
    [mut x, end]: [f32; 2],
    baseline: f32,
    target: &mut D,
    fonts: &F,
) -> Result<(), D::Error>
where
    D: DrawTarget<Color: PanelColor>,
{
    let [r, g, b] = LIGHT;
    for c in text.chars() {
        let advance = fonts.advance(font, c);
        if x + advance > end {
            break;
        }
        let at = Point::new(x as i32, baseline as i32);
        fonts.draw(font, c, at, D::Color::from_rgb8(r, g, b), target)?;
        x += advance;
    }
    Ok(())
}
