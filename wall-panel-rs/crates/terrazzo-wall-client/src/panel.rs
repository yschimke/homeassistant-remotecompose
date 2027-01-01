//! What a panel has to do with Home Assistant as a device of it: it says who it is and what it
//! shows, and is told its settings and what to show.
use alloc::format;
use alloc::string::{String, ToString};
use alloc::vec::Vec;

use crate::api::{Command, News, Picked, Posted, Report, Reported, Told};
use crate::{
    API, Event, Kind, Method, Place, Request, SHORT_TIMEOUT_MS, SetUp, WallClient, encode,
};

/// How long after a report that Home Assistant failed at comes the next.
const RETRY_MS: u64 = 60_000;

/// What it shows is told once it has shown it for this long, so that a few pages in a row are one
/// report.
const SETTLED_MS: u64 = 300;
/// The screen goes first: a report waits until nothing has been done for it for this long.
const QUIET_MS: u64 = 2000;
/// But no longer than this, as something on the screen may never stop.
const LONGEST_WAIT_MS: u64 = 30_000;
/// How long after a report that didn't arrive, beside a poll that may have, comes the next.
const AGAIN_MS: u64 = 5000;
/// What a dashboard that Home Assistant makes for one panel starts with.
const OWN: &str = "terrazzo-panel.";

/// Who a panel is.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Identity {
    /// Its own, always the same: 4 to 40 small letters, digits and dashes, such as its chip's address.
    pub id: String,
    /// What to call it until it gets a name in Home Assistant.
    pub name: String,
    /// What kind of panel it is.
    pub model: String,
    /// Its firmware's version.
    pub version: String,
}

/// Where the panel was before it was made to show something, and until when it shows that.
#[derive(Clone, Debug)]
pub(crate) struct Visit {
    from: Place,
    /// How many places the way back had.
    depth: usize,
    /// For how long after the last touch.
    for_ms: u64,
    until_ms: u64,
}

/// What a report says that can change.
#[derive(Clone, Debug, Default, PartialEq)]
struct Shown {
    dashboard: String,
    view: usize,
    title: String,
    screen: String,
    style: String,
    is_dark: bool,
    keeps_bar: bool,
    scales: [f32; 2],
    layout: String,
}

/// How far Home Assistant has been told.
#[derive(Default)]
pub(crate) struct Reports {
    /// The last answer's: what came before it isn't told again.
    cursor: String,
    /// What the last one said.
    told: Option<Shown>,
    /// What there is to tell, and since when.
    news: Option<(Shown, u64)>,
    /// Since when there has been something to tell, whatever it was at first.
    waits_since: Option<u64>,
    /// When something was last done for the screen.
    busy_ms: Option<u64>,
    /// There is none before this.
    not_before_ms: u64,
    /// What was picked on the panel since.
    pub(crate) picked: Picked,
    /// What of that is in the report being made.
    picked_sent: Picked,
    sent: Shown,
    /// It is on its way. A poll may be too, and hear the same news: each is for what was known when it was
    /// asked, so the second one's is left for the next poll.
    is_on_its_way: bool,
    /// There is a poll too, which says how things are with the connection.
    is_beside: bool,
    /// What was known then.
    sent_since: String,
    /// The same for the last poll.
    polled_since: String,
    /// It didn't take one: no more until it may be another.
    is_refused: bool,
    /// It failed at one, and is asked again from then.
    retry_ms: Option<u64>,
}

impl Reports {
    /// Whether there has been none yet.
    pub(crate) fn is_first(&self) -> bool {
        self.told.is_none() && !self.is_refused && !self.is_on_its_way
    }

    /// Home Assistant may not know this panel any more.
    pub(crate) fn again(&mut self) {
        self.told = None;
        self.is_refused = false;
        self.retry_ms = None;
    }
}

impl WallClient {
    /// Whether there is something to tell Home Assistant. A poll the host is holding should give way
    /// to it.
    pub fn is_report_waiting(&self) -> bool {
        let reports = &self.reports;
        let is_past = |since: u64, ms: u64| self.now_ms.saturating_sub(since) >= ms;
        let is_settled = reports
            .news
            .as_ref()
            .is_some_and(|(_, since)| is_past(*since, SETTLED_MS));
        let is_quiet = reports.busy_ms.is_none_or(|at| is_past(at, QUIET_MS));
        let is_late = reports
            .waits_since
            .is_some_and(|since| is_past(since, LONGEST_WAIT_MS));
        self.config.identity.is_some()
            && !reports.is_refused
            && !reports.is_on_its_way
            && self.now_ms >= reports.not_before_ms
            && (is_settled && is_quiet || reports.news.is_some() && is_late)
    }

    /// Something is done for the screen: somebody touches it, or it is drawn, or made ready. Reports wait
    /// until that is over, for 30 seconds at most. Nothing else waits for it, nor does the first report.
    pub fn screen_busy(&mut self) {
        self.reports.busy_ms = Some(self.now_ms);
    }

    /// The report that is waiting, for a host with another connection than the one it holds a poll on.
    /// The poll then needn't give way. `None` if there is none, or nothing was told yet: the first
    /// comes from [`step`](Self::step).
    ///
    /// Give its answer to [`handle`](Self::handle), before or after the poll's.
    pub fn report_beside(&mut self) -> Option<Request> {
        let is_due = self.reports.told.is_some() && self.is_report_waiting();
        is_due.then(|| {
            let report = self.report();
            self.reports.is_beside = true;
            report
        })
    }

    /// Somebody touched the panel: what it was made to show stays for longer.
    pub fn touched(&mut self) {
        if let Some(visit) = &mut self.visit {
            visit.until_ms = self.now_ms.saturating_add(visit.for_ms);
        }
    }

    /// Looks whether what is on the screen is something else than was told.
    pub(crate) fn look_for_news(&mut self) {
        if self.reports.retry_ms.is_some_and(|at| self.now_ms >= at) {
            self.reports.again();
        }
        if self.config.identity.is_none() || self.reports.is_refused || self.reports.told.is_none()
        {
            return;
        }
        // On its way somewhere: not yet.
        if self.cursor.is_empty() || self.relayout || self.is_saved || self.dashboards.is_empty() {
            return;
        }
        let is_picked = self.reports.picked != Picked::default();
        let told = if self.reports.is_on_its_way {
            Some(&self.reports.sent)
        } else {
            self.reports.told.as_ref()
        };
        if self.is_shown(told) && !is_picked {
            self.reports.news = None;
            self.reports.waits_since = None;
        } else if !self.is_shown(self.reports.news.as_ref().map(|(shown, _)| shown)) {
            self.reports.news = Some((self.what_is_shown(), self.now_ms));
            self.reports.waits_since.get_or_insert(self.now_ms);
        }
    }

    /// Compares without making texts, as this is asked with each frame.
    fn is_shown(&self, other: Option<&Shown>) -> bool {
        other.is_some_and(|other| {
            other.view == self.config.view
                && other.is_dark == self.config.dark
                && other.keeps_bar == self.config.keeps_bar
                && other.scales == self.scales()
                && other.layout == self.config.layout()
                && other.dashboard == self.dashboard
                && other.screen == self.screen().unwrap_or_default()
                && other.style == self.config.style
                && other.title == self.title()
        })
    }

    fn what_is_shown(&self) -> Shown {
        Shown {
            dashboard: self.dashboard.clone(),
            view: self.config.view,
            title: self.title().into(),
            screen: self.screen().unwrap_or_default().into(),
            style: self.config.style.clone(),
            is_dark: self.config.dark,
            keeps_bar: self.config.keeps_bar,
            scales: self.scales(),
            layout: self.config.layout().into(),
        }
    }

    /// What the poll says of the panel.
    pub(crate) fn panel_query(&mut self) -> String {
        self.reports.polled_since.clone_from(&self.reports.cursor);
        match &self.config.identity {
            Some(who) if self.reports.told.is_some() => format!(
                "&panel={}&panel_since={}",
                encode(&who.id),
                encode(&self.reports.cursor)
            ),
            _ => String::new(),
        }
    }

    pub(crate) fn report(&mut self) -> Request {
        let shown = self.what_is_shown();
        let picked = core::mem::take(&mut self.reports.picked);
        let [id, name, model, version] = match &self.config.identity {
            Some(who) => [&who.id, &who.name, &who.model, &who.version].map(String::as_str),
            None => [""; 4],
        };
        let report = Report {
            since: &self.reports.cursor,
            name,
            model,
            version,
            width: self.config.width,
            height: self.config.height,
            scale: self.config.scale(),
            font_scale: self.config.font_scale(),
            layout: self.config.layout(),
            style: &shown.style,
            dark: shown.is_dark,
            keeps_bar: shown.keeps_bar,
            dashboard: &shown.dashboard,
            view: shown.view,
            view_title: &shown.title,
            screen: &shown.screen,
            picked: &picked,
        };
        let body = serde_json::to_string(&report).unwrap_or_default();
        let path = format!("{API}/panels/{}", encode(id));
        self.reports.news = None;
        self.reports.waits_since = None;
        self.reports.is_beside = false;
        self.reports.picked_sent = picked;
        self.reports.sent = shown;
        self.reports.is_on_its_way = true;
        self.reports.sent_since.clone_from(&self.reports.cursor);
        Request {
            method: Method::Post,
            path,
            body,
            timeout_ms: SHORT_TIMEOUT_MS,
            kind: Kind::Report,
            place: self.place,
        }
    }

    pub(crate) fn reported(&mut self, status: u16, body: &[u8]) {
        self.reports.is_on_its_way = false;
        let picked = core::mem::take(&mut self.reports.picked_sent);
        if status == 0 || status >= 500 {
            // What was picked since then is newer.
            let newer = core::mem::take(&mut self.reports.picked);
            self.reports.picked = Picked {
                style: newer.style.or(picked.style),
                keeps_bar: newer.keeps_bar.or(picked.keeps_bar),
            };
            if status != 0 {
                // All else may work, so that doesn't wait for this.
                self.reports.is_refused = true;
                self.reports.retry_ms = Some(self.now_ms.saturating_add(RETRY_MS));
                return;
            }
            if self.reports.is_beside {
                // It is still to be told.
                self.reports.not_before_ms = self.now_ms.saturating_add(AGAIN_MS);
                return;
            }
            self.reports.again();
            self.say("can't reach Home Assistant".into());
            return self.back_off();
        }
        // This says nothing about the rest: with each failure to get that the panel reports again, so
        // the failures aren't over until the rest works.
        let answer = serde_json::from_slice::<Reported>(body).ok();
        let Some(answer) = answer.filter(|_| status == 200) else {
            // An older integration, or a guest who may only look. All else works.
            self.reports.is_refused = true;
            return;
        };
        self.reports.told = Some(core::mem::take(&mut self.reports.sent));
        if self.reports.sent_since == self.reports.cursor {
            self.take_news(answer.panel);
        }
    }

    pub(crate) fn take_panel(&mut self, told: Option<Told>) {
        match told {
            Some(Told::News(news)) if self.reports.polled_since == self.reports.cursor => {
                self.take_news(news);
            }
            Some(Told::News(_)) => {}
            Some(Told::Unknown) => self.reports.again(),
            None => {}
        }
    }

    fn take_news(&mut self, news: News) {
        self.reports.cursor = news.cursor;
        if let Some(seconds) = news.watch {
            self.watch(seconds);
        }
        if let Some(settings) = news.settings {
            self.configure(settings);
        }
        for command in news.commands {
            if command.kind == "show" {
                self.show_place(command);
            }
        }
    }

    /// Takes what Home Assistant has set. What was picked on the panel meanwhile is newer.
    fn configure(&mut self, settings: crate::api::Settings) {
        let (mut is_other, mut is_kept) = (false, false);
        let picked = &self.reports.picked;
        if let Some(style) = settings.style.filter(|_| picked.style.is_none())
            && style != self.config.style
        {
            self.config.style = style;
            (is_other, is_kept) = (true, true);
        }
        if let Some(keeps_bar) = settings.keeps_bar.filter(|_| picked.keeps_bar.is_none())
            && keeps_bar != self.config.keeps_bar
        {
            self.config.keeps_bar = keeps_bar;
            (is_other, is_kept) = (true, true);
        }
        if let Some(dark) = settings.dark
            && dark != self.config.dark
        {
            self.config.dark = dark;
            is_other = true;
        }
        let scales = self.scales();
        let set_up = SetUp {
            scale: settings.scale,
            font_scale: settings.font_scale,
            start: settings.start,
            layout: settings.layout,
        };
        let is_another_start = set_up.start != self.config.set_up.start;
        is_kept |= set_up != self.config.set_up;
        let layout = String::from(self.config.layout());
        self.config.set_up = set_up;
        is_other |= self.scales() != scales || self.config.layout() != layout;
        if is_kept {
            self.events.push_back(Event::Configured);
        }
        if is_another_start && self.start_elsewhere() {
            return;
        }
        if is_other {
            self.ask_again();
        }
    }

    /// Takes the dashboard to start on as it is now, and goes there if the panel was at its start.
    /// False if it wasn't, and stays.
    fn start_elsewhere(&mut self) -> bool {
        // One that is made for this panel is new in the list, and another may be the default.
        self.dashboards.clear();
        let was_there =
            self.dashboard == self.first && self.visit.is_none() && self.way_back.is_empty();
        if let Some(start) = &self.config.set_up.start {
            self.first.clone_from(start);
        }
        if was_there && !self.dashboard.is_empty() {
            // The list says which, if it's the default.
            self.go(String::new(), None);
        }
        was_there
    }

    /// Starts as the build has it, if what is on is a dashboard made for this panel that isn't there
    /// any more. Home Assistant may have forgotten the panel, or be an older one again.
    pub(crate) fn leave_lost_start(&mut self) -> bool {
        let is_lost = self.dashboard.starts_with(OWN) && self.config.set_up.start.is_some();
        if is_lost {
            self.config.set_up.start = None;
            self.events.push_back(Event::Configured);
            self.dashboards.clear();
            self.go(String::new(), None);
            // It may know this panel, and tell it anew.
            self.reports.again();
        }
        is_lost
    }

    /// Whether Home Assistant knows this panel.
    pub(crate) fn is_known(&self) -> bool {
        self.reports.told.is_some()
    }

    /// Whether somebody watches the screen from afar: post what is on it to
    /// [`frames_path`](Self::frames_path) as it changes.
    pub fn is_watched(&self) -> bool {
        self.now_ms < self.watched_until_ms
    }

    /// Takes the answer to a posted frame. Says whether it has arrived: if not, the whole screen has to
    /// follow.
    pub fn posted(&mut self, status: u16, body: &[u8]) -> bool {
        match serde_json::from_slice::<Posted>(body) {
            Ok(answer) if status == 200 => self.watch(answer.watch),
            // Not this panel any more, or an older integration.
            _ if status == 404 => self.watch(0),
            _ => {}
        }
        status == 200
    }

    fn watch(&mut self, seconds: u32) {
        self.watched_until_ms = self
            .now_ms
            .saturating_add(u64::from(seconds).saturating_mul(1000));
    }

    /// Where a frame is posted. `None` for a panel that Home Assistant doesn't know.
    pub fn frames_path(&self) -> Option<String> {
        let who = self.config.identity.as_ref().filter(|_| self.is_known())?;
        Some(format!("{API}/panels/{}/frame", encode(&who.id)))
    }

    /// Goes to a dashboard, or to one of its views, with nothing to go back to.
    fn go(&mut self, dashboard: String, view: Option<String>) {
        self.way_back.clear();
        self.visit = None;
        self.set_dashboard(dashboard);
        self.config.view = 0;
        self.leave_place();
        self.wanted_view = view.unwrap_or_default();
    }

    fn show_place(&mut self, command: Command) {
        let Some(dashboard) = command.dashboard else {
            return;
        };
        if command.seconds == 0 {
            return self.go(dashboard, command.view);
        }
        // Shown one after the other, they all go back to where the first was shown.
        let visit = self.visit.take().unwrap_or_else(|| Visit {
            from: Place {
                dashboard: self.dashboard.clone(),
                view: self.config.view,
                screen: self.screen().map(ToString::to_string).unwrap_or_default(),
            },
            depth: self.way_back.len(),
            for_ms: 0,
            until_ms: 0,
        });
        let mut way_back: Vec<Place> = core::mem::take(&mut self.way_back);
        way_back.truncate(visit.depth);
        way_back.push(visit.from.clone());
        self.way_back = way_back;
        self.set_dashboard(dashboard);
        self.config.view = 0;
        self.leave_place();
        self.wanted_view = command.view.unwrap_or_default();
        let for_ms = u64::from(command.seconds).saturating_mul(1000);
        self.visit = Some(Visit {
            for_ms,
            until_ms: self.now_ms.saturating_add(for_ms),
            ..visit
        });
    }

    /// Goes back from what the panel was made to show, once its time is over.
    pub(crate) fn end_visit(&mut self) {
        let Some(visit) = &self.visit else { return };
        if self.way_back.len() <= visit.depth {
            // Somebody went back already.
            self.visit = None;
        } else if self.now_ms >= visit.until_ms {
            let depth = visit.depth.saturating_add(1);
            self.visit = None;
            self.way_back.truncate(depth);
            self.go_back();
        }
    }
}
