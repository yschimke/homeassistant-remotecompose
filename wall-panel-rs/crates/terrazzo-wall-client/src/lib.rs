//! A client for the [wall display API](../../../../docs/architecture/wall-display-api.md): one
//! dashboard view's screens, their designs (`.rc`, kept by sha) and live named values.
//!
//! It does no I/O. [`WallClient::step`] says which request to make, or how long to wait, and
//! [`WallClient::handle`] takes the answer and queues [`Event`]s for the player. So the same code
//! runs over a blocking HTTP client, an async one on a microcontroller, and a script in a test.
//!
//! After a restart, [`WallClient::restore`] shows the pages that [`WallClient::saved`] gave before
//! it, until Home Assistant answers. Until then nothing can be tapped.
//!
//! The C++ client in `wall-client/` is the fuller one: this has no settings screen but only
//! [`WallClient::set_style`] and [`WallClient::set_keeps_bar`], and fetches nothing ahead of a switch.
#![no_std]
extern crate alloc;

mod api;
mod panel;
mod pictures;
mod saved;
mod styles;

use alloc::collections::{BTreeMap, BTreeSet, VecDeque};
use alloc::format;
use alloc::string::{String, ToString};
use alloc::vec::Vec;

pub use panel::Identity;
use panel::{Reports, Visit};
use pictures::{Key, Pictures};
pub use saved::{Save, Saver, fitting};
use saved::{Saved, SavedScreen};
pub use styles::{Kept, RECOMMENDED, STYLES, SetUp, known_style};

use api::{Action, ActionAnswer, CardAnswer, Dashboards, Held, HeldAnswer, Layout, Told, Values};

const API: &str = "/api/terrazzo/wall/v1";
/// `wait: 0` polls this often.
const TIMER_MS: u32 = 30_000;
/// How long after a poll the next one is while somebody watches the screen from afar. None is held
/// then, so that the same connection has room for the screen.
const WATCHED_MS: u32 = 200;
const FIRST_BACKOFF_MS: u32 = 2_500;
const MAX_BACKOFF_MS: u32 = 60_000;
const SHORT_TIMEOUT_MS: u32 = 15_000;
/// Home Assistant asks the camera first. Meanwhile there are no other values.
const PICTURE_TIMEOUT_MS: u32 = 10_000;
/// Half a megabyte, the most a design may have, takes 25 s on poor Wi-Fi.
const DESIGN_TIMEOUT_MS: u32 = 40_000;
/// How the values name where a slot's picture is.
const PICTURE: &str = ".picture_url";
const TAP_TIMEOUT_MS: u32 = 10_000;
/// What the dashboards with one entity's details start with. The server makes them, and lists none.
const DETAILS: &str = "terrazzo-details.";
/// The view a details dashboard's Back button goes to. There is none: it is the way back.
const BACK: &str = "back";
/// How high the panel's bar is, in dp: what [`Config::keeps_bar`] takes off a design's height.
pub const BAR_DP: u32 = 48;

/// A [layout](Config::layout): as many cards as fit, each as tall as it needs.
pub const COMPACT: &str = "compact";

/// A [layout](Config::layout): screens filled with large cards.
pub const RICH: &str = "rich";
/// How many places the way back has. The oldest goes first.
const WAY_BACK: usize = 8;

/// What the panel shows, and how it wants its designs made.
#[derive(Clone, Debug)]
pub struct Config {
    /// A dashboard's `url_path`, or `default` for the one Home Assistant marks as default.
    pub dashboard: String,
    /// The view's index in the dashboard.
    pub view: usize,
    /// The card look: an `HaUberTheme` id.
    pub style: String,
    /// Light text on a dark background.
    pub dark: bool,
    /// What is behind each card, as `rrggbb`. Only the `home-assistant` style lets a panel choose.
    pub card_background: Option<String>,
    /// How long the server holds a poll when nothing changed, 0 to 55 s. 0 polls on a timer.
    pub wait_s: u32,
    /// The screen's width in pixels.
    pub width: u32,
    /// The screen's height in pixels.
    pub height: u32,
    /// How many pixels a dp is: at 2, a screen shows half as much across and down, twice as large.
    /// One that is no number above 0 counts as 1. Read it with [`scale`](Self::scale).
    pub scale: f32,
    /// How much larger text is than a design's own, on top of the scale: at a scale of 1.5, 4/3 draws
    /// text at twice its size. The design server lays designs out for it. One that is no number above
    /// 0 counts as 1. Read it with [`font_scale`](Self::font_scale).
    pub font_scale: f32,
    /// How cards are laid out on a screen: [`COMPACT`], or [`RICH`], which fills screens with large cards
    /// (a thermostat's dial with its buttons, a sensor's graph). A dashboard, view, section or card that
    /// chooses its own (`terrazzo_layout`) keeps it. Read it with [`layout`](Self::layout).
    pub layout: String,
    /// The panel's bar stays below the cards, so that designs are [`BAR_DP`] lower than the screen.
    pub keeps_bar: bool,
    /// What the player can play, by the design server's name for it.
    pub profile: String,
    /// The most memory designs may take. Those not on the view in use go first.
    pub design_bytes: usize,
    /// What Home Assistant had set before this start. It goes before what is above.
    pub set_up: SetUp,
    /// Who the panel is to Home Assistant, which can then set it up and have it show things. `None`:
    /// it doesn't say.
    pub identity: Option<Identity>,
}

impl Default for Config {
    fn default() -> Self {
        Self {
            dashboard: "default".into(),
            view: 0,
            style: "home-assistant".into(),
            dark: true,
            card_background: Some("000000".into()),
            wait_s: 25,
            width: 800,
            height: 480,
            scale: 1.0,
            font_scale: 1.0,
            layout: COMPACT.into(),
            keeps_bar: false,
            profile: "androidx".into(),
            design_bytes: 1024 * 1024,
            set_up: SetUp::default(),
            identity: None,
        }
    }
}

impl Config {
    /// How many pixels a dp is.
    pub fn scale(&self) -> f32 {
        factor(self.set_up.scale.unwrap_or(self.scale))
    }

    /// How much larger text is than a design's own.
    pub fn font_scale(&self) -> f32 {
        factor(self.set_up.font_scale.unwrap_or(self.font_scale))
    }

    /// How cards are laid out on a screen. One that this build doesn't know counts as not set.
    pub fn layout(&self) -> &str {
        let set = self.set_up.layout.as_deref();
        set.filter(|layout| [COMPACT, RICH].contains(layout))
            .unwrap_or(&self.layout)
    }

    /// The dashboard to start on, or `default`.
    fn start(&self) -> &str {
        self.set_up.start.as_deref().unwrap_or(&self.dashboard)
    }

    /// The size of each design's canvas in whole dp: the screen's, without the bar if it stays.
    fn size_dp(&self) -> [u32; 2] {
        let [width, height] =
            [self.width, self.height].map(|pixels| (pixels as f32 / self.scale()) as u32);
        let bar = if self.keeps_bar { BAR_DP } else { 0 };
        [width, height.saturating_sub(bar).max(1)]
    }
}

/// A number to multiply by, or 1 for one that can't be.
fn factor(number: f32) -> f32 {
    if number > 0.0 && number.is_finite() {
        number
    } else {
        1.0
    }
}

/// How a request is made.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Method {
    /// With no body.
    Get,
    /// With a JSON body.
    Post,
}

/// A request to Home Assistant. [`path`](Self::path) is under its base URL, and the host adds
/// `Authorization: Bearer <token>`.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Request {
    /// How to ask.
    pub method: Method,
    /// Where, with its query.
    pub path: String,
    /// The JSON to post. Empty for a GET.
    pub body: String,
    /// How long the answer may take: a held poll's is long.
    pub timeout_ms: u32,
    kind: Kind,
    /// The place it was made for: an answer for a place since left is dropped.
    place: u32,
}

impl Request {
    /// What it asks for, for a log.
    pub fn what(&self) -> String {
        match &self.kind {
            Kind::Dashboards => "dashboards".into(),
            Kind::Layout => "layout".into(),
            Kind::Values => "values".into(),
            Kind::Design(sha) => format!("design {}", short(sha)),
            Kind::Tap => "tap".into(),
            Kind::Hold => "details".into(),
            Kind::Report => "report".into(),
            Kind::Picture(key, _) => {
                format!("picture {} {}x{}", key.slot, key.width, key.height)
            }
        }
    }

    /// Whether it only tells who the panel is and what it shows: nobody waits for that.
    pub fn is_report(&self) -> bool {
        self.kind == Kind::Report
    }

    /// Whether it only asks for what has changed: a panel makes this one all the time.
    pub fn is_poll(&self) -> bool {
        self.kind == Kind::Values
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
enum Kind {
    Dashboards,
    Layout,
    Values,
    Design(String),
    Tap,
    Hold,
    /// Who the panel is, and what it shows.
    Report,
    /// With the address it was asked for at.
    Picture(Key, String),
}

/// A slot's value, in the type the document declares it with.
#[derive(Clone, Debug, PartialEq)]
pub enum Value {
    /// On or off.
    Bool(bool),
    /// A whole number.
    Int(i64),
    /// NaN is a number with no JSON form, such as an unavailable reading.
    Float(f64),
    /// Text, already formatted for the reader.
    Text(String),
}

impl Value {
    /// Equal, with NaN the same as NaN: a reading that stays unavailable hasn't changed.
    pub fn is_same(&self, other: &Self) -> bool {
        match (self, other) {
            (Self::Float(a), Self::Float(b)) => a == b || (a.is_nan() && b.is_nan()),
            _ => self == other,
        }
    }
}

/// Something for the player to do.
#[derive(Clone, Debug, PartialEq)]
pub enum Event {
    /// Push a value into the document on screen, or into the next one shown: a new design's values
    /// come before its [`Show`](Event::Show), so its first frame is live.
    Set {
        /// The slot, as the document declares it.
        name: String,
        /// Its new value.
        value: Value,
    },
    /// Play [`WallClient::design`] of this sha.
    Show {
        /// The screen's id: a tap belongs to it.
        screen: String,
        /// The design's sha.
        design: String,
    },
    /// The view has no screens now, or all are hidden: what is on goes.
    Nothing,
    /// [`WallClient::picture`] has another picture for the document on screen.
    Picture,
    /// Home Assistant set the card style, or whether the bar stays: [`WallClient::style`] and
    /// [`WallClient::keeps_bar`] have them. Keep them for the next start.
    Configured,
    /// A tap has its answer, in the order they were made: whether Home Assistant did what it asks.
    Tapped(bool),
    /// One line for a banner or the log. Empty: all is well.
    Status(String),
}

/// What the host does next.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Step {
    /// Make this request and give its answer to [`WallClient::handle`].
    Request(Request),
    /// Ask again after this many milliseconds, or at once after a tap or a switch.
    WaitMs(u32),
}

#[derive(Clone, Debug, Default)]
struct Screen {
    id: String,
    design: String,
    path: String,
    error: String,
    hidden: bool,
    values: BTreeMap<String, Value>,
    /// Where each slot's picture is.
    pictures: BTreeMap<String, String>,
}

impl Screen {
    fn shows(&self) -> bool {
        !self.hidden && self.error.is_empty()
    }
}

/// Somewhere to go back to.
#[derive(Clone, Debug)]
struct Place {
    dashboard: String,
    view: usize,
    screen: String,
}

/// One panel's place in Home Assistant, and what is on its screen.
pub struct WallClient {
    config: Config,
    events: VecDeque<Event>,
    /// Taps wait here for the host to come round: they go before the next poll.
    taps: VecDeque<Request>,
    dashboards: Vec<(String, String)>,
    /// Somebody looks at that list, so it is asked for again.
    is_list_due: bool,
    dashboard: String,
    /// Each view's title and path.
    views: Vec<(String, String)>,
    /// The views paging leaves out: only a tap goes there.
    subviews: Vec<usize>,
    /// Paged back into this view: its last screen comes first.
    from_end: bool,
    /// Where the taps that led here came from, the last one last.
    way_back: Vec<Place>,
    /// Go to this view of the dashboard, by its path, once its layout is here.
    wanted_view: String,
    /// Show this screen of the view first, if it is still there.
    wanted_screen: String,
    etag: String,
    relayout: bool,
    cursor: String,
    screens: Vec<Screen>,
    /// Cards on no screen, by id, with their type.
    left_out: Vec<(String, String)>,
    current: usize,
    /// The design on screen: while it holds, a change is only its values.
    shown: String,
    designs: BTreeMap<String, Vec<u8>>,
    /// Designs that failed this round. They're asked for again after the back-off.
    failed: Vec<String>,
    place: u32,
    /// The same, and another for each screen turned to within it.
    turns: u32,
    failures: u32,
    wait_ms: u32,
    /// `wait: 0`: the next poll waits for the timer.
    paused: bool,
    /// A tap was answered, and the values weren't asked for since.
    is_tapped: bool,
    /// Nor did they come since.
    is_behind: bool,
    status: String,
    pictures: Pictures,
    /// The host's clock.
    now_ms: u64,
    /// What is on screen is from before a restart.
    is_saved: bool,
    /// The dashboard and view a panel starts with.
    first: String,
    start: usize,
    reports: Reports,
    /// What Home Assistant has the panel show for a while.
    visit: Option<Visit>,
    /// Until when somebody watches the screen from afar.
    watched_until_ms: u64,
}

impl WallClient {
    /// A panel that has yet to ask for anything.
    pub fn new(mut config: Config) -> Self {
        config.wait_s = config.wait_s.min(55);
        let start = config.view;
        Self {
            config,
            events: VecDeque::new(),
            taps: VecDeque::new(),
            dashboards: Vec::new(),
            is_list_due: false,
            dashboard: String::new(),
            views: Vec::new(),
            subviews: Vec::new(),
            from_end: false,
            way_back: Vec::new(),
            wanted_view: String::new(),
            wanted_screen: String::new(),
            etag: String::new(),
            relayout: true,
            cursor: String::new(),
            screens: Vec::new(),
            left_out: Vec::new(),
            current: 0,
            shown: String::new(),
            designs: BTreeMap::new(),
            failed: Vec::new(),
            place: 0,
            turns: 0,
            failures: 0,
            wait_ms: 0,
            paused: false,
            is_tapped: false,
            is_behind: false,
            status: String::new(),
            pictures: Pictures::default(),
            now_ms: 0,
            watched_until_ms: 0,
            is_saved: false,
            first: String::new(),
            start,
            reports: Reports::default(),
            visit: None,
        }
    }

    /// Tells the time, in milliseconds since some moment: a picture is asked for again when it is a
    /// minute old. Call it before [`step`](Self::step) and [`picture`](Self::picture).
    pub fn set_time(&mut self, now_ms: u64) {
        self.now_ms = now_ms;
        self.end_visit();
        self.look_for_news();
    }

    /// The JPEG for a picture of the document on screen, with a number that is another one for
    /// another picture. `url` is what the document calls it, and `width` and `height` are the pixels
    /// it fills. `None` until it is here: asking for it has it fetched.
    pub fn picture(&mut self, url: &str, width: u32, height: u32) -> Option<(u32, &[u8])> {
        let key = Key {
            screen: self.screen()?.into(),
            slot: pictures::slot(url)?.into(),
            width,
            height,
        };
        self.pictures.see(key, self.now_ms)
    }

    /// Whether a picture on screen has yet to be asked for. A poll the host is holding should give
    /// way to that.
    pub fn is_picture_missing(&self) -> bool {
        !self.is_saved
            && self.screens.get(self.current).is_some_and(|now| {
                let address = |slot: &str| now.pictures.get(slot).map(String::as_str);
                self.pictures.is_missing(&now.id, self.now_ms, address)
            })
    }

    fn due_picture(&self) -> Option<Step> {
        let now = self.screens.get(self.current)?;
        let address = |slot: &str| now.pictures.get(slot).map(String::as_str);
        let (key, address) = self.pictures.due(&now.id, self.now_ms, address)?;
        let path = pictures::path(address, key.width, key.height);
        let kind = Kind::Picture(key.clone(), address.into());
        Some(self.get(kind, path, PICTURE_TIMEOUT_MS))
    }

    /// Whether what is on screen was saved before a restart: Home Assistant has yet to answer.
    pub fn is_saved(&self) -> bool {
        self.is_saved
    }

    /// The first view as it is now, to give to [`restore`](Self::restore) after a restart. A
    /// [`Saver`] says when, and has its designs. `None` while another view is
    /// on, or some of it has yet to come. `home` is what else must be the same for it to be shown
    /// again, such as the server's address.
    ///
    /// The text has the home's states in it, but no picture and no token.
    pub fn saved(&self, home: &str) -> Option<String> {
        let is_first = self.dashboard == self.first && self.config.view == self.start;
        if self.is_saved || !is_first || self.cursor.is_empty() || self.relayout {
            return None;
        }
        let shown = || self.screens.iter().filter(|screen| screen.shows());
        let is_whole = |s: &Screen| self.designs.contains_key(&s.design);
        if shown().next().is_none() || !shown().all(is_whole) {
            return None;
        }
        let screens = shown().map(|screen| SavedScreen {
            id: screen.id.clone(),
            design: screen.design.clone(),
            values: screen
                .values
                .iter()
                .map(|(name, value)| (name.clone(), saved::json(value)))
                .collect(),
        });
        serde_json::to_string(&Saved {
            format: saved::FORMAT,
            asked: self.asked(home),
            screens: screens.collect(),
        })
        .ok()
    }

    /// The shas of the view's designs, each once, those of its first pages first.
    pub fn designs(&self) -> impl Iterator<Item = &str> {
        let mut seen = BTreeSet::new();
        let shown = self.screens.iter().filter(|screen| screen.shows());
        let shas = shown.map(|screen| screen.design.as_str());
        shas.filter(move |sha| seen.insert(*sha))
    }

    /// Shows what [`saved`](Self::saved) gave before a restart, until Home Assistant answers. A
    /// screen whose design isn't among `designs`, as a [`Save`] has them, is left out. False if nothing of it can be
    /// shown, or it was saved for another view, size or home. Call it before the first
    /// [`step`](Self::step).
    pub fn restore(&mut self, home: &str, saved: &[u8], designs: &[u8]) -> bool {
        let Ok(saved) = serde_json::from_slice::<Saved>(saved) else {
            return false;
        };
        if saved.format != saved::FORMAT || saved.asked != self.asked(home) {
            return false;
        }
        let designs = saved::unpack(designs);
        let screens = saved.screens.into_iter();
        self.screens = screens
            .filter(|screen| designs.contains_key(&screen.design))
            .map(|screen| Screen {
                id: screen.id,
                design: screen.design,
                values: screen
                    .values
                    .into_iter()
                    .filter_map(|(name, value)| Some((name, api::value(value)?)))
                    .collect(),
                ..Screen::default()
            })
            .collect();
        self.designs = designs;
        self.is_saved = !self.screens.is_empty();
        self.show();
        self.is_saved
    }

    /// What decides which screens there are, and how they look.
    fn asked(&self, home: &str) -> String {
        let c = &self.config;
        let what = self.values_query(c.start(), self.start, "", 0);
        format!("{home}{what}")
    }

    /// What to do now. Each wait is given once: after it, ask again.
    pub fn step(&mut self) -> Step {
        if let Some(tap) = self.taps.pop_front() {
            return Step::Request(tap);
        }
        if self.wait_ms > 0 {
            self.failed.clear();
            return Step::WaitMs(core::mem::take(&mut self.wait_ms));
        }
        // First of all: it may be another style, or another dashboard.
        if self.reports.is_first() && self.config.identity.is_some() {
            return Step::Request(self.report());
        }
        if self.dashboards.is_empty() || self.is_list_due {
            let mut path = format!("{API}/dashboards");
            if let Some(who) = self.config.identity.as_ref().filter(|_| self.is_known()) {
                path.push_str(&format!("?panel={}", encode(&who.id)));
            }
            return self.get(Kind::Dashboards, path, SHORT_TIMEOUT_MS);
        }
        if self.relayout {
            let path = format!("{API}/dashboards/{}", encode(&self.dashboard));
            return self.get(Kind::Layout, path, SHORT_TIMEOUT_MS);
        }
        if let Some((sha, path)) = self.missing_design() {
            return self.get(Kind::Design(sha), path, DESIGN_TIMEOUT_MS);
        }
        if !self.failed.is_empty() {
            self.back_off();
            return self.step();
        }
        // What a tap did goes before both.
        if !self.is_tapped {
            if self.is_report_waiting() {
                return Step::Request(self.report());
            }
            if let Some(picture) = self.due_picture() {
                return picture;
            }
        }
        if core::mem::take(&mut self.paused) {
            if self.is_watched() {
                return Step::WaitMs(WATCHED_MS);
            }
            if self.config.wait_s == 0 {
                return Step::WaitMs(TIMER_MS);
            }
        }
        self.is_tapped = false;
        let wait = if self.cursor.is_empty() || self.is_watched() {
            0
        } else {
            self.config.wait_s
        };
        let mut path = self.values_path(wait);
        path.push_str(&self.panel_query());
        self.get(
            Kind::Values,
            path,
            wait.saturating_mul(1000).saturating_add(SHORT_TIMEOUT_MS),
        )
    }

    /// Whether a tap was answered, and the values it may have changed are yet to come.
    pub fn is_behind(&self) -> bool {
        self.is_behind
    }

    /// The answer to [`request`](Request): its HTTP status (0 when the server couldn't be reached)
    /// and body.
    pub fn handle(&mut self, request: &Request, status: u16, body: &[u8]) {
        match request.kind {
            Kind::Tap => return self.tapped(request, status, body),
            Kind::Hold => return self.held(request, status, body),
            Kind::Report => return self.reported(status, body),
            // If that failed, nothing better is to be had soon.
            Kind::Values => self.is_behind = false,
            _ => {}
        }
        if request.place != self.place {
            return;
        }
        if matches!(request.kind, Kind::Dashboards) {
            self.is_list_due = false;
            if status != 200 && !self.dashboards.is_empty() {
                // The list from before is good enough, and the next poll says what is wrong.
                return;
            }
        }
        if let Kind::Picture(key, address) = &request.kind
            && status != 0
        {
            // The others of the view still work, so this is no reason to back off. Nor to stop.
            let bytes = Some(body).filter(|bytes| status == 200 && !bytes.is_empty());
            let is_new = self.pictures.take(key, address, self.now_ms, bytes);
            if is_new && self.screen() == Some(&key.screen) {
                self.events.push_back(Event::Picture);
            }
            return;
        }
        if status != 200 {
            if let Kind::Picture(key, address) = &request.kind {
                self.pictures.take(key, address, self.now_ms, None);
            }
            let reason = http_reason(status, body);
            if matches!(request.kind, Kind::Layout) && status == 404 && self.leave_lost_start() {
                return;
            }
            if let Kind::Design(sha) = &request.kind {
                self.failed.push(sha.clone());
                return self.say(format!("design {}: {reason}", short(sha)));
            }
            // It may come back as a newer one, or one that has forgotten this panel.
            self.reports.again();
            self.say(reason);
            return self.back_off();
        }
        let read = match &request.kind {
            Kind::Dashboards => self.take_dashboards(body),
            Kind::Layout => self.take_layout(body),
            Kind::Values => self.take_values(body).map(|panel| self.take_panel(panel)),
            Kind::Design(sha) => {
                self.keep_design(sha.clone(), body.to_vec());
                Ok(())
            }
            Kind::Tap | Kind::Hold | Kind::Report | Kind::Picture(..) => Ok(()),
        };
        match read {
            Ok(()) => self.failures = 0,
            Err(reason) => {
                self.say(reason);
                self.back_off();
            }
        }
    }

    /// The next thing for the player to do. Take them all after each answer, page or switch.
    pub fn event(&mut self) -> Option<Event> {
        self.events.pop_front()
    }

    /// A design's `.rc`, for a [`Show`](Event::Show).
    pub fn design(&self, sha: &str) -> Option<&[u8]> {
        self.designs.get(sha).map(Vec::as_slice)
    }

    /// The screen shown, or the one about to be: a tap is on this one.
    pub fn screen(&self) -> Option<&str> {
        self.screens.get(self.current).map(|s| s.id.as_str())
    }

    /// Which screen of how many.
    pub fn position(&self) -> (usize, usize) {
        (self.current, self.screens.len())
    }

    /// The same of the screens that paging stops at, counted from 1. 0 when this isn't one of them.
    pub fn page_number(&self) -> (usize, usize) {
        let mut shown = self.screens.iter().enumerate().filter(|(_, s)| s.shows());
        let count = shown.clone().count();
        let at = shown.position(|(at, _)| at == self.current);
        (at.map_or(0, |at| at.saturating_add(1)), count)
    }

    /// What is on the screen, by name: the view's title, or the dashboard's. It may have neither.
    pub fn title(&self) -> &str {
        let view = self.views.get(self.config.view).map(|(title, _)| title);
        let mut dashboards = self.dashboards.iter();
        let dashboard = dashboards.find(|(path, _)| *path == self.dashboard);
        view.filter(|title| !title.is_empty())
            .or(dashboard.map(|(_, title)| title))
            .map_or("", String::as_str)
    }

    /// Whether [`page`](Self::page) that way goes anywhere.
    pub fn can_page(&self, forward: bool) -> bool {
        self.is_more(forward)
            || (self.leads_back(forward) && self.can_go_back())
            || self.next_view(forward).is_some()
            // Round the end.
            || self.is_more(!forward)
    }

    /// Whether [`go_back`](Self::go_back) goes anywhere.
    pub fn can_go_back(&self) -> bool {
        !self.way_back.is_empty()
    }

    /// The screens that Home Assistant has nothing to show for, by id, with why.
    pub fn errors(&self) -> impl Iterator<Item = (&str, &str)> {
        let failed = self.screens.iter().filter(|s| !s.error.is_empty());
        failed.map(|s| (s.id.as_str(), s.error.as_str()))
    }

    /// The screens that have a design, in order: each one's id and the design's sha.
    pub fn designed(&self) -> impl Iterator<Item = (&str, &str)> {
        let designed = self.screens.iter().filter(|s| !s.design.is_empty());
        designed.map(|s| (s.id.as_str(), s.design.as_str()))
    }

    /// The view's cards that are on no screen, because there is no design for them: each one's id
    /// and type.
    pub fn left_out(&self) -> &[(String, String)] {
        &self.left_out
    }

    /// The dashboards this user can see, as (`url_path`, title).
    pub fn dashboards(&self) -> &[(String, String)] {
        &self.dashboards
    }

    /// Asks for that list again, as it may be from long ago. The one from before stays until then.
    pub fn refresh_dashboards(&mut self) {
        self.is_list_due = true;
    }

    /// Whether the list is to be asked for again. A poll the host is holding should give way to that.
    pub fn is_list_due(&self) -> bool {
        self.is_list_due
    }

    /// The dashboard in use, its views as (title, path), and the view showing.
    pub fn place(&self) -> (&str, &[(String, String)], usize) {
        (&self.dashboard, &self.views, self.config.view)
    }

    /// Another number each time the panel leaves for somewhere, also within a view or to the same one:
    /// the answer to what was asked before that is dropped, so a poll for it should give way.
    pub fn place_number(&self) -> u32 {
        self.place
    }

    /// Another number each time somebody turns to another screen, of this place or another. Not when the
    /// one that is on changes, or goes and leaves the next in its place.
    pub fn turn_number(&self) -> u32 {
        self.turns
    }

    /// The card style in use.
    pub fn style(&self) -> &str {
        &self.config.style
    }

    /// Shows this place in another card style. What is on screen stays until the new designs are
    /// here, with the style's name as the status. False when it is the one in use.
    pub fn set_style(&mut self, style: &str) -> bool {
        if style == self.config.style {
            return false;
        }
        self.config.style = style.into();
        self.reports.picked.style = Some(style.into());
        self.ask_again();
        let name = STYLES.iter().find(|(id, _)| *id == style);
        self.say(name.map_or(style, |(_, name)| name).into());
        true
    }

    /// How many pixels a dp is now, and how much larger text is than a design's own.
    pub fn scales(&self) -> [f32; 2] {
        [self.config.scale(), self.config.font_scale()]
    }

    /// What Home Assistant has set that the next start needs: keep it for its
    /// [`Config::set_up`].
    pub fn set_up(&self) -> &SetUp {
        &self.config.set_up
    }

    /// Whether the panel's bar stays on the screen.
    pub fn keeps_bar(&self) -> bool {
        self.config.keeps_bar
    }

    /// Has this place's designs made with room below them for the panel's bar, or without it. What is
    /// on screen stays until they are here. False when they are like that.
    pub fn set_keeps_bar(&mut self, keeps_bar: bool) -> bool {
        if keeps_bar == self.config.keeps_bar {
            return false;
        }
        self.config.keeps_bar = keeps_bar;
        self.reports.picked.keeps_bar = Some(keeps_bar);
        self.ask_again();
        true
    }

    /// Asks for this place anew, as its designs are to be others.
    fn ask_again(&mut self) {
        // On its way somewhere, it still goes there.
        let view = core::mem::take(&mut self.wanted_view);
        let screen = self.screen().map(ToString::to_string);
        let screen = screen.unwrap_or(core::mem::take(&mut self.wanted_screen));
        self.leave_place();
        self.wanted_view = view;
        self.wanted_screen = screen;
    }

    /// Page through the dashboard: the view's screens, past those with nothing to show, then those
    /// of the next view, or the one before. The view's title is the status while it loads.
    ///
    /// Before the start of what a tap led to is where the tap was. So is past the end of an
    /// entity's details or a subview, which have nothing after them.
    pub fn page(&mut self, forward: bool) {
        if self.is_saved {
            // The other views aren't here.
            if self.step_screen(forward) {
                self.turns = self.turns.wrapping_add(1);
                self.shown.clear();
                self.show();
            }
            return;
        }
        if !self.is_more(forward) && self.leads_back(forward) && self.go_back() {
            return;
        }
        if !self.is_more(forward)
            && let Some(view) = self.next_view(forward)
        {
            self.switch_view(view);
            self.from_end = !forward;
            let title = self.views.get(view).map(|(title, _)| title.clone());
            return self.say(title.unwrap_or_default());
        }
        if self.step_screen(forward) {
            self.turns = self.turns.wrapping_add(1);
            self.shown.clear();
            self.show();
        }
    }

    /// The design and the values that [`page`](Self::page) would show, if they are here: those of
    /// another screen of this view.
    pub fn beside(&self, forward: bool) -> Option<(&str, impl Iterator<Item = (String, &Value)>)> {
        let leaves = self.leads_back(forward) && !self.way_back.is_empty();
        let is_there = self.is_more(forward) || (!leaves && self.next_view(forward).is_none());
        let at = self.next_screen(forward).filter(|_| is_there)?;
        let next = self.screens.get(at)?;
        let values = next.values.iter();
        let values = values.map(|(name, value)| (document_name(name), value));
        let is_here = self.designs.contains_key(&next.design);
        is_here.then_some((next.design.as_str(), values))
    }

    /// The values of the screen that is shown.
    pub fn here(&self) -> impl Iterator<Item = (String, &Value)> {
        let values = self.screens.get(self.current);
        let values = values.into_iter().flat_map(|screen| screen.values.iter());
        values.map(|(name, value)| (document_name(name), value))
    }

    /// Whether paging that way from the view's last screen, or its first, leaves what a tap led to.
    fn leads_back(&self, forward: bool) -> bool {
        let is_tab = |view: usize| !self.subviews.contains(&view);
        self.dashboard.starts_with(DETAILS)
            || !is_tab(self.config.view)
            || (!forward && !(0..self.config.view).any(is_tab))
    }

    /// Goes to where the last tap that led somewhere else was. False when none did.
    pub fn go_back(&mut self) -> bool {
        let Some(place) = self.way_back.pop() else {
            return false;
        };
        if place.dashboard != self.dashboard {
            self.set_dashboard(place.dashboard);
        }
        self.config.view = place.view;
        self.leave_place();
        self.wanted_screen = place.screen;
        true
    }

    /// Goes to a dashboard, or a view of this one, with a way back here.
    fn visit(&mut self, dashboard: &str, view: Option<usize>) {
        if self.way_back.len() >= WAY_BACK {
            self.way_back.remove(0);
        }
        self.way_back.push(Place {
            dashboard: self.dashboard.clone(),
            view: self.config.view,
            screen: self.screen().unwrap_or_default().into(),
        });
        if dashboard != self.dashboard {
            self.set_dashboard(dashboard.into());
        }
        self.config.view = view.unwrap_or(0);
        self.leave_place();
    }

    fn set_dashboard(&mut self, url_path: String) {
        self.dashboard = url_path;
        self.views.clear();
        self.subviews.clear();
        self.etag.clear();
        self.relayout = true;
    }

    /// Whether the view has another screen to show that way, without going round its end.
    fn is_more(&self, forward: bool) -> bool {
        let mut screens = self.screens.iter().enumerate();
        screens.any(|(at, screen)| {
            screen.shows() && at != self.current && (at > self.current) == forward
        })
    }

    /// The view paging goes to from here, round the end. None from a subview, or with no other.
    fn next_view(&self, forward: bool) -> Option<usize> {
        let (now, count) = (self.config.view, self.views.len());
        if self.subviews.contains(&now) {
            return None;
        }
        let is_tab = |view: &usize| *view != now && !self.subviews.contains(view);
        if forward {
            (now..count).chain(0..now).find(is_tab)
        } else {
            (0..now).rev().chain((now..count).rev()).find(is_tab)
        }
    }

    /// Go to another view of this dashboard. False when there is no such view.
    pub fn switch_view(&mut self, view: usize) -> bool {
        if view >= self.views.len() {
            return false;
        }
        self.config.view = view;
        self.leave_place();
        true
    }

    /// Go to another dashboard's first view. False when this user can't see it. An entity's details
    /// aren't among [`dashboards`](Self::dashboards), but can be gone to, and left like a tap's.
    pub fn switch_dashboard(&mut self, url_path: &str) -> bool {
        if url_path.starts_with(DETAILS) {
            self.open(Some(url_path));
            return true;
        }
        if !self.dashboards.iter().any(|(path, _)| path == url_path) {
            return false;
        }
        self.set_dashboard(url_path.into());
        self.way_back.clear();
        self.config.view = 0;
        self.leave_place();
        // It was for choosing this one, which goes first now.
        self.is_list_due = false;
        true
    }

    /// A document's `ha` host action, as it came, or an empty string for a tap on the card itself.
    /// The server decides what it does. Posted before the next poll, so a host that can't make two
    /// requests at once has to drop the poll it is holding for a tap to be quick: its answer isn't
    /// lost, because the cursor hasn't moved.
    pub fn tap(&mut self, action: &str) -> bool {
        let body = if action.is_empty() {
            "{}".into()
        } else {
            serde_json::to_string(&Action { action }).unwrap_or_default()
        };
        self.post("actions", body, Kind::Tap)
    }

    /// A finger held at (`x`, `y`) on the screen, in dp, with the `ha` host action the document has
    /// there, or an empty string. Nothing runs: it opens the details of what is there.
    pub fn hold(&mut self, action: &str, x: u32, y: u32) {
        let [width, _] = self.config.size_dp();
        let held = Held {
            action,
            x,
            y,
            width,
            font_scale: Some(self.config.font_scale()).filter(|&scale| scale != 1.0),
        };
        let body = serde_json::to_string(&held).unwrap_or_default();
        self.post("details", body, Kind::Hold);
    }

    /// Whether something done to a screen has yet to be posted.
    pub fn is_post_waiting(&self) -> bool {
        !self.taps.is_empty()
    }

    /// Posts something done to the screen shown, if there is one. One from before a restart may not
    /// say what is so, so nothing is done from it.
    fn post(&mut self, what: &str, body: String, kind: Kind) -> bool {
        if self.is_saved {
            return false;
        }
        let Some(screen) = self.screen() else {
            return false;
        };
        let path = format!(
            "{API}/{what}/{}/{}",
            encode(&self.dashboard),
            encode(screen)
        );
        self.taps.push_back(Request {
            method: Method::Post,
            path,
            body,
            timeout_ms: TAP_TIMEOUT_MS,
            kind,
            place: self.place,
        });
        true
    }

    fn get(&self, kind: Kind, path: String, timeout_ms: u32) -> Step {
        Step::Request(Request {
            method: Method::Get,
            path,
            body: String::new(),
            timeout_ms,
            kind,
            place: self.place,
        })
    }

    fn values_path(&self, wait: u32) -> String {
        self.values_query(&self.dashboard, self.config.view, &self.cursor, wait)
    }

    fn values_query(&self, dashboard: &str, view: usize, since: &str, wait: u32) -> String {
        let c = &self.config;
        let mut path = format!("{API}/values/{}?screens={view}", encode(dashboard));
        if !since.is_empty() {
            path.push_str(&format!("&since={}", encode(since)));
        }
        path.push_str(&format!("&wait={wait}"));
        if c.style != "classic" {
            path.push_str(&format!("&style={}", encode(&c.style)));
        }
        if c.dark {
            path.push_str("&dark=1");
        }
        if let Some(color) = &c.card_background {
            path.push_str(&format!("&card_background={}", encode(color)));
        }
        // The player lays out in dp and scales to the panel, so the display's density is 1. By the
        // scale, the server sends photos no larger than they are drawn.
        let [width, height] = c.size_dp();
        path.push_str(&format!(
            "&density=1&font_scale={}&width={}&height={}&profile={}&scale={}",
            c.font_scale(),
            width,
            height,
            encode(&c.profile),
            c.scale()
        ));
        // Left out as what every integration does without it, so that saved screens stay good.
        if c.layout() != COMPACT {
            path.push_str(&format!("&layout={}", encode(c.layout())));
        }
        path
    }

    fn missing_design(&self) -> Option<(String, String)> {
        // The one on screen first.
        let (before, after) = self.screens.split_at(self.current.min(self.screens.len()));
        after
            .iter()
            .chain(before)
            .find(|s| {
                s.shows()
                    && !s.design.is_empty()
                    && !self.designs.contains_key(&s.design)
                    && !self.failed.contains(&s.design)
            })
            .map(|s| (s.design.clone(), s.path.clone()))
    }

    fn take_dashboards(&mut self, body: &[u8]) -> Result<(), String> {
        let list: Dashboards =
            serde_json::from_slice(body).map_err(|_| "the dashboard list isn't JSON")?;
        let list = list.dashboards;
        if self.dashboard.is_empty() {
            let start = self.config.start();
            let wanted = if start == "default" {
                list.iter()
                    .find(|d| d.default)
                    .or(list.first())
                    .map(|d| d.url_path.clone())
            } else {
                Some(start.into())
            };
            self.dashboard = wanted.ok_or("this user can see no dashboards")?;
            self.first.clone_from(&self.dashboard);
        }
        self.dashboards = list
            .into_iter()
            .map(|d| (d.url_path, d.title.unwrap_or_default()))
            .collect();
        if self.dashboards.is_empty() {
            return Err("this user can see no dashboards".into());
        }
        Ok(())
    }

    fn take_layout(&mut self, body: &[u8]) -> Result<(), String> {
        let layout: Layout =
            serde_json::from_slice(body).map_err(|_| "the dashboard's layout isn't JSON")?;
        if layout.views.is_empty() {
            return Err("the dashboard has no views".into());
        }
        let views = layout.views.iter().enumerate();
        self.subviews = views.filter(|(_, v)| v.subview).map(|(at, _)| at).collect();
        self.views = layout
            .views
            .into_iter()
            .map(|v| (v.title.unwrap_or_default(), v.path.unwrap_or_default()))
            .collect();
        let wanted = core::mem::take(&mut self.wanted_view);
        if let Some(view) = self.view_named(&wanted) {
            self.config.view = view;
        }
        if self.config.view >= self.views.len() {
            self.config.view = 0;
        }
        self.etag = layout.etag;
        self.relayout = false;
        // A full answer for the new layout. The screens stay up until it comes.
        self.cursor.clear();
        Ok(())
    }

    fn take_values(&mut self, body: &[u8]) -> Result<Option<Told>, String> {
        let answer: Values =
            serde_json::from_slice(body).map_err(|_| "the values answer isn't JSON")?;
        if !answer.etag.is_empty() && answer.etag != self.etag {
            self.relayout = true;
        }
        self.is_saved = false;
        self.paused = true;
        let was_whole = self.cursor.is_empty();
        self.cursor = answer.cursor;
        let panel = answer.panel;
        let is_listed = answer.screens.is_some();
        if let Some(ids) = answer.screens {
            self.take_screens(ids);
            let left_out = answer.left_out.into_iter();
            self.left_out = left_out.map(|card| (card.id, card.kind)).collect();
        }
        let mut changed = Vec::new();
        for (id, card) in answer.cards {
            let mut screens = self.screens.iter_mut().enumerate();
            let Some((at, screen)) = screens.find(|(_, s)| s.id == id) else {
                continue;
            };
            let names = update(screen, card);
            if at == self.current {
                changed = names;
            }
        }
        // An older server doesn't send a screen that comes back whole, and it isn't here any more.
        // Once for each new list, or this would ask over and over for one that has no design.
        let is_unknown = |s: &Screen| s.shows() && s.design.is_empty();
        if is_listed && !was_whole && self.screens.iter().any(is_unknown) {
            self.cursor.clear();
        }
        self.drop_designs();
        let Some(now) = self.screens.get(self.current) else {
            if is_listed {
                self.events.push_back(Event::Nothing);
            }
            self.say("this view has nothing to show".into());
            return Ok(panel);
        };
        let is_back = core::mem::take(&mut self.from_end);
        if !now.shows() {
            self.step_screen(!is_back);
            self.show();
        } else if now.design == self.shown && !self.shown.is_empty() {
            for name in changed {
                if let Some(value) = now.values.get(&name).cloned() {
                    self.events.push_back(Event::Set {
                        name: document_name(&name),
                        value,
                    });
                }
            }
            self.say(String::new());
        } else {
            self.show();
        }
        Ok(panel)
    }

    /// The view's screens in order, keeping what's known of one still here and the one on screen.
    fn take_screens(&mut self, ids: Vec<String>) {
        let was = self.screen().map(ToString::to_string);
        let mut old = core::mem::take(&mut self.screens);
        self.screens = ids
            .into_iter()
            .map(|id| match old.iter().position(|s| s.id == id) {
                Some(at) => old.swap_remove(at),
                None => Screen {
                    id,
                    ..Screen::default()
                },
            })
            .collect();
        let at = self
            .screens
            .iter()
            .position(|s| Some(&s.id) == was.as_ref());
        if at.is_none() {
            self.shown.clear();
        }
        let wanted = core::mem::take(&mut self.wanted_screen);
        let wanted = self.screens.iter().position(|s| s.id == wanted);
        let last = self.screens.len().saturating_sub(1);
        let first = if self.from_end { last } else { 0 };
        self.current = at.or(wanted).unwrap_or(first);
    }

    /// Put the current screen's design up with all its values, once it is here.
    fn show(&mut self) {
        let Some(now) = self.screens.get(self.current) else {
            return;
        };
        if now.hidden {
            // What was on may be one of them, and no longer true.
            self.shown.clear();
            self.events.push_back(Event::Nothing);
            return self.say("every card is hidden by its conditions".into());
        }
        if !now.error.is_empty() {
            let text = format!("{}: {}", now.id, now.error);
            return self.say(text);
        }
        if !self.designs.contains_key(&now.design) {
            return;
        }
        for (name, value) in &now.values {
            self.events.push_back(Event::Set {
                name: document_name(name),
                value: value.clone(),
            });
        }
        self.events.push_back(Event::Show {
            screen: now.id.clone(),
            design: now.design.clone(),
        });
        self.shown = now.design.clone();
        self.say(String::new());
    }

    /// To the next screen with something to show, round the end. False when there is no other.
    fn step_screen(&mut self, forward: bool) -> bool {
        let next = self.next_screen(forward);
        self.current = next.unwrap_or(self.current);
        next.is_some()
    }

    fn next_screen(&self, forward: bool) -> Option<usize> {
        let shows = |at: &usize| self.screens.get(*at).is_some_and(Screen::shows);
        let after = self.current.saturating_add(1)..self.screens.len();
        let before = 0..self.current.min(self.screens.len());
        if forward {
            after.chain(before).find(shows)
        } else {
            before.rev().chain(after.rev()).find(shows)
        }
    }

    fn keep_design(&mut self, sha: String, rc: Vec<u8>) {
        if rc.is_empty() {
            self.failed.push(sha);
            return;
        }
        let waiting = self
            .screens
            .get(self.current)
            .is_some_and(|s| s.design == sha);
        self.designs.insert(sha, rc);
        self.drop_designs();
        if waiting {
            self.show();
        }
    }

    /// Over the limit, designs no screen of this view uses go. Those it does use stay.
    fn drop_designs(&mut self) {
        let mut bytes: usize = self.designs.values().map(Vec::len).sum();
        let (screens, limit) = (&self.screens, self.config.design_bytes);
        self.designs.retain(|sha, rc| {
            let keep = bytes <= limit || screens.iter().any(|s| s.design == *sha);
            if !keep {
                bytes = bytes.saturating_sub(rc.len());
            }
            keep
        });
    }

    fn leave_place(&mut self) {
        self.place = self.place.wrapping_add(1);
        self.turns = self.turns.wrapping_add(1);
        self.is_saved = false;
        self.pictures.clear();
        self.cursor.clear();
        self.screens.clear();
        self.left_out.clear();
        self.current = 0;
        self.from_end = false;
        self.wanted_view.clear();
        self.wanted_screen.clear();
        self.shown.clear();
        self.failed.clear();
        self.wait_ms = 0;
        self.paused = false;
    }

    fn tapped(&mut self, request: &Request, status: u16, body: &[u8]) {
        self.events.push_back(Event::Tapped(status == 200));
        if status == 200 {
            // It is there, so what it has now is asked for at once.
            self.is_tapped = true;
            self.is_behind = true;
            self.wait_ms = 0;
            self.paused = false;
        }
        if status != 200 {
            return self.say(format!("tap: {}", http_reason(status, body)));
        }
        // What the tap did comes back through the poll. Only going somewhere else is ours to do.
        let Ok(answer) = serde_json::from_slice::<ActionAnswer>(body) else {
            return;
        };
        let Some(action) = answer.action else { return };
        if request.place != self.place {
            return;
        }
        match action.kind.as_str() {
            "Navigate" => self.navigate(&action.path.unwrap_or_default()),
            "MoreInfo" => self.open(action.dashboard.as_deref()),
            _ => {}
        }
    }

    fn held(&mut self, request: &Request, status: u16, body: &[u8]) {
        if status == 404 && serde_json::from_slice::<api::Message>(body).is_err() {
            return self.say("details need a newer Terrazzo integration".into());
        }
        if status != 200 {
            return self.say(format!("details: {}", http_reason(status, body)));
        }
        if request.place == self.place
            && let Ok(answer) = serde_json::from_slice::<HeldAnswer>(body)
        {
            self.open(answer.dashboard.as_deref());
        }
    }

    /// Opens the dashboard with an entity's details, unless it is on.
    fn open(&mut self, details: Option<&str>) {
        if let Some(details) = details.filter(|path| *path != self.dashboard) {
            self.visit(details, None);
        }
    }

    /// Goes where a card's `navigate` says: `/dashboard`, or `/dashboard/view`. A place that isn't a
    /// dashboard this user can see is nowhere for a panel to go.
    fn navigate(&mut self, path: &str) {
        let path = path.split(['?', '#']).next().unwrap_or_default();
        let mut parts = path.trim_matches('/').splitn(2, '/');
        let dashboard = parts.next().unwrap_or_default();
        let view = parts.next().unwrap_or_default();
        if dashboard == self.dashboard {
            if let Some(view) = self.view_named(view) {
                // A tab is as good as paging there. A subview has no other way out.
                if self.subviews.contains(&view) {
                    self.visit(dashboard, Some(view));
                } else {
                    self.switch_view(view);
                }
            } else if view == BACK {
                self.go_back();
            }
        } else if self.dashboards.iter().any(|(path, _)| path == dashboard) {
            self.visit(dashboard, None);
            self.wanted_view = view.into();
        }
    }

    /// The view with this path, or with this number.
    fn view_named(&self, wanted: &str) -> Option<usize> {
        let by_path = self.views.iter().position(|(_, path)| path == wanted);
        let by_number = || wanted.parse().ok().filter(|view| *view < self.views.len());
        by_path.or_else(by_number)
    }

    fn back_off(&mut self) {
        self.wait_ms = FIRST_BACKOFF_MS
            .saturating_mul(2u32.saturating_pow(self.failures))
            .min(MAX_BACKOFF_MS);
        self.failures = self.failures.saturating_add(1);
    }

    fn say(&mut self, status: String) {
        if status != self.status {
            self.status = status.clone();
            self.events.push_back(Event::Status(status));
        }
    }
}

/// Takes a card's answer in, and returns the names whose value changed.
fn update(screen: &mut Screen, card: CardAnswer) -> Vec<String> {
    screen.hidden = card.hidden;
    screen.error = card.error.unwrap_or_default();
    if !screen.shows() {
        screen.design.clear();
        screen.values.clear();
        screen.pictures.clear();
        return Vec::new();
    }
    if let Some(design) = card.design {
        // A whole card: these are all its values.
        screen.path = card
            .rc
            .unwrap_or_else(|| format!("{API}/blobs/{design}.rc"));
        screen.design = design;
        screen.values.clear();
        screen.pictures.clear();
    }
    let mut changed = Vec::new();
    for (name, value) in card.values {
        // Where a picture is, for a device that fetches them: not a slot of the document.
        if let Some(slot) = name.strip_suffix(PICTURE) {
            match value.as_str().filter(|address| !address.is_empty()) {
                Some(address) => screen.pictures.insert(slot.into(), address.into()),
                None => screen.pictures.remove(slot),
            };
            continue;
        }
        let Some(value) = api::value(value) else {
            continue;
        };
        if !screen
            .values
            .get(&name)
            .is_some_and(|old| old.is_same(&value))
        {
            screen.values.insert(name.clone(), value);
            changed.push(name);
        }
    }
    changed
}

/// The name a document declares a slot under: RemoteCompose's user domain, unless the value has a
/// domain of its own (`HA:sun.sun.elevation`).
fn document_name(name: &str) -> String {
    if name.starts_with("HA:") || name.starts_with("USER:") {
        name.into()
    } else {
        format!("USER:{name}")
    }
}

/// Enough of a sha to tell designs apart.
fn short(sha: &str) -> &str {
    sha.get(..8).unwrap_or(sha)
}

fn http_reason(status: u16, body: &[u8]) -> String {
    let message = serde_json::from_slice::<api::Message>(body)
        .ok()
        .map(|m| m.message);
    match (status, message) {
        (0, _) => "can't reach Home Assistant".into(),
        (401, _) => "Home Assistant refused the token".into(),
        (404, None) => "not found: is the Terrazzo integration installed?".into(),
        (404, Some(message)) => message,
        (503, _) => "no card design server (install the Terrazzo Card Designs add-on)".into(),
        (_, Some(message)) => format!("HTTP {status}: {message}"),
        (_, None) => format!("HTTP {status}"),
    }
}

fn encode(text: &str) -> String {
    let mut out = String::new();
    for b in text.bytes() {
        if b.is_ascii_alphanumeric() || b"-_.~,".contains(&b) {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}
