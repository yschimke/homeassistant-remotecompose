//! A client for the [wall display API](../../../../docs/architecture/wall-display-api.md): one
//! dashboard view's screens, their designs (`.rc`, kept by sha) and live named values.
//!
//! It does no I/O. [`WallClient::step`] says which request to make, or how long to wait, and
//! [`WallClient::handle`] takes the answer and queues [`Event`]s for the player. So the same code
//! runs over a blocking HTTP client, an async one on a microcontroller, and a script in a test.
//!
//! The C++ client in `wall-client/` is the fuller one: this has no settings screen, no pictures
//! and fetches nothing ahead of a switch.
#![no_std]
extern crate alloc;

mod api;

use alloc::collections::{BTreeMap, VecDeque};
use alloc::format;
use alloc::string::{String, ToString};
use alloc::vec::Vec;

use api::{Action, ActionAnswer, CardAnswer, Dashboards, Layout, Values};

const API: &str = "/api/terrazzo/wall/v1";
/// `wait: 0` polls this often.
const TIMER_MS: u32 = 30_000;
const FIRST_BACKOFF_MS: u32 = 2_500;
const MAX_BACKOFF_MS: u32 = 60_000;
const SHORT_TIMEOUT_MS: u32 = 15_000;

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
    /// The screen's width in dp. Each design's canvas is the screen's size.
    pub width_dp: u32,
    /// The screen's height in dp.
    pub height_dp: u32,
    /// What the player can play, by the design server's name for it.
    pub profile: String,
    /// The most memory designs may take. Those not on the view in use go first.
    pub design_bytes: usize,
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
            width_dp: 800,
            height_dp: 480,
            profile: "androidx".into(),
            design_bytes: 256 * 1024,
        }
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
        }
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
    fn same(&self, other: &Self) -> bool {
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
}

impl Screen {
    fn shows(&self) -> bool {
        !self.hidden && self.error.is_empty()
    }
}

/// One panel's place in Home Assistant, and what is on its screen.
pub struct WallClient {
    config: Config,
    events: VecDeque<Event>,
    /// Taps wait here for the host to come round: they go before the next poll.
    taps: VecDeque<Request>,
    dashboards: Vec<(String, String)>,
    dashboard: String,
    /// Each view's title and path.
    views: Vec<(String, String)>,
    /// The views paging leaves out: only a tap goes there.
    subviews: Vec<usize>,
    /// Paged back into this view: its last screen comes first.
    from_end: bool,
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
    failures: u32,
    wait_ms: u32,
    /// `wait: 0`: the next poll waits for the timer.
    paused: bool,
    status: String,
}

impl WallClient {
    /// A panel that has yet to ask for anything.
    pub fn new(mut config: Config) -> Self {
        config.wait_s = config.wait_s.min(55);
        Self {
            config,
            events: VecDeque::new(),
            taps: VecDeque::new(),
            dashboards: Vec::new(),
            dashboard: String::new(),
            views: Vec::new(),
            subviews: Vec::new(),
            from_end: false,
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
            failures: 0,
            wait_ms: 0,
            paused: false,
            status: String::new(),
        }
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
        if self.dashboards.is_empty() {
            return self.get(
                Kind::Dashboards,
                format!("{API}/dashboards"),
                SHORT_TIMEOUT_MS,
            );
        }
        if self.relayout {
            let path = format!("{API}/dashboards/{}", encode(&self.dashboard));
            return self.get(Kind::Layout, path, SHORT_TIMEOUT_MS);
        }
        if let Some((sha, path)) = self.missing_design() {
            return self.get(Kind::Design(sha), path, 20_000);
        }
        if !self.failed.is_empty() {
            self.back_off();
            return self.step();
        }
        if core::mem::take(&mut self.paused) {
            return Step::WaitMs(TIMER_MS);
        }
        let wait = if self.cursor.is_empty() {
            0
        } else {
            self.config.wait_s
        };
        let path = self.values_path(wait);
        self.get(
            Kind::Values,
            path,
            wait.saturating_mul(1000).saturating_add(SHORT_TIMEOUT_MS),
        )
    }

    /// The answer to [`request`](Request): its HTTP status (0 when the server couldn't be reached)
    /// and body.
    pub fn handle(&mut self, request: &Request, status: u16, body: &[u8]) {
        if request.kind == Kind::Tap {
            return self.tapped(request, status, body);
        }
        if request.place != self.place {
            return;
        }
        if status != 200 {
            let reason = http_reason(status, body);
            if let Kind::Design(sha) = &request.kind {
                self.failed.push(sha.clone());
                return self.say(format!("design {}: {reason}", short(sha)));
            }
            self.say(reason);
            return self.back_off();
        }
        let read = match &request.kind {
            Kind::Dashboards => self.take_dashboards(body),
            Kind::Layout => self.take_layout(body),
            Kind::Values => self.take_values(body),
            Kind::Design(sha) => {
                self.keep_design(sha.clone(), body.to_vec());
                Ok(())
            }
            Kind::Tap => Ok(()),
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

    /// The screens that can't be shown, by id, with why.
    pub fn errors(&self) -> impl Iterator<Item = (&str, &str)> {
        let failed = self.screens.iter().filter(|s| !s.error.is_empty());
        failed.map(|s| (s.id.as_str(), s.error.as_str()))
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

    /// The dashboard in use, its views as (title, path), and the view showing.
    pub fn place(&self) -> (&str, &[(String, String)], usize) {
        (&self.dashboard, &self.views, self.config.view)
    }

    /// Page through the dashboard: the view's screens, past those with nothing to show, then those
    /// of the next view, or the one before. The view's title is the status while it loads.
    pub fn page(&mut self, forward: bool) {
        if !self.is_more(forward)
            && let Some(view) = self.next_view(forward)
        {
            self.switch_view(view);
            self.from_end = !forward;
            let title = self.views.get(view).map(|(title, _)| title.clone());
            return self.say(title.unwrap_or_default());
        }
        if self.step_screen(forward) {
            self.shown.clear();
            self.show();
        }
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

    /// Go to another dashboard's first view. False when this user can't see it.
    pub fn switch_dashboard(&mut self, url_path: &str) -> bool {
        if !self.dashboards.iter().any(|(path, _)| path == url_path) {
            return false;
        }
        self.dashboard = url_path.into();
        self.config.view = 0;
        self.views.clear();
        self.etag.clear();
        self.relayout = true;
        self.leave_place();
        true
    }

    /// A document's `ha` host action, as it came, or an empty string for a tap on the card itself.
    /// The server decides what it does. Posted before the next poll, so a host that can't make two
    /// requests at once has to drop the poll it is holding for a tap to be quick: its answer isn't
    /// lost, because the cursor hasn't moved.
    pub fn tap(&mut self, action: &str) {
        let Some(screen) = self.screen() else { return };
        let path = format!(
            "{API}/actions/{}/{}",
            encode(&self.dashboard),
            encode(screen)
        );
        let body = if action.is_empty() {
            "{}".into()
        } else {
            serde_json::to_string(&Action { action }).unwrap_or_default()
        };
        self.taps.push_back(Request {
            method: Method::Post,
            path,
            body,
            timeout_ms: 10_000,
            kind: Kind::Tap,
            place: self.place,
        });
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
        let c = &self.config;
        let mut path = format!(
            "{API}/values/{}?screens={}",
            encode(&self.dashboard),
            c.view
        );
        if !self.cursor.is_empty() {
            path.push_str(&format!("&since={}", encode(&self.cursor)));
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
        // The player lays out in dp and scales to the panel, so the display's density is 1.
        path.push_str(&format!(
            "&density=1&font_scale=1&width={}&height={}&profile={}",
            c.width_dp,
            c.height_dp,
            encode(&c.profile)
        ));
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
            let wanted = if self.config.dashboard == "default" {
                list.iter()
                    .find(|d| d.default)
                    .or(list.first())
                    .map(|d| d.url_path.clone())
            } else {
                Some(self.config.dashboard.clone())
            };
            self.dashboard = wanted.ok_or("this user can see no dashboards")?;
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
        if self.config.view >= self.views.len() {
            self.config.view = 0;
        }
        self.etag = layout.etag;
        self.relayout = false;
        // A full answer for the new layout. The screens stay up until it comes.
        self.cursor.clear();
        Ok(())
    }

    fn take_values(&mut self, body: &[u8]) -> Result<(), String> {
        let answer: Values =
            serde_json::from_slice(body).map_err(|_| "the values answer isn't JSON")?;
        if !answer.etag.is_empty() && answer.etag != self.etag {
            self.relayout = true;
        }
        self.paused = self.config.wait_s == 0;
        self.cursor = answer.cursor;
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
        self.drop_designs();
        let Some(now) = self.screens.get(self.current) else {
            self.say("this view has nothing to show".into());
            return Ok(());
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
        Ok(())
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
        let last = self.screens.len().saturating_sub(1);
        self.current = at.unwrap_or(if self.from_end { last } else { 0 });
    }

    /// Put the current screen's design up with all its values, once it is here.
    fn show(&mut self) {
        let Some(now) = self.screens.get(self.current) else {
            return;
        };
        if now.hidden {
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
        let shows = |at: &usize| self.screens.get(*at).is_some_and(Screen::shows);
        let after = self.current.saturating_add(1)..self.screens.len();
        let before = 0..self.current.min(self.screens.len());
        let next = if forward {
            after.chain(before).find(shows)
        } else {
            before.rev().chain(after.rev()).find(shows)
        };
        self.current = next.unwrap_or(self.current);
        next.is_some()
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
        self.cursor.clear();
        self.screens.clear();
        self.left_out.clear();
        self.current = 0;
        self.from_end = false;
        self.shown.clear();
        self.failed.clear();
        self.wait_ms = 0;
        self.paused = false;
    }

    fn tapped(&mut self, request: &Request, status: u16, body: &[u8]) {
        if status != 200 {
            return self.say(format!("tap: {}", http_reason(status, body)));
        }
        // What the tap did comes back through the poll. Only going to another view is ours to do.
        let Ok(answer) = serde_json::from_slice::<ActionAnswer>(body) else {
            return;
        };
        let Some(action) = answer.action.filter(|a| a.kind == "Navigate") else {
            return;
        };
        if request.place != self.place {
            return;
        }
        let path = action.path.unwrap_or_default();
        let mut parts = path.trim_matches('/').splitn(2, '/');
        if parts.next() != Some(self.dashboard.as_str()) {
            return;
        }
        let Some(wanted) = parts.next() else { return };
        let by_path = self.views.iter().position(|(_, path)| path == wanted);
        if let Some(view) = by_path.or_else(|| wanted.parse().ok()) {
            self.switch_view(view);
        }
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
        return Vec::new();
    }
    if let Some(design) = card.design {
        // A whole card: these are all its values.
        screen.path = card
            .rc
            .unwrap_or_else(|| format!("{API}/blobs/{design}.rc"));
        screen.design = design;
        screen.values.clear();
    }
    let mut changed = Vec::new();
    for (name, value) in card.values {
        // Where a picture is, for a device that fetches them: not a slot of the document.
        if name.ends_with(".picture_url") {
            continue;
        }
        let Some(value) = api::value(value) else {
            continue;
        };
        if !screen.values.get(&name).is_some_and(|old| old.same(&value)) {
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
