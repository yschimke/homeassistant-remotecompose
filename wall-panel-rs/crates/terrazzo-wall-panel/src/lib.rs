//! A wall panel but for its hardware: a [`WallClient`] and the RemoteCompose document it says to
//! show.
//!
//! The host makes the requests [`WallPanel::step`] asks for and gives the answers to
//! [`WallPanel::handle`], passes on touches, and calls [`WallPanel::draw`] with its frame buffer.
//! In between, this puts live values into the document, turns the document's `ha` actions into
//! posts, pages on a swipe in from the left or right edge, and opens the details of a card that a
//! finger is held on.
//!
//! The document is laid out at the screen's size in dp, and drawn [`Config::scale`] times as large.
//! The frame, a touch and all else the host sees are in the screen's pixels.
#![no_std]
extern crate alloc;

#[cfg(feature = "bench")]
mod bench;
mod drawn;
mod fonts;
mod hold;
mod swipe;
mod values;

use alloc::format;
use alloc::string::{String, ToString};
use alloc::vec::Vec;

use embedded_graphics::draw_target::DrawTarget;
use embedded_graphics::geometry::{Point, Size};
use embedded_graphics::primitives::Rectangle;
use rc_player::{
    FontSpec, Fonts, HostTarget, LiveDocument, LoadOptions, NextFrame, PanelColor, Time,
    TouchEvent, TouchPhase,
};
use terrazzo_wall_client::{Config, Event, Method, Request, Saver, Step, Value, WallClient};

#[cfg(feature = "bench")]
pub use bench::Change;
use drawn::Drawn;
pub use fonts::{CHARACTERS, PanelFonts};
use hold::Hold;
use swipe::{Swipe, Touched};
use values::Slots;

/// The host action our documents run. What it carries goes to the server as it is.
const ACTION: &[u8] = b"ha";
/// What the line begins with while the screen is from before a restart.
const SAVED: &str = "Saved values";
/// The status line's text size, in dp.
const LINE_SIZE: f32 = 18.0;

/// What came of a [`WallPanel::draw`].
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Frame {
    /// The target has changed: show it.
    pub is_drawn: bool,
    /// When the document wants the next one, if nothing happens before.
    pub next: NextFrame,
}

struct Playing<C> {
    live: LiveDocument<C>,
    slots: Slots,
}

/// One panel: its place in Home Assistant, and the document on its screen.
pub struct WallPanel<C> {
    client: WallClient,
    /// In pixels.
    size: Size,
    /// How many of them a dp is.
    scale: f32,
    font_scale: f32,
    /// `None` until the first design is here, and after one that doesn't load.
    playing: Option<Playing<C>>,
    swipe: Swipe,
    hold: Hold,
    /// What is wrong, the first that isn't empty: with the host, with the design, or what the
    /// client says.
    host: String,
    problem: String,
    trouble: String,
    /// The line made of these.
    line: String,
    /// The status line changed since it was drawn.
    is_stale: bool,
    is_post_waiting: bool,
    /// The dashboard and view the last request was for.
    asked: (String, usize),
}

impl<C: PanelColor> WallPanel<C> {
    /// A panel with nothing on it, on the screen `config` gives.
    pub fn new(config: Config) -> Self {
        Self {
            size: Size::new(config.width, config.height),
            scale: config.scale(),
            font_scale: config.font_scale(),
            client: WallClient::new(config),
            playing: None,
            swipe: Swipe::No,
            hold: Hold::No,
            host: String::new(),
            problem: String::new(),
            trouble: String::new(),
            line: String::new(),
            is_stale: true,
            is_post_waiting: false,
            asked: Default::default(),
        }
    }

    /// Shows what was saved before a restart, until Home Assistant answers. False if nothing of it
    /// can be shown. Call it first. See [`WallClient::restore`].
    pub fn restore(&mut self, saver: &mut Saver, text: &[u8], designs: &[u8]) -> bool {
        let is_shown = saver.restore(&mut self.client, text, designs);
        self.take_events();
        is_shown
    }

    /// The client, to ask where the panel is.
    pub fn client(&self) -> &WallClient {
        &self.client
    }

    /// What to do next about the network. See [`WallClient::step`].
    pub fn step(&mut self) -> Step {
        let step = self.client.step();
        if !matches!(&step, Step::Request(request) if request.method == Method::Post) {
            self.is_post_waiting = false;
            self.asked = self.place();
        }
        step
    }

    /// The answer to a request. See [`WallClient::handle`].
    pub fn handle(&mut self, request: &Request, status: u16, body: &[u8]) {
        self.handle_in(request, status, body, |keep| keep());
    }

    /// The same, for a host with two kinds of memory: `keep_in` runs what it is given, which keeps
    /// what is new of the home. What draws it is made after that.
    pub fn handle_in(
        &mut self,
        request: &Request,
        status: u16,
        body: &[u8],
        keep_in: impl FnOnce(&mut dyn FnMut()),
    ) {
        keep_in(&mut || self.client.handle(request, status, body));
        self.take_events();
    }

    /// Whether something waits that a poll the host is holding should give way to: a tap, or
    /// another dashboard to fetch. What the poll would have answered comes with the next one.
    pub fn is_waiting(&self) -> bool {
        self.is_post_waiting || self.asked != self.place()
    }

    fn place(&self) -> (String, usize) {
        let (dashboard, _, view) = self.client.place();
        (dashboard.into(), view)
    }

    /// Goes to the next screen or the one before.
    pub fn page(&mut self, forward: bool) {
        self.client.page(forward);
        self.take_events();
    }

    /// Goes to another dashboard. False when this user can't see it.
    pub fn switch_dashboard(&mut self, url_path: &str) -> bool {
        let is_there = self.client.switch_dashboard(url_path);
        self.take_events();
        is_there
    }

    /// To another view of this dashboard. False when there is no such view.
    pub fn switch_view(&mut self, view: usize) -> bool {
        self.client.switch_view(view)
    }

    /// Takes what the finger did, in pixels.
    pub fn touch(&mut self, touch: TouchEvent) {
        let touch = TouchEvent {
            x: touch.x / self.scale,
            y: touch.y / self.scale,
            ..touch
        };
        if !self.hold.follow(touch) {
            return;
        }
        match self
            .swipe
            .follow(touch, self.size.width as f32 / self.scale)
        {
            Touched::Kept => {}
            Touched::Page { forward } => self.page(forward),
            // What was saved may not be so any more. The line says that it isn't connected.
            Touched::Card(_) if self.client.is_saved() => {}
            Touched::Card(start) => {
                if let Some(playing) = &mut self.playing {
                    for touch in start.into_iter().chain([touch]) {
                        playing.live.touch(touch);
                    }
                }
                self.post_actions();
            }
        }
    }

    /// Asks for the details of what is under a finger that has been down since `start`. To the
    /// document the finger goes up, so that it says which of its actions is there. That one isn't run.
    fn open_details(&mut self, start: TouchEvent) {
        self.post_actions();
        let kept = self.swipe.give_up();
        if self.client.is_saved() {
            return;
        }
        let Some(playing) = &mut self.playing else {
            return;
        };
        if let Some(down) = kept {
            playing.live.touch(down);
        }
        let phase = TouchPhase::Up;
        playing.live.touch(TouchEvent { phase, ..start });
        let mut held = String::new();
        while let Some(action) = playing.live.next_host_action() {
            if held.is_empty() && is_ours(&action.target) {
                held = action.value.to_string();
            }
        }
        self.client.hold(&held, start.x as u32, start.y as u32);
        self.is_post_waiting = self.client.is_post_waiting();
    }

    /// Says what is wrong with the host, such as no network. Empty: nothing any more.
    pub fn say(&mut self, problem: &str) {
        self.set_line(|panel| panel.host = problem.into());
    }

    /// The line at the bottom of the screen. Empty: all is well.
    pub fn status(&self) -> &str {
        &self.line
    }

    fn make_line(&self) -> String {
        let lines = [&self.host, &self.problem, &self.trouble];
        let line = lines.into_iter().find(|line| !line.is_empty());
        match (self.client.is_saved(), line) {
            (false, line) => line.cloned().unwrap_or_default(),
            (true, None) => SAVED.into(),
            (true, Some(line)) => format!("{SAVED}: {line}"),
        }
    }

    /// Draws what has changed. `age` is what `target` holds: 1 for the last frame drawn, 2 for the
    /// one before, 0 for neither.
    ///
    /// # Errors
    ///
    /// Whatever `target` fails with.
    pub fn draw<D: DrawTarget<Color = C>, F: Fonts>(
        &mut self,
        time: Time,
        target: &mut D,
        fonts: &F,
        age: u8,
    ) -> Result<Frame, D::Error> {
        let mut target = Drawn {
            on: target,
            any: false,
        };
        self.client.set_time(time.monotonic_ms);
        if let Some(start) = self.hold.at(time.monotonic_ms) {
            self.open_details(start);
        }
        let is_stale = core::mem::take(&mut self.is_stale);
        let mut next = NextFrame::Idle;
        if let Some(playing) = &mut self.playing {
            if is_stale {
                // The player has no other way to ask for all of the frame again.
                playing.live.resize(Size::zero());
                playing.live.resize(self.size);
            }
            next = playing.live.step_over(time, &mut target, fonts, age)?;
            self.post_actions();
        } else if is_stale {
            target.clear(C::from_rgb8(0, 0, 0))?;
        }
        // The document knows nothing of the line, so each frame it draws needs it again.
        if target.any {
            draw_line(
                self.status(),
                self.scale,
                self.font_scale,
                &mut target,
                fonts,
            )?;
        }
        // A finger that doesn't move brings no touches, so the host has to come round for it.
        if let Some(wait) = self.hold.wait(time.monotonic_ms) {
            next = match next {
                NextFrame::Now => NextFrame::Now,
                NextFrame::In(ms) => NextFrame::In(ms.min(wait)),
                NextFrame::Idle => NextFrame::In(wait),
            };
        }
        Ok(Frame {
            is_drawn: target.any,
            next,
        })
    }

    fn take_events(&mut self) {
        // Values come before the document they are for.
        let mut values: Vec<(String, Value)> = Vec::new();
        while let Some(event) = self.client.event() {
            match event {
                Event::Set { name, value } => values.push((name, value)),
                Event::Show { design, .. } => self.show(&design, core::mem::take(&mut values)),
                Event::Picture => self.is_stale = true,
                Event::Status(status) => self.set_line(|panel| panel.trouble = status),
            }
        }
        if let Some(Playing { live, slots }) = &mut self.playing {
            slots.push(live, values);
        }
        // They may not be the saved ones any more.
        self.set_line(|_| {});
    }

    fn show(&mut self, sha: &str, values: Vec<(String, Value)>) {
        // A finger still down was on what goes.
        if matches!(self.hold, Hold::Maybe(..)) {
            self.hold = Hold::No;
        }
        // The old one goes first: there may not be room for both.
        self.playing = None;
        self.is_stale = true;
        let document = self.client.design(sha).unwrap_or_default();
        let mut bytes = Vec::new();
        let problem = if bytes.try_reserve_exact(document.len()).is_err() {
            "no memory for this design".into()
        } else {
            bytes.extend_from_slice(document);
            let slots = Slots::of(&bytes);
            match LiveDocument::load(bytes, self.size, LoadOptions::default()) {
                Ok(mut live) => {
                    live.set_scale(self.scale);
                    slots.push(&mut live, values);
                    self.playing = Some(Playing { live, slots });
                    String::new()
                }
                Err(error) => {
                    let short: String = sha.chars().take(8).collect();
                    format!("design {short} doesn't load: {error}")
                }
            }
        };
        self.set_line(|panel| panel.problem = problem);
    }

    fn post_actions(&mut self) {
        let Some(playing) = &mut self.playing else {
            return;
        };
        while let Some(action) = playing.live.next_host_action() {
            if is_ours(&action.target) {
                self.client.tap(&action.value.to_string());
                self.is_post_waiting = self.client.is_post_waiting();
            }
        }
    }

    fn set_line(&mut self, change: impl FnOnce(&mut Self)) {
        change(self);
        let line = self.make_line();
        self.is_stale |= line != self.line;
        self.line = line;
    }
}

fn is_ours(target: &HostTarget) -> bool {
    matches!(target, HostTarget::Name(name) if name == ACTION)
}

/// Writes the status along the bottom, as much of it as fits.
fn draw_line<D, F: Fonts>(
    line: &str,
    scale: f32,
    font_scale: f32,
    target: &mut D,
    fonts: &F,
) -> Result<(), D::Error>
where
    D: DrawTarget<Color: PanelColor>,
{
    if line.is_empty() {
        return Ok(());
    }
    let font = FontSpec {
        family: Default::default(),
        weight: 400,
        italic: false,
        size: LINE_SIZE * scale * font_scale,
    };
    let (metrics, area) = (fonts.metrics(&font), target.bounding_box());
    let height = (metrics.ascent + metrics.descent) as u32;
    let gap = 4.0 * scale;
    let room = height.saturating_add((2.0 * gap) as u32);
    let top = area.size.height.saturating_sub(room);
    let band = Rectangle::new(
        Point::new(0, top as i32),
        Size::new(area.size.width, area.size.height.saturating_sub(top)),
    );
    target.fill_solid(&band, D::Color::from_rgb8(0x20, 0x20, 0x20))?;
    let baseline = top as f32 + gap + metrics.ascent;
    let mut x = 2.0 * gap;
    for c in line.chars() {
        let advance = fonts.advance(&font, c);
        if x + advance > area.size.width as f32 {
            break;
        }
        let at = Point::new(x as i32, baseline as i32);
        fonts.draw(&font, c, at, D::Color::from_rgb8(0xE6, 0xE6, 0xE6), target)?;
        x += advance;
    }
    Ok(())
}
