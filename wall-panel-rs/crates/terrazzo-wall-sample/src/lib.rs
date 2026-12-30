//! A made-up home that answers a wall panel's requests as the
//! [wall display API](../../../../docs/architecture/wall-display-api.md) does: designs, values that
//! change with time, held polls, and taps that switch things.
//!
//! The screens were recorded from the real design server by `record.py`, with every state their
//! entities take. So the client and the player do all they would do with a real home, and nothing
//! here needs a network. `SAMPLE_HOME` names another recording to build with.
#![no_std]
extern crate alloc;

use alloc::borrow::Cow;
use alloc::collections::{BTreeMap, BTreeSet};
use alloc::string::{String, ToString};
use alloc::vec::Vec;

use serde::Deserialize;
use serde_json::{Map, Value, json};
use terrazzo_wall_client::{Method, Request};

// `RECORDED`, and `DESIGNS` by the start of their hash.
include!(concat!(env!("OUT_DIR"), "/home.rs"));

const API: &str = "/api/terrazzo/wall/v1/";
const ETAG: &str = "sample";

/// What the home says to a request.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Answer {
    /// Its HTTP status and body.
    Now(u16, Cow<'static, [u8]>),
    /// Nothing has changed yet: ask the same again then, or drop it.
    At {
        /// In the milliseconds the request came with.
        ms: u64,
    },
}

#[derive(Deserialize)]
struct Recorded {
    entities: BTreeMap<String, Kind>,
    dashboards: Vec<Dashboard>,
}

/// How an entity moves through its states.
#[derive(Deserialize)]
struct Kind {
    states: usize,
    /// With time, there and back. Without it, a tap goes to the next.
    every_s: Option<u64>,
}

#[derive(Deserialize)]
struct Dashboard {
    url_path: String,
    title: String,
    views: Vec<View>,
}

#[derive(Deserialize)]
struct View {
    title: String,
    path: String,
    screens: Vec<Screen>,
}

#[derive(Deserialize)]
struct Screen {
    id: String,
    /// The entity behind each of the design's slots.
    slots: Vec<String>,
    /// The values that never change.
    fixed: Map<String, Value>,
    /// What each state of an entity sets.
    changes: BTreeMap<String, Vec<Map<String, Value>>>,
    designs: Vec<Design>,
}

#[derive(Deserialize)]
struct Design {
    /// The states it is for, of the entities that make a difference.
    when: BTreeMap<String, usize>,
    sha: String,
}

#[derive(Clone, Copy, Default)]
struct Now {
    state: usize,
    /// The version that brought it.
    since: u64,
}

struct Poll {
    path: String,
    until_ms: u64,
}

/// The home. Each has its own state, which starts over with it.
pub struct Sample {
    recorded: Recorded,
    blobs: &'static [(&'static str, &'static [u8])],
    now: BTreeMap<String, Now>,
    /// Counts up with every change: the API's cursor.
    version: u64,
    poll: Option<Poll>,
}

impl Default for Sample {
    fn default() -> Self {
        Self::new()
    }
}

impl Sample {
    /// The home in the build, with everything off and closed.
    pub fn new() -> Self {
        Self::recorded(RECORDED, DESIGNS)
    }

    /// One from another recording: its JSON, and its designs by the start of their hash. Empty if
    /// the JSON isn't a recording.
    pub fn recorded(json: &str, blobs: &'static [(&'static str, &'static [u8])]) -> Self {
        let recorded = serde_json::from_str(json);
        let recorded = recorded.unwrap_or(Recorded {
            entities: BTreeMap::new(),
            dashboards: Vec::new(),
        });
        let names = recorded.entities.keys().cloned();
        Self {
            now: names.map(|name| (name, Now::default())).collect(),
            recorded,
            blobs,
            version: 1,
            poll: None,
        }
    }

    /// Answers a request at a time that only goes forward.
    pub fn answer(&mut self, now_ms: u64, request: &Request) -> Answer {
        self.pass_time(now_ms);
        let path = request.path.strip_prefix(API).unwrap_or_default();
        let (path, query) = path.split_once('?').unwrap_or((path, ""));
        let mut parts = path.split('/');
        let parts = [(); 3].map(|()| parts.next().unwrap_or_default());
        match (request.method, parts) {
            (Method::Get, ["dashboards", "", _]) => self.dashboards(),
            (Method::Get, ["dashboards", dashboard, ""]) => self.layout(dashboard),
            (Method::Get, ["values", dashboard, ""]) => {
                let held = self.hold(now_ms, &request.path, query);
                self.values(now_ms, dashboard, query, held)
            }
            (Method::Get, ["blobs", file, ""]) => blob(self.blobs, file),
            (Method::Post, ["actions", dashboard, screen]) => {
                self.act(dashboard, screen, &request.body)
            }
            // Nothing in the sample has recorded details.
            (Method::Post, ["details", ..]) => ok(json!({ "dashboard": null })),
            _ => error(404, "No such thing in the sample"),
        }
    }

    fn pass_time(&mut self, now_ms: u64) {
        for (name, kind) in &self.recorded.entities {
            let Some(every_s) = kind.every_s else {
                continue;
            };
            let steps = (now_ms / 1000).checked_div(every_s).unwrap_or(0);
            let last = kind.states.saturating_sub(1) as u64;
            // There and back again.
            let at = steps.checked_rem(last.saturating_mul(2)).unwrap_or(0);
            let state = at.min(last.saturating_mul(2).saturating_sub(at)) as usize;
            set(&mut self.now, &mut self.version, name, |_| state);
        }
    }

    fn dashboards(&self) -> Answer {
        let list = self.recorded.dashboards.iter().enumerate().map(|(i, d)| {
            json!({
                "url_path": d.url_path, "title": d.title, "icon": null, "mode": "storage",
                "default": i == 0, "layout": alloc::format!("{API}dashboards/{}", d.url_path),
            })
        });
        ok(json!({ "dashboards": list.collect::<Vec<_>>() }))
    }

    fn find(&self, url_path: &str) -> Option<&Dashboard> {
        let mut dashboards = self.recorded.dashboards.iter();
        dashboards.find(|d| d.url_path == url_path)
    }

    fn layout(&self, url_path: &str) -> Answer {
        let Some(dashboard) = self.find(url_path) else {
            return error(404, "No such dashboard");
        };
        let views = dashboard
            .views
            .iter()
            .enumerate()
            .map(|(i, v)| json!({ "index": i, "title": v.title, "path": v.path }));
        ok(json!({
            "dashboard": url_path, "title": dashboard.title, "etag": ETAG,
            "views": views.collect::<Vec<_>>(),
        }))
    }

    /// When to answer this poll though nothing has changed. A host asks again with the same one.
    fn hold(&mut self, now_ms: u64, path: &str, query: &str) -> Option<u64> {
        let poll = self.poll.take().filter(|poll| poll.path == path);
        let poll = poll.unwrap_or_else(|| {
            let wait_s: u64 = get(query, "wait").and_then(|s| s.parse().ok()).unwrap_or(0);
            Poll {
                path: path.to_string(),
                until_ms: now_ms.saturating_add(wait_s.min(55).saturating_mul(1000)),
            }
        });
        let until_ms = poll.until_ms;
        (now_ms < until_ms).then(|| {
            self.poll = Some(poll);
            until_ms
        })
    }

    fn values(&mut self, now_ms: u64, url_path: &str, query: &str, held: Option<u64>) -> Answer {
        let view: usize = get(query, "screens")
            .and_then(|view| view.parse().ok())
            .unwrap_or(0);
        let since = get(query, "since").and_then(|cursor| cursor.parse::<u64>().ok());
        // One from before a restart is of no use.
        let since = since.filter(|since| *since <= self.version);
        let Some(view) = self.find(url_path).and_then(|d| d.views.get(view)) else {
            return error(404, "No such dashboard");
        };
        let cards: Map<String, Value> = view
            .screens
            .iter()
            .filter_map(|screen| Some((screen.id.clone(), self.card(screen, since)?)))
            .collect();
        if let (true, Some(until_ms)) = (cards.is_empty(), held) {
            // Whatever changes by itself does so on a whole second.
            let second = (now_ms / 1000).saturating_add(1).saturating_mul(1000);
            return Answer::At {
                ms: second.min(until_ms),
            };
        }
        let ids = view.screens.iter().map(|screen| screen.id.as_str());
        let mut answer = json!({
            "cursor": self.version.to_string(), "etag": ETAG, "reset": since.is_none(),
            "cards": cards, "screens": ids.collect::<Vec<_>>(),
        });
        if let (Some(_), Some(answer)) = (since, answer.as_object_mut()) {
            answer.remove("screens");
        }
        self.poll = None;
        ok(answer)
    }

    /// What to say of a screen to a panel that knows it as it was at `since`. `None`: nothing.
    fn card(&self, screen: &Screen, since: Option<u64>) -> Option<Value> {
        let state = |entity: &String| self.now.get(entity).copied().unwrap_or_default();
        let changed: BTreeSet<&String> = screen
            .changes
            .keys()
            .filter(|entity| since.is_none_or(|since| state(entity).since > since))
            .collect();
        // A screen of nothing that changes is still there to begin with.
        if changed.is_empty() && since.is_some() {
            return None;
        }
        let has_new_design = screen
            .designs
            .iter()
            .any(|design| design.when.keys().any(|entity| changed.contains(entity)));
        let is_whole = since.is_none() || has_new_design;

        let mut values = Map::new();
        if is_whole {
            values.extend(screen.fixed.clone());
        }
        for (entity, states) in &screen.changes {
            if is_whole || changed.contains(entity) {
                let set = states.get(state(entity).state).cloned();
                values.extend(set.unwrap_or_default());
            }
        }
        if !is_whole {
            return Some(json!({ "values": values }));
        }
        let design = screen.designs.iter().find(|design| {
            let mut when = design.when.iter();
            when.all(|(entity, at)| state(entity).state == *at)
        })?;
        Some(json!({
            "design": design.sha, "rc": alloc::format!("{API}blobs/{}.rc", design.sha),
            "exact": true, "values": values,
        }))
    }

    /// Runs a tap: the next state of the entity behind the slot, or the card's first.
    fn act(&mut self, url_path: &str, screen: &str, body: &str) -> Answer {
        let screens = self.find(url_path).into_iter().flat_map(|d| &d.views);
        let mut screens = screens.flat_map(|view| &view.screens);
        let Some(screen) = screens.find(|s| s.id == screen) else {
            return error(404, "No such card");
        };
        let slot = slot(body).unwrap_or(0);
        let entity = screen.slots.get(slot).or(screen.slots.first());
        let Some((name, kind)) = entity.and_then(|name| self.recorded.entities.get_key_value(name))
        else {
            return ok(json!({ "ran": null, "action": { "kind": "None" } }));
        };
        if kind.every_s.is_some() {
            let action = json!({ "kind": "MoreInfo", "entity_id": name });
            return ok(json!({ "ran": null, "action": action }));
        }
        set(&mut self.now, &mut self.version, name, |state| {
            state
                .saturating_add(1)
                .checked_rem(kind.states)
                .unwrap_or(0)
        });
        let action = json!({ "kind": "Toggle", "entity_id": name });
        ok(json!({ "ran": "homeassistant.toggle", "action": action }))
    }
}

fn set(
    now: &mut BTreeMap<String, Now>,
    version: &mut u64,
    entity: &str,
    next: impl FnOnce(usize) -> usize,
) {
    let Some(now) = now.get_mut(entity) else {
        return;
    };
    let state = next(now.state);
    if state != now.state {
        *version = version.saturating_add(1);
        *now = Now {
            state,
            since: *version,
        };
    }
}

/// The slot an `ha` host action is for: the 3 of `"entityId": "light.s3"`.
fn slot(body: &str) -> Option<usize> {
    let body: Value = serde_json::from_str(body).ok()?;
    let action: Value = serde_json::from_str(body.get("action")?.as_str()?).ok()?;
    let (_, slot) = action.get("entityId")?.as_str()?.rsplit_once(".s")?;
    slot.parse().ok()
}

fn blob(blobs: &[(&str, &'static [u8])], file: &str) -> Answer {
    let sha = file.strip_suffix(".rc").unwrap_or(file);
    match blobs.iter().find(|(name, _)| sha.starts_with(name)) {
        Some((_, design)) => Answer::Now(200, Cow::Borrowed(design)),
        None => error(404, "No such design"),
    }
}

fn get<'a>(query: &'a str, name: &str) -> Option<&'a str> {
    let mut pairs = query.split('&').filter_map(|pair| pair.split_once('='));
    pairs.find_map(|(key, value)| (key == name).then_some(value))
}

fn ok(body: Value) -> Answer {
    Answer::Now(200, body.to_string().into_bytes().into())
}

fn error(status: u16, message: &str) -> Answer {
    let body = json!({ "message": message });
    Answer::Now(status, body.to_string().into_bytes().into())
}
