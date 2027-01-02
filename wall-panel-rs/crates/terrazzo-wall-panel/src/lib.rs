//! A wall panel but for its hardware: a [`WallClient`] and the RemoteCompose document it says to
//! show.
//!
//! The host makes the requests [`WallPanel::step`] asks for and gives the answers to
//! [`WallPanel::handle`], passes on touches, and calls [`WallPanel::draw`] with its frame buffer.
//! In between, this puts live values into the document, turns the document's `ha` actions into
//! posts, pages on a swipe to the left or right, and opens the details of a card that a finger is
//! held on. A tap on nothing shows where the panel is and can go, and what can be tapped. The bar of
//! that can stay, with the document in the room above it.
//!
//! On a host that can show two frames side by side, the screens move with the finger that swipes: see
//! [`WallPanel::slide`].
//!
//! What a finger taps is marked at once, in the frame on the glass: see [`WallPanel::mark`].
//!
//! A frame can take a second, and the finger doesn't wait for it. So that a swipe meanwhile isn't
//! taken for a tap where it ends, a host reads touches in another task, which leaves them in
//! [`Touches`], and passes them on with their time. What was aimed at a page that is gone by then does
//! nothing, but for a swipe.
//!
//! The document is laid out at the screen's size in dp, and drawn [`Config::scale`] times as large.
//! The frame, a touch and all else the host sees are in the screen's pixels.
#![no_std]
extern crate alloc;

mod ahead;
#[cfg(feature = "bench")]
mod bench;
mod cover;
mod drawn;
mod fonts;
mod glass;
mod hold;
mod inflate;
mod marks;
mod overlay;
mod picker;
mod pictures;
mod png;
mod swipe;
mod touchable;
mod touches;
mod values;

use alloc::collections::BTreeMap;
use alloc::format;
use alloc::string::{String, ToString};
use alloc::vec::Vec;

use embedded_graphics::draw_target::DrawTarget;
use embedded_graphics::geometry::{Point, Size};
use embedded_graphics::primitives::Rectangle;
use rc_player::{
    Fonts, HostTarget, LiveDocument, LoadOptions, NextFrame, PanelColor, ReadPixels, Time,
    TouchEvent, TouchPhase,
};
use terrazzo_wall_client::{
    Config, Event, Method, Request, Saver, SetUp, Step, Value, WallClient, known_style,
};

pub use ahead::Prepared;
use ahead::{Ahead, Gone};
#[cfg(feature = "bench")]
pub use bench::Change;
use cover::{Cover, Holds, Look, Patch, Scales};
use drawn::{Drawn, Stop, Stopping};
pub use fonts::{CHARACTERS, PanelFonts};
use glass::{Face, Glass};
use hold::Hold;
use marks::{Marks, Which};
use overlay::{BAR, Bar, Button, Overlay};
use picker::{List, Picked, Picker};
pub use pictures::DecodedPicture;
use pictures::{Inside, Pictures, STEP_MS, Step as Decoding};
use swipe::{Place, Swipe, Touched};
use touchable::{Takes, Touchable, is_in};
pub use touches::{Seen, Touches};
use values::Slots;

/// The host action our documents run. What it carries goes to the server as it is.
const ACTION: &[u8] = b"ha";
/// What the line begins with while the screen is from before a restart.
const SAVED: &str = "Saved values";
/// The status line's text size, in dp.
const LINE_SIZE: f32 = 18.0;
/// The room above and below it, in dp.
const LINE_GAP: f32 = 4.0;

/// What came of a [`WallPanel::draw`].
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Frame {
    /// The target has changed: show it.
    pub is_drawn: bool,
    /// When the document wants the next one, if nothing happens before.
    pub next: NextFrame,
}

/// Where the screen on the glass and one beside it are while a finger moves them, in pixels.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Slide {
    /// It is the next one that comes in, from the right. Else the one before, from the left.
    pub forward: bool,
    /// How far the screen on the glass is from its place, and how much of the other one is there. 0:
    /// all is as it was.
    pub shift: u32,
    /// How many rows from the top move. Below is the bar, which stays where it is.
    pub rows: u32,
}

/// What a document asked its host for.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
enum Asked {
    Nothing,
    Something,
    /// It isn't sent.
    Refused,
}

struct Playing<C> {
    sha: String,
    live: LiveDocument<C>,
    slots: Slots,
    touchable: Touchable,
    pictures: Pictures<C>,
    /// In pixels.
    height: u32,
}

impl<C: PanelColor> Playing<C> {
    /// Whether something at this place, in dp, takes a finger like that.
    fn takes(&self, touch: TouchEvent, is_it: impl Fn(Takes) -> bool) -> bool {
        let mut takes = false;
        self.touchable.each(&self.live, |what, area| {
            takes |= is_it(what) && is_in(area, touch.x, touch.y);
        });
        takes
    }

    /// What a tap here runs something in, in dp. None for what shows by itself that it was touched.
    fn tapped(&self, touch: TouchEvent) -> Option<touchable::Area> {
        let mut found = None;
        // What is on top comes last.
        self.touchable.each(&self.live, |what, area| {
            if what != Takes::Scroll && is_in(area, touch.x, touch.y) {
                found = (what == Takes::Tap).then_some(area);
            }
        });
        found
    }
}

impl<C: PanelColor> Playing<C> {
    /// A design with these values, or why it can't be shown.
    fn load(
        (sha, document): (&str, &[u8]),
        size: Size,
        [scale, font_scale]: [f32; 2],
        values: Vec<(String, Value)>,
    ) -> Result<Self, String> {
        let mut bytes = Vec::new();
        if bytes.try_reserve_exact(document.len()).is_err() {
            return Err("no memory for this design".into());
        }
        bytes.extend_from_slice(document);
        let slots = Slots::of(&bytes);
        let touchable = Touchable::of(&bytes);
        let mut live =
            LiveDocument::load(bytes, size, LoadOptions::default()).map_err(|error| {
                let short: String = sha.chars().take(8).collect();
                format!("design {short} doesn't load: {error}")
            })?;
        live.set_scale(scale);
        // The screen is as high as it is, whatever the design was made for.
        live.set_narrows(true);
        // As Android's player has it, at a density of 1.
        live.set_font_size(14.0 * font_scale);
        slots.push(&mut live, values);
        Ok(Self {
            sha: sha.into(),
            live,
            slots,
            touchable,
            pictures: Pictures::default(),
            height: size.height,
        })
    }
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
    /// The host can show two frames side by side.
    can_slide: bool,
    /// What it was told last, unless that is over.
    slid: Option<Slide>,
    hold: Hold,
    marks: Marks<C>,
    /// The finger came down on what isn't there any more, or nobody knows where. It can only swipe.
    is_late: bool,
    glass: Glass,
    /// Counts the documents shown.
    documents: u32,
    overlay: Overlay,
    /// The list of styles or of dashboards, while it is open. The document waits behind it.
    picker: Option<Picker>,
    /// What was picked from it, for the host to keep.
    picked: Option<&'static str>,
    /// The same of whether the bar stays.
    picked_bar: Option<bool>,
    /// What Home Assistant has set since, for the host to keep.
    set_up: Option<SetUp>,
    /// What is wrong, the first that isn't empty: with the host, with the design, or what the
    /// client says.
    host: String,
    problem: String,
    trouble: String,
    /// The line made of these.
    line: String,
    /// All of the screen is to be drawn anew.
    is_stale: bool,
    /// What is on top of the document: of the overlay, and the line.
    cover: Cover<C>,
    /// Which document the frame drawn last and the one on the glass have, by `documents`. None for a
    /// list, or one laid out for another scale.
    drawn_document: Option<u32>,
    shown_document: Option<u32>,
    /// What was drawn last isn't on the glass yet.
    is_unshown: bool,
    is_post_waiting: bool,
    /// The last request made only asks for what has changed.
    is_polling: bool,
    /// There may be a picture to decode, now that the last frame is on the screen.
    has_pictures: bool,
    now_ms: fn() -> u64,
    /// How much memory there is for pictures.
    free: fn() -> usize,
    /// Whether a finger has come down that wasn't passed on yet.
    is_touched: fn() -> bool,
    /// It was too little for those of the screens beside this one: none until the next turn.
    is_tight: bool,
    /// The pictures of the design shown before this one, to go back to.
    left: Option<(String, Inside<C>)>,
    /// The dashboard, view and card style the last request was for, and whether the bar was to stay.
    asked: (u32, String, usize, String, bool),
    /// The view's designs that were loaded, by sha, with why one doesn't load. Empty for one that does.
    loaded: BTreeMap<String, String>,
    /// What paging back and paging on would show.
    ahead: [Option<Ahead<C>>; 2],
    /// Counts what may have changed them, and says which of it each has taken in.
    news: u32,
    prepared: [Option<u32>; 2],
    /// Which way a finger or a button turns now, and the values of the screen that is left.
    going: Option<(bool, Vec<(String, Value)>)>,
    gone: Option<Gone<C>>,
    turned: Option<bool>,
    since_turn: SinceTurn,
}

/// Pictures of a screen that isn't shown leave this much memory, in bytes, for what comes and goes: two
/// frames for who watches from afar, answers and an update.
pub(crate) const SPARE: usize = 1_500_000;
/// With less than this they are let go.
pub(crate) const NEEDED: usize = 1_100_000;

/// What a host with two frames has in the other one.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum SinceTurn {
    /// The screen turned to was drawn ahead, and is about to be shown.
    Showing,
    /// It is shown, and the other frame still has the screen before.
    Shown,
    /// The frame before the last.
    Drawn,
}

impl<C: PanelColor> WallPanel<C> {
    /// A panel with nothing on it, on the screen `config` gives.
    pub fn new(config: Config) -> Self {
        let mut overlay = Overlay::default();
        overlay.keep_bar(config.keeps_bar);
        Self {
            size: Size::new(config.width, config.height),
            scale: config.scale(),
            font_scale: config.font_scale(),
            asked: (0, String::new(), 0, config.style.clone(), config.keeps_bar),
            client: WallClient::new(config),
            playing: None,
            swipe: Swipe::No,
            can_slide: false,
            slid: None,
            hold: Hold::No,
            marks: Marks::default(),
            is_late: false,
            glass: Glass::default(),
            documents: 0,
            overlay,
            picker: None,
            picked: None,
            picked_bar: None,
            set_up: None,
            host: String::new(),
            problem: String::new(),
            trouble: String::new(),
            line: String::new(),
            is_stale: true,
            cover: Cover::default(),
            drawn_document: None,
            shown_document: None,
            is_unshown: false,
            is_post_waiting: false,
            is_polling: false,
            has_pictures: false,
            now_ms: || 0,
            free: || usize::MAX,
            is_touched: || false,
            is_tight: false,
            left: None,
            loaded: BTreeMap::new(),
            ahead: [None, None],
            news: 0,
            prepared: [None; 2],
            going: None,
            gone: None,
            turned: None,
            since_turn: SinceTurn::Drawn,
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

    /// The view's screens that can't be shown, by id, with why: Home Assistant says so, or the design
    /// doesn't load. One that isn't on is known once [`check`](Self::check) has been at it.
    pub fn errors(&self) -> impl Iterator<Item = (&str, &str)> {
        let broken = self.client.designed().filter_map(|(screen, sha)| {
            let why = self.loaded.get(sha).filter(|why| !why.is_empty())?;
            Some((screen, why.as_str()))
        });
        self.client.errors().chain(broken)
    }

    /// Loads one of the view's designs that wasn't yet, and lets go of it again, for
    /// [`errors`](Self::errors) to know. Says whether there was one. It takes about as long as a
    /// frame, so the host calls it when it has nothing else to do.
    pub fn check(&mut self) -> bool {
        let client = &self.client;
        let next = client.designed().find_map(|(_, sha)| {
            let is_new = !self.loaded.contains_key(sha);
            Some((sha, client.design(sha).filter(|_| is_new)?))
        });
        let Some(design) = next else {
            return false;
        };
        let scales = [self.scale, self.font_scale];
        let playing = Playing::<C>::load(design, self.document_size(), scales, Vec::new());
        note(&mut self.loaded, design.0, &playing);
        self.client.screen_busy();
        true
    }

    /// What to do next about the network. See [`WallClient::step`].
    pub fn step(&mut self) -> Step {
        let step = self.client.step();
        self.is_polling = matches!(&step, Step::Request(request) if request.is_poll());
        if !matches!(&step, Step::Request(request) if request.method == Method::Post) {
            self.is_post_waiting = false;
            self.asked = self.place();
        }
        step
    }

    /// The host does something for the screen that the panel doesn't know of, such as copying a frame, or
    /// a finger that rests on it. Reports wait for that as they do for what is drawn: see
    /// [`WallClient::screen_busy`].
    pub fn screen_busy(&mut self) {
        self.client.screen_busy();
    }

    /// What to ask beside a poll that is held. See [`WallClient::report_beside`].
    pub fn report_beside(&mut self) -> Option<Request> {
        self.client.report_beside()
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
        if let Some(picker) = &mut self.picker {
            self.is_stale |= picker.renew(self.client.dashboards());
        }
    }

    /// Whether something waits that a poll the host is holding should give way to: a tap, another
    /// place or card style to fetch, designs of another height for the bar, a picture that isn't
    /// there yet, or the list of dashboards for somebody who looks at it. What the poll would have
    /// answered comes with the next one.
    pub fn is_waiting(&self) -> bool {
        self.is_post_waiting
            || self.asked != self.place()
            || self.is_polling
                && (self.client.is_picture_missing()
                    || self.client.is_report_waiting()
                    || self.client.is_list_due())
    }

    fn place(&self) -> (u32, String, usize, String, bool) {
        let (dashboard, _, view) = self.client.place();
        let style = self.client.style().into();
        let number = self.client.place_number();
        (
            number,
            dashboard.into(),
            view,
            style,
            self.client.keeps_bar(),
        )
    }

    /// Goes to the next screen or the one before.
    pub fn page(&mut self, forward: bool) {
        let values = self.client.here();
        let values = values.map(|(name, value)| (name, value.clone())).collect();
        self.going = Some((forward, values));
        self.client.page(forward);
        self.take_events();
        self.going = None;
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

    /// The card style that was just picked on the panel, once: keep it for the next start's
    /// [`Config::style`].
    pub fn picked_style(&mut self) -> Option<&'static str> {
        self.picked.take()
    }

    /// Whether the bar is to stay, once after that was changed on the panel: keep it for the next
    /// start's [`Config::keeps_bar`].
    pub fn picked_bar(&mut self) -> Option<bool> {
        self.picked_bar.take()
    }

    /// What Home Assistant has set for this panel, once after it changed: keep it for the next start's
    /// [`Config::set_up`].
    pub fn set_up(&mut self) -> Option<SetUp> {
        self.set_up.take()
    }

    /// How many pixels a dp is now, and how much larger text is than a design's own. Home Assistant can
    /// change both, and [`PanelFonts::for_scale`] has the fonts for them.
    pub fn scales(&self) -> [f32; 2] {
        [self.scale, self.font_scale]
    }

    /// Takes the answer to a posted frame. See [`WallClient::posted`].
    pub fn posted(&mut self, status: u16, body: &[u8]) -> bool {
        self.client.posted(status, body)
    }

    /// The document's size in pixels: the screen's, without a bar that stays.
    fn document_size(&self) -> Size {
        if !self.client.keeps_bar() {
            return self.size;
        }
        let [_, height] = self.size_dp();
        // As the bar's own top is rounded.
        let top = (height - BAR).max(1.0) * self.scale + 0.5;
        Size::new(self.size.width, top as u32)
    }

    /// Has the bar stay, or go again.
    fn keep_bar(&mut self, keeps_bar: bool) {
        self.overlay.keep_bar(keeps_bar);
        if keeps_bar {
            self.overlay.hide();
        } else {
            // For as long as after a tap, and once the cards have its room too.
            self.overlay.show();
            self.overlay.stay();
        }
        self.picked_bar = Some(keeps_bar);
        // They are as high as they were to be.
        self.forget_ahead();
        self.client.set_keeps_bar(keeps_bar);
        self.take_events();
    }

    /// Takes the card style, the bar and the size as Home Assistant has set them, for the host to keep
    /// too.
    fn configure(&mut self) {
        self.set_up = Some(self.client.set_up().clone());
        // What is on the screen was laid out for the last size: it goes on as it is, a little off, until
        // the new designs are here.
        [self.scale, self.font_scale] = self.client.scales();
        self.picked = known_style(self.client.style().as_bytes()).or(self.picked);
        let keeps_bar = self.client.keeps_bar();
        self.picked_bar = Some(keeps_bar);
        self.overlay.keep_bar(keeps_bar);
        // The list may have another as the one in use, and these are as high as they were to be.
        self.close_picker();
        self.forget_ahead();
        self.is_stale = true;
        self.shown_document = None;
    }

    /// The screen's size in dp.
    fn size_dp(&self) -> [f32; 2] {
        [self.size.width, self.size.height].map(|side| side as f32 / self.scale)
    }

    /// Opens a list over the screen.
    fn open_picker(&mut self, list: List) {
        self.overlay.hide();
        let in_use = in_use(&self.client, &list);
        self.picker = Some(Picker::new(list, self.size_dp(), self.font_scale, in_use));
        self.is_stale = true;
    }

    /// Closes the list, if one is open. The overlay it came from is there again.
    fn close_picker(&mut self) {
        if self.picker.take().is_some() {
            self.overlay.show();
            self.is_stale = true;
        }
    }

    /// Does what a touch on the list says.
    fn pick(&mut self, picked: Picked) {
        match picked {
            Picked::Kept => {}
            Picked::Turned => self.is_stale = true,
            Picked::Close => self.close_picker(),
            Picked::Style(style) => {
                self.close_picker();
                // The one in use too: the panel may have started in another than was picked last.
                self.picked = Some(style);
                if self.client.set_style(style) {
                    // For another try, once this one is on the screen.
                    self.overlay.stay();
                    self.take_events();
                }
            }
            Picked::Dashboard(path) => {
                self.close_picker();
                // The bar says where it goes, until that is here.
                self.overlay.leave();
                self.switch_dashboard(&path);
            }
        }
    }

    /// What can be touched from now on, once it is drawn.
    fn face(&self) -> Face {
        Face {
            document: self.documents,
            picker: self.picker.as_ref().map(Picker::face),
            has_bar: self.overlay.has_bar(),
        }
    }

    /// Takes that what the last [`draw`](Self::draw) left is on the glass, `at` this time in
    /// milliseconds or since longer. For a host that passes touches on with their time.
    pub fn shown(&mut self, at: u64) {
        self.glass.shows(self.face(), at);
    }

    /// Says that the host asks where the screens are with [`slide`](Self::slide).
    pub fn set_slides(&mut self, can_slide: bool) {
        self.can_slide = can_slide;
    }

    /// Where the screens are while a finger moves them, and until they have settled after that. The
    /// host then shows the frame on the glass and the target of [`prepare`](Self::prepare) for that way
    /// side by side, and neither draws nor shows anything else. `None`: it goes on as ever, which
    /// includes the turn to the other screen.
    ///
    /// Only a screen that is ready moves. To others, the page turns once the finger has gone far enough.
    pub fn slide(&mut self, time: Time) -> Option<Slide> {
        let [width, _] = self.size_dp();
        let place = self.swipe.slide(time.monotonic_ms, width);
        let (forward, far) = match place {
            Place::Aside { forward, far } => (forward, far),
            Place::Turned { .. } => {
                self.settled(place);
                return None;
            }
            // Once more, for the host to end it.
            Place::Still => (self.slid?.forward, 0.0),
        };
        let slide = Slide {
            forward,
            shift: ((far * self.scale) as u32).min(self.size.width),
            rows: self.document_size().height,
        };
        self.slid = (place != Place::Still).then_some(slide);
        self.client.screen_busy();
        Some(slide)
    }

    /// Turns the page if that is what the screens have settled to.
    fn settled(&mut self, place: Place) {
        if let Place::Turned { forward } = place {
            self.page(forward);
        }
    }

    /// Whether the screen that way is drawn, and can be shown beside this one.
    fn is_there(&self, forward: bool) -> bool {
        let ahead = self.ahead.get(usize::from(forward));
        let ahead = ahead
            .and_then(Option::as_ref)
            .filter(|ahead| ahead.playing.is_some() && ahead.line.is_some());
        self.can_slide
            && ahead.is_some_and(|ahead| {
                let beside = self.client.beside(forward);
                beside.is_some_and(|(sha, _)| sha == ahead.sha)
            })
    }

    /// Takes what the finger does now, in pixels.
    pub fn touch(&mut self, touch: TouchEvent) {
        self.settle_for(touch);
        self.follow(touch, None, false);
    }

    /// The same for what it did at a time that [`shown`](Self::shown) tells of too, such as while a
    /// frame was drawn. A finger that came down before what is now in its place was on the glass can
    /// only swipe, and so can one that came down nobody knows where: that is `None`.
    pub fn touch_at(&mut self, touch: TouchEvent, at: Option<u64>) {
        self.settle_for(touch);
        let [_, height] = self.size_dp();
        let y = touch.y / self.scale;
        let is_late = at.is_none_or(|at| self.glass.is_late(self.face(), y, height, at));
        self.follow(touch, at, is_late);
    }

    /// Another finger doesn't wait for the screens.
    fn settle_for(&mut self, touch: TouchEvent) {
        if touch.phase == TouchPhase::Down {
            let place = self.swipe.settle();
            self.settled(place);
        }
    }

    fn follow(&mut self, touch: TouchEvent, at: Option<u64>, is_late: bool) {
        self.client.touched();
        self.client.screen_busy();
        let touch = TouchEvent {
            x: touch.x / self.scale,
            y: touch.y / self.scale,
            ..touch
        };
        if touch.phase == TouchPhase::Down {
            self.is_late = is_late;
            if is_late {
                self.overlay.forget();
            }
        }
        if let Some(picker) = &mut self.picker {
            let picked = picker.follow(touch, self.is_late);
            return self.pick(picked);
        }
        let size = self.size_dp();
        let [width, _] = size;
        // A button is still there when the page above it has turned.
        let can_only_swipe = if self.is_late && !self.overlay.is_pressed() {
            self.overlay.forget();
            true
        } else {
            match self.overlay.follow(touch, size) {
                overlay::Touched::Kept => return,
                overlay::Touched::Button(button) => return self.press(button),
                overlay::Touched::Bar => true,
                overlay::Touched::Card => false,
            }
        };
        if touch.phase == TouchPhase::Down && !self.is_late && !self.overlay.is_pressed() {
            self.overlay.hide();
        }
        if !can_only_swipe && !self.hold.follow(touch, at) {
            return;
        }
        let is_there = [false, true].map(|forward| self.is_there(forward));
        let (playing, is_saved) = (&self.playing, self.client.is_saved());
        if touch.phase != TouchPhase::Down {
            self.marks.follow(touch);
        } else if let Some(area) = playing
            .as_ref()
            .filter(|_| !can_only_swipe && !is_saved)
            .and_then(|playing| playing.tapped(touch))
        {
            self.marks.down(area, touch);
        } else {
            self.marks.draw_now();
        }
        let is_dragging = || {
            let playing = playing.as_ref().filter(|_| !can_only_swipe && !is_saved);
            playing.is_some_and(|playing| {
                playing.touchable.follows_all || playing.takes(touch, |what| what != Takes::Tap)
            })
        };
        match self.swipe.follow(touch, width, is_dragging, is_there) {
            Touched::Kept => {}
            Touched::Slides => self.marks.drop_finger(),
            Touched::Page { forward } => {
                self.marks.drop_finger();
                self.page(forward);
            }
            Touched::Card(_) if can_only_swipe => {}
            // What was saved may not be so any more, so no card takes a tap. The line says that it
            // isn't connected.
            Touched::Card(_) if is_saved => {
                if touch.phase == TouchPhase::Up {
                    self.show_overlay(false);
                }
            }
            Touched::Card(start) => {
                if let Some(playing) = &mut self.playing {
                    for touch in start.into_iter().chain([touch]) {
                        playing.live.touch(touch);
                    }
                }
                let asked = self.post_actions();
                if touch.phase == TouchPhase::Up {
                    self.marks.up(asked != Asked::Refused);
                    self.show_overlay(asked != Asked::Nothing);
                }
            }
        }
        if matches!(touch.phase, TouchPhase::Up | TouchPhase::Cancel) {
            self.marks.drop_finger();
        }
    }

    /// Shows the overlay after a tap that did nothing.
    fn show_overlay(&mut self, is_answered: bool) {
        let Some(at) = self.overlay.tapped() else {
            return;
        };
        let is_saved = self.client.is_saved();
        let answers =
            |playing: &Playing<C>| !is_saved && playing.takes(at, |what| what != Takes::Scroll);
        if !is_answered && !self.playing.as_ref().is_some_and(answers) {
            self.overlay.show();
        }
    }

    /// Does what a button of the overlay says.
    fn press(&mut self, button: Button) {
        self.overlay.stay();
        match button {
            Button::Back => {
                self.overlay.leave();
                self.client.go_back();
                self.take_events();
            }
            Button::Previous => self.page(false),
            Button::Next => self.page(true),
            Button::Style => self.open_picker(List::Styles),
            Button::Dashboards => {
                // The finger could have been swiping.
                self.swipe.give_up();
                self.open_picker(List::Dashboards(self.client.dashboards().to_vec()));
                // It may be from when the panel started.
                self.client.refresh_dashboards();
            }
            Button::Keep => self.keep_bar(!self.client.keeps_bar()),
        }
    }

    /// What the overlay says of where the panel is.
    fn bar(&self) -> Bar {
        Bar {
            title: self.client.title().into(),
            at: self.client.page_number(),
            can_go_back: self.client.can_go_back(),
            has_previous: self.client.can_page(false),
            has_next: self.client.can_page(true),
            has_dashboards: {
                let now = self.client.place().0;
                let mut dashboards = self.client.dashboards().iter();
                dashboards.any(|(path, _)| path != now)
            },
        }
    }

    /// What of the document can be tapped, for the overlay.
    fn tappable(&self) -> Vec<touchable::Area> {
        let mut areas = Vec::new();
        if let Some(Playing {
            live, touchable, ..
        }) = &self.playing
            && !self.client.is_saved()
        {
            touchable.each(live, |what, area| {
                if what != Takes::Scroll {
                    areas.push(area);
                }
            });
        }
        areas
    }

    /// Asks for the details of what is under a finger that has been down since `start`. To the
    /// document the finger goes up, so that it says which of its actions is there. That one isn't run.
    fn open_details(&mut self, start: TouchEvent) {
        self.marks.drop_finger();
        self.post_actions();
        self.overlay.forget();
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

    /// Why a picture isn't shown, once for each, for the log.
    pub fn picture_problem(&mut self) -> Option<String> {
        self.playing.as_mut()?.pictures.problem.take()
    }

    /// What tells the time in milliseconds, to say how long a picture takes.
    pub fn set_clock(&mut self, now_ms: fn() -> u64) {
        self.now_ms = now_ms;
    }

    /// What tells how many bytes of memory are free, for pictures to be decoded before their screen is
    /// turned to. They are let go when it gets short.
    pub fn set_free(&mut self, free: fn() -> usize) {
        self.free = free;
    }

    /// What tells whether a finger has come down that the host hasn't passed on yet. A document is then
    /// not drawn to its end, and nothing of it is to be shown: [`mark`](Self::mark) goes before it. All
    /// of it is drawn after that.
    pub fn set_touched(&mut self, is_touched: fn() -> bool) {
        self.is_touched = is_touched;
    }

    /// The picture that was decoded before the last frame, once, for the log. One inside a design may
    /// have to wait for the others there.
    pub fn decoded_picture(&mut self) -> Option<DecodedPicture> {
        self.playing.as_mut()?.pictures.decoded.take()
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
    /// one before, 0 for neither. What is under a translucent colour is read back from it.
    ///
    /// # Errors
    ///
    /// Whatever `target` fails with.
    pub fn draw<D: ReadPixels<Color = C>, F: Fonts>(
        &mut self,
        time: Time,
        target: &mut D,
        fonts: &F,
        age: u8,
    ) -> Result<Frame, D::Error> {
        self.gone_from_glass(false);
        self.marks.undo(target)?;
        self.client.set_time(time.monotonic_ms);
        if let Some(picker) = &mut self.picker
            && picker.is_over(time.monotonic_ms)
        {
            self.picker = None;
            self.is_stale = true;
        }
        if let Some(picker) = &self.picker {
            let mut drawn = Drawn::new(target, &mut self.cover, Holds::Nothing);
            if core::mem::take(&mut self.is_stale) {
                let in_use = in_use(&self.client, picker.list());
                picker.draw(in_use, self.scale, &mut drawn, fonts)?;
                self.drawn_document = None;
            }
            return Ok(Frame {
                is_drawn: drawn.any,
                next: NextFrame::In(picker.wait(time.monotonic_ms)),
            });
        }
        if let Some(start) = self.hold.at(time.monotonic_ms) {
            self.open_details(start);
        }
        let mut cover = core::mem::take(&mut self.cover);
        let done = self.draw_document(time, target, fonts, age, &mut cover);
        self.cover = cover;
        done
    }

    fn draw_document<D: ReadPixels<Color = C>, F: Fonts>(
        &mut self,
        time: Time,
        target: &mut D,
        fonts: &F,
        age: u8,
        cover: &mut Cover<C>,
    ) -> Result<Frame, D::Error> {
        let scales = [self.scale, self.font_scale];
        // This frame was drawn ahead, and is right but for the overlay.
        let is_turned = self.since_turn == SinceTurn::Showing;
        let can_wait = !is_turned
            && self
                .marks
                .can_wait(time.monotonic_ms, self.client.is_behind());
        if can_wait {
            let mut is_drawn = false;
            if !cover.is_two && self.drawn_document == Some(self.documents) {
                let wanted = self.patches(time, false, fonts);
                let (height, how) = (self.document_height(), (scales, true));
                is_drawn = cover.paint_drawn(wanted, height, how, target, fonts)?;
            }
            return Ok(Frame {
                is_drawn,
                next: NextFrame::In(marks::COMES_ROUND),
            });
        }
        let is_stale = core::mem::take(&mut self.is_stale);
        // A host that has made its other frame the same since says 1.
        let age = if self.since_turn == SinceTurn::Shown && age != 1 {
            0
        } else {
            age
        };
        let holds = match age {
            0 => Holds::Nothing,
            _ if is_turned || !cover.is_two => Holds::Own,
            1 => Holds::Glass,
            _ => Holds::Older,
        };
        let mut drawn = Drawn::new(target, cover, holds);
        let mut next = NextFrame::Idle;
        if let Some(playing) = &mut self.playing {
            if is_stale {
                playing.live.redraw();
            }
            // What was drawn ahead is shown before one is decoded.
            if self.has_pictures && self.since_turn != SinceTurn::Showing {
                let Playing { live, pictures, .. } = playing;
                // What is shown goes before what may be.
                if pictures.room_for_next(live).saturating_add(NEEDED) > (self.free)() {
                    self.ahead = [None, None];
                    self.prepared = [None; 2];
                    self.gone = None;
                    self.left = None;
                    self.is_tight = true;
                }
                let (client, now_ms) = (Some(&mut self.client), self.now_ms);
                let step = pictures.add_one(live, client, now_ms, STEP_MS);
                self.has_pictures = step != Decoding::Nothing;
            }
            let mut stopping = Stopping {
                on: &mut drawn,
                // What was drawn ahead is shown in any case.
                stops: if is_turned { || false } else { self.is_touched },
            };
            next = match playing.live.step_blending(time, &mut stopping, fonts, age) {
                Ok(next) => next,
                Err(Stop::Failed(error)) => return Err(error),
                Err(Stop::Touched) => {
                    self.is_stale = true;
                    self.client.screen_busy();
                    return Ok(Frame {
                        is_drawn: false,
                        next: NextFrame::Now,
                    });
                }
            };
            // Now it is known how large they are. The frame is shown before one is decoded.
            self.has_pictures |= drawn.any && playing.live.pictures().next().is_some();
            if self.has_pictures {
                next = NextFrame::Now;
            }
            self.post_actions();
        } else if is_stale {
            drawn.clear(C::from_rgb8(0, 0, 0))?;
        }
        let (is_new, bottom) = (drawn.any, drawn.bottom);
        let height = self.document_height();
        if is_new {
            if is_stale || bottom > height as i32 {
                cover.forget_apart();
            }
            if !self.overlay.keeps_bar() {
                self.clear_below(target)?;
            }
        }
        // The document knows nothing of these, so each frame it draws needs them again. Without one,
        // they go on the glass, if there are two.
        let wanted = self.patches(time, is_new, fonts);
        let mut is_drawn = is_new;
        if is_new || is_turned || !cover.is_two {
            // One drawn ahead may be on the glass already, beside the last one.
            let how = (scales, !is_new);
            is_drawn |= cover.paint_drawn(wanted, height, how, target, fonts)?;
        } else if self.is_on_glass() && !cover.is_shown(&wanted) {
            next = NextFrame::Now;
        }
        if is_drawn || is_turned {
            self.is_unshown = true;
            self.drawn_document = Some(self.documents);
        }
        if is_drawn {
            let now = Some(time.monotonic_ms);
            self.marks.paint(Which::Drawn, target, self.scale, now)?;
        }
        if is_drawn || is_turned || self.has_pictures {
            self.client.screen_busy();
        }
        self.since_turn = match self.since_turn {
            SinceTurn::Showing => SinceTurn::Shown,
            SinceTurn::Shown if !is_drawn => SinceTurn::Shown,
            _ => SinceTurn::Drawn,
        };
        // A finger that doesn't move brings no touches, so the host has to come round for it.
        let now = time.monotonic_ms;
        let waits = [
            self.hold.wait(now),
            self.overlay.wait(now),
            self.marks.wait(now),
        ];
        for wait in waits.into_iter().flatten() {
            next = match next {
                NextFrame::Now => NextFrame::Now,
                NextFrame::In(ms) => NextFrame::In(ms.min(wait)),
                NextFrame::Idle => NextFrame::In(wait),
            };
        }
        Ok(Frame { is_drawn, next })
    }

    /// What is to be on top of the document now. `is_new` if that was just drawn.
    fn patches<F: Fonts>(&mut self, time: Time, is_new: bool, fonts: &F) -> Vec<Patch> {
        self.overlay.expire(time.monotonic_ms);
        if self.overlay.has_bar() {
            let bar = self.bar();
            self.overlay.say(bar);
        }
        if self.overlay.needs_outline() || is_new && self.overlay.is_out() {
            let areas = self.tappable();
            self.overlay.outline(areas);
        }
        let mut patches = self.overlay.patches(self.size, self.scale);
        let bar = if self.overlay.has_bar() { BAR } else { 0.0 };
        let scales = [self.scale, self.font_scale];
        patches.extend(line_patch(self.status(), scales, bar, self.size, fonts));
        patches
    }

    /// How much of the screen the document takes, in pixels.
    fn document_height(&self) -> u32 {
        let playing = self.playing.as_ref();
        playing.map_or(self.size.height, |playing| playing.height)
    }

    /// Whether the document is on the glass, and nothing else: what is on top of it can change there.
    fn is_on_glass(&self) -> bool {
        self.picker.is_none()
            && self.slid.is_none()
            && self.since_turn != SinceTurn::Showing
            && self.shown_document == Some(self.documents)
    }

    /// Marks what a finger is on or has tapped, in the frame that is `shown`: a document takes too long
    /// to draw for somebody who waits to see whether the panel felt it. The bar, the outlines and the
    /// status line come and go there too. True if anything changed.
    ///
    /// A host calls it right after it has passed touches on, and before it draws. One with two frames
    /// also says when they have changed places, with [`swapped`](Self::swapped), and doesn't copy one
    /// to the other while this [`is_marked`](Self::is_marked). One with a single frame calls
    /// [`mark_drawn`](Self::mark_drawn) after it has drawn instead.
    ///
    /// # Errors
    ///
    /// Whatever `shown` fails with.
    pub fn mark<D: ReadPixels<Color = C>, F: Fonts>(
        &mut self,
        time: Time,
        shown: &mut D,
        fonts: &F,
    ) -> Result<bool, D::Error> {
        let mut is_new = false;
        if self.is_on_glass() {
            let wanted = self.patches(time, false, fonts);
            if !self.cover.is_shown(&wanted) {
                // They are on top of that.
                self.marks.lift(shown)?;
                let (height, scales) = (self.document_height(), [self.scale, self.font_scale]);
                is_new = (self.cover).paint_shown(wanted, height, scales, shown, fonts)?;
                self.client.screen_busy();
            }
        }
        Ok(self.mark_in(Which::Shown, time, shown)? || is_new)
    }

    /// The same for a host with a single frame, which it shows as it is drawn.
    ///
    /// # Errors
    ///
    /// Whatever `target` fails with.
    pub fn mark_drawn<D: ReadPixels<Color = C>>(
        &mut self,
        time: Time,
        target: &mut D,
    ) -> Result<bool, D::Error> {
        self.mark_in(Which::Drawn, time, target)
    }

    fn mark_in<D: ReadPixels<Color = C>>(
        &mut self,
        which: Which,
        time: Time,
        frame: &mut D,
    ) -> Result<bool, D::Error> {
        // A list is over all of it.
        let now = self.picker.is_none().then_some(time.monotonic_ms);
        let is_new = self.marks.paint(which, frame, self.scale, now)?;
        if is_new {
            self.client.screen_busy();
        }
        Ok(is_new)
    }

    /// Whether the frame on the glass is marked, so that it isn't what the document has drawn.
    pub fn is_marked(&self) -> bool {
        self.marks.is_any()
    }

    /// The same of the frame that was drawn last, for a host with a single one.
    pub fn is_drawn_marked(&self) -> bool {
        self.marks.is_any_drawn()
    }

    /// The frame that was drawn is on the glass now, and `next` the one to draw on.
    ///
    /// # Errors
    ///
    /// Whatever `next` fails with.
    pub fn swapped<D: DrawTarget<Color = C>>(&mut self, next: &mut D) -> Result<(), D::Error> {
        self.shown_document = self.drawn_document;
        self.is_unshown = false;
        self.gone_from_glass(true);
        self.marks.swapped(next)?;
        self.cover.swapped(next)
    }

    /// Clears what a document leaves free that was made for the room above the bar, when the bar has
    /// gone and another one has yet to come.
    fn clear_below<D: DrawTarget<Color = C>>(&self, target: &mut D) -> Result<(), D::Error> {
        let Some(playing) = &self.playing else {
            return Ok(());
        };
        let from = playing.height;
        let height = self.size.height.saturating_sub(from);
        if height == 0 {
            return Ok(());
        }
        let below = Rectangle::new(
            Point::new(0, from as i32),
            Size::new(self.size.width, height),
        );
        target.fill_solid(&below, C::from_rgb8(0, 0, 0))
    }

    fn take_events(&mut self) {
        self.news = self.news.wrapping_add(1);
        let client = &self.client;
        self.loaded
            .retain(|sha, _| client.designed().any(|(_, design)| design == sha));
        // Values come before the document they are for.
        let mut values: Vec<(String, Value)> = Vec::new();
        while let Some(event) = self.client.event() {
            match event {
                Event::Set { name, value } => values.push((name, value)),
                Event::Show { design, .. } => self.show(&design, core::mem::take(&mut values)),
                Event::Nothing => self.clear(),
                Event::Picture => self.has_pictures = true,
                Event::Tapped(is_done) => self.marks.answered(is_done),
                Event::Configured => self.configure(),
                Event::Status(status) => self.set_line(|panel| panel.trouble = status),
            }
        }
        if let Some(Playing { live, slots, .. }) = &mut self.playing {
            slots.push(live, values);
        }
        // They may not be the saved ones any more.
        self.set_line(|_| {});
    }

    /// Takes the document off the screen.
    fn clear(&mut self) {
        self.gone = None;
        // A finger still down was on what goes.
        if matches!(self.hold, Hold::Maybe(..)) {
            self.hold = Hold::No;
        }
        self.is_late = true;
        // The next frame is shown in the place of both.
        self.swipe.stop();
        self.slid = None;
        self.documents = self.documents.wrapping_add(1);
        self.leave();
        self.is_stale = true;
        self.turned = None;
        self.since_turn = SinceTurn::Drawn;
        self.problem.clear();
        self.overlay.design_changed();
        self.marks.clear();
    }

    /// Takes the document away, and keeps its pictures if there is room, as somebody may turn back.
    fn leave(&mut self) {
        self.left = None;
        let Some(Playing {
            sha,
            mut live,
            mut pictures,
            ..
        }) = self.playing.take()
        else {
            return;
        };
        let inside = pictures.take(&mut live);
        drop((live, pictures));
        if !inside.is_empty() && (self.free)() >= SPARE {
            self.left = Some((sha, inside));
        }
    }

    /// The pictures of this design, if they were kept.
    pub(crate) fn take_left(&mut self, sha: &str) -> Inside<C> {
        let left = self.left.take_if(|(of, _)| of == sha);
        left.map(|(_, inside)| inside).unwrap_or_default()
    }

    fn show(&mut self, sha: &str, values: Vec<(String, Value)>) {
        // The old one goes first: there may not be room for both.
        let inside = self.take_left(sha);
        let gone = self.turn_away(sha);
        self.clear();
        self.gone = gone;
        self.is_tight = false;
        let size = self.document_size();
        let problem = if let Some((mut ready, new)) = self.take_ahead(sha, &values) {
            ready.slots.push(&mut ready.live, new);
            // A camera's aren't decoded ahead.
            self.has_pictures = true;
            self.playing = Some(ready);
            String::new()
        } else {
            let document = self.client.design(sha).unwrap_or_default();
            let playing =
                Playing::load((sha, document), size, [self.scale, self.font_scale], values);
            note(&mut self.loaded, sha, &playing);
            match playing {
                Ok(mut playing) => {
                    playing.pictures.give(&mut playing.live, inside);
                    self.playing = Some(playing);
                    String::new()
                }
                Err(problem) => problem,
            }
        };
        // It isn't drawn ahead.
        self.is_stale |= self.picker.is_some();
        self.set_line(|panel| panel.problem = problem);
    }

    /// Posts what the document asks for.
    fn post_actions(&mut self) -> Asked {
        let mut asked = Asked::Nothing;
        let Some(playing) = &mut self.playing else {
            return asked;
        };
        while let Some(action) = playing.live.next_host_action() {
            if !is_ours(&action.target) {
                asked = asked.max(Asked::Something);
            } else if self.client.tap(&action.value.to_string()) {
                asked = asked.max(Asked::Something);
                self.marks.sends();
                self.is_post_waiting = self.client.is_post_waiting();
            } else {
                asked = Asked::Refused;
            }
        }
        asked
    }

    fn set_line(&mut self, change: impl FnOnce(&mut Self)) {
        change(self);
        self.line = self.make_line();
    }
}

/// Which of a list is in use, by its id.
fn in_use<'a>(client: &'a WallClient, list: &List) -> &'a str {
    match list {
        List::Styles => client.style(),
        List::Dashboards(_) => client.place().0,
    }
}

/// Keeps whether a design loads.
fn note<C>(loaded: &mut BTreeMap<String, String>, sha: &str, playing: &Result<Playing<C>, String>) {
    let why = playing.as_ref().err().cloned().unwrap_or_default();
    loaded.insert(sha.into(), why);
}

/// The status along the bottom, or over a bar of this height there.
pub(crate) fn line_patch<F: Fonts>(
    line: &str,
    [scale, font_scale]: Scales,
    bar: f32,
    screen: Size,
    fonts: &F,
) -> Option<Patch> {
    if line.is_empty() {
        return None;
    }
    let metrics = fonts.metrics(&overlay::font(LINE_SIZE * scale * font_scale));
    let height = (metrics.ascent + metrics.descent) as u32;
    let room = height.saturating_add((2.0 * LINE_GAP * scale) as u32);
    let bottom = screen.height.saturating_sub((bar * scale) as u32);
    let top = bottom.saturating_sub(room);
    let size = Size::new(screen.width, bottom.saturating_sub(top));
    Some(Patch {
        area: Rectangle::new(Point::new(0, top as i32), size),
        look: Look::Line(line.into()),
    })
}

/// Writes it there, as much of it as fits.
pub(crate) fn write_line<D: DrawTarget<Color: PanelColor>, F: Fonts>(
    line: &str,
    area: Rectangle,
    [scale, font_scale]: Scales,
    target: &mut D,
    fonts: &F,
) -> Result<(), D::Error> {
    let font = overlay::font(LINE_SIZE * scale * font_scale);
    let gap = LINE_GAP * scale;
    target.fill_solid(&area, D::Color::from_rgb8(0x20, 0x20, 0x20))?;
    let across = [2.0 * gap, area.size.width as f32];
    let baseline = area.top_left.y as f32 + gap + fonts.metrics(&font).ascent;
    overlay::write(line, &font, across, baseline, target, fonts)
}

fn is_ours(target: &HostTarget) -> bool {
    matches!(target, HostTarget::Name(name) if name == ACTION)
}
