//! The real client against the made-up home, as a panel runs them.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::panic,
    clippy::unwrap_used
)]
use std::collections::BTreeMap;

use terrazzo_wall_client::{Config, Event, Method, Request, Step, Value, WallClient};
use terrazzo_wall_sample::{Answer, Sample};

struct Panel {
    client: WallClient,
    home: Sample,
    now_ms: u64,
    values: BTreeMap<String, Value>,
    shown: Vec<String>,
    status: String,
}

impl Panel {
    fn new() -> Self {
        Self {
            client: WallClient::new(Config::default()),
            home: Sample::new(),
            now_ms: 0,
            values: BTreeMap::new(),
            shown: Vec::new(),
            status: String::new(),
        }
    }

    /// Makes the next request, and waits for its answer.
    fn step(&mut self) -> Request {
        let request = match self.client.step() {
            Step::Request(request) => request,
            Step::WaitMs(ms) => panic!("waits {ms} ms: {}", self.status),
        };
        let deadline = self.now_ms + u64::from(request.timeout_ms);
        loop {
            match self.home.answer(self.now_ms, &request) {
                Answer::Now(status, body) => {
                    self.client.handle(&request, status, &body);
                    self.take_events();
                    return request;
                }
                Answer::At { ms } => {
                    assert!(ms > self.now_ms && ms < deadline);
                    self.now_ms = ms;
                }
            }
        }
    }

    fn take_events(&mut self) {
        while let Some(event) = self.client.event() {
            match event {
                Event::Set { name, value } => {
                    self.values.insert(name, value);
                }
                Event::Show { screen, design } => {
                    assert!(!self.client.design(&design).unwrap().is_empty());
                    self.shown.push(screen);
                }
                Event::Status(status) => self.status = status,
                // The sample home has no pictures.
                Event::Nothing | Event::Picture | Event::Configured | Event::Tapped(_) => {}
            }
        }
    }

    /// Goes on until every design is here and a poll is next.
    fn settle(&mut self) {
        while !self.step().path.contains("&since=") {}
    }

    fn tap(&mut self, slot: &str) {
        self.client.tap(&format!(
            r#"{{"type":"HaAction.Toggle","entityId":"{slot}"}}"#
        ));
        assert_eq!(self.step().method, Method::Post);
        self.step();
    }

    fn is(&self, name: &str, value: impl Into<String>) {
        let value = Value::Text(value.into());
        assert_eq!(self.values.get(name), Some(&value), "{name}");
    }
}

#[test]
fn every_screen_of_every_dashboard_shows() {
    let mut panel = Panel::new();
    panel.settle();
    let dashboards: Vec<String> = panel
        .client
        .dashboards()
        .iter()
        .map(|d| d.0.clone())
        .collect();
    assert_eq!(dashboards.len(), 2);
    for dashboard in dashboards {
        assert!(panel.client.switch_dashboard(&dashboard));
        panel.shown.clear();
        panel.settle();
        let (at, count) = panel.client.position();
        assert_eq!(at, 0);
        for _ in 1..count {
            panel.client.page(true);
            panel.take_events();
        }
        assert_eq!(panel.shown.len(), count, "{dashboard}");
        assert_eq!(panel.client.errors().count(), 0);
        assert_eq!(panel.status, "");
    }
}

#[test]
fn a_poll_is_held_until_something_changes() {
    let mut panel = Panel::new();
    panel.settle();
    panel.is("USER:sensor.s2.state", "20.9 °C");
    let mut seen = Vec::new();
    for _ in 0..40 {
        let before = panel.now_ms;
        panel.step();
        assert!(panel.now_ms > before && panel.now_ms <= before + 25_000);
        seen.push(panel.values["USER:sensor.s2.state"].clone());
    }
    seen.dedup();
    let text = |state: &str| Value::Text(format!("{state} °C"));
    let there_and_back = ["20.9", "21.2", "21.4", "21.7", "21.4", "21.2", "20.9"].map(text);
    assert!(
        seen.windows(7).any(|seen| *seen == there_and_back),
        "{seen:?}"
    );
    // The design stays up all the while.
    assert_eq!(panel.shown.len(), 1);
}

#[test]
fn a_tap_switches_what_is_behind_the_slot() {
    let mut panel = Panel::new();
    panel.settle();
    panel.is("USER:switch.s3.state", "Off");
    panel.is("USER:light.s0.state", "Off");
    let before = panel.now_ms;
    panel.tap("switch.s3");
    assert_eq!(panel.now_ms, before, "at once");
    panel.is("USER:switch.s3.state", "On");
    // The same switch in the other card, and nothing else.
    panel.is("USER:switch.s7.state", "On");
    panel.is("USER:light.s0.state", "Off");
    panel.tap("switch.s7");
    panel.is("USER:switch.s3.state", "Off");
    // A reading can't be switched.
    let before = panel.now_ms;
    panel.tap("sensor.s2");
    assert!(panel.now_ms > before, "nothing to say at once");
}

#[test]
fn a_state_with_a_design_of_its_own_brings_it() {
    let mut panel = Panel::new();
    panel.settle();
    assert_eq!(panel.shown.len(), 1);
    panel.is("USER:cover.s1.state", "Closed");
    panel.tap("cover.s1");
    // It may have to be fetched first.
    panel.settle();
    panel.is("USER:cover.s1.state", "Open");
    assert_eq!(panel.shown.len(), 2);
}

#[test]
fn what_isnt_there_is_an_error() {
    let mut home = Sample::new();
    let mut panel = Panel::new();
    let Step::Request(mut request) = panel.client.step() else {
        panic!("the first step is a request");
    };
    for path in [
        "dashboards/none",
        "values/none?screens=0",
        "values/sample-home?screens=9",
        "blobs/00.rc",
        "",
        "x",
    ] {
        request.path = format!("/api/terrazzo/wall/v1/{path}");
        let Answer::Now(404, body) = home.answer(0, &request) else {
            panic!("{path}");
        };
        assert!(String::from_utf8_lossy(&body).contains("message"));
    }
}
