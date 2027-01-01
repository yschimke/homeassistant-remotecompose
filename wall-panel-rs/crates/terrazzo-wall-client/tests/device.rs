//! The panel as a device of Home Assistant: what it says of itself, and what it does when told.
#![expect(
    clippy::panic,
    clippy::arithmetic_side_effects,
    reason = "a test stops at the first request it did not expect"
)]
use serde_json::{Value, json};
use terrazzo_wall_client::{Config, Event, Identity, Method, Request, Step, WallClient};

const API: &str = "/api/terrazzo/wall/v1";

struct Home {
    client: WallClient,
    now_ms: u64,
    cursor: u32,
}

impl Home {
    fn new() -> Self {
        let identity = Identity {
            id: "esp32s3-0011".into(),
            name: "Kitchen".into(),
            model: "ESP32".into(),
            version: "abc".into(),
        };
        let client = WallClient::new(Config {
            identity: Some(identity),
            ..Config::default()
        });
        Self {
            client,
            now_ms: 0,
            cursor: 0,
        }
    }

    /// Lets time pass.
    fn wait(&mut self, ms: u64) {
        self.now_ms += ms;
        self.client.set_time(self.now_ms);
    }

    #[track_caller]
    fn next(&mut self) -> Request {
        match self.client.step() {
            Step::Request(request) => request,
            Step::WaitMs(ms) => panic!("waits {ms} ms"),
        }
    }

    fn answer(&mut self, request: &Request, body: &Value) {
        self.client
            .handle(request, 200, body.to_string().as_bytes());
    }

    /// Answers what the panel asks for until it holds a poll, which is returned. Each view has one
    /// screen, named after its dashboard.
    fn settle(&mut self) -> Request {
        loop {
            let request = self.next();
            let path = request.path.clone();
            let path = path.strip_prefix(API).unwrap_or(&path);
            let (path, query) = path.split_once('?').unwrap_or((path, ""));
            if let Some(dashboard) = path.strip_prefix("/values/") {
                if query.contains("since=1-") {
                    return request;
                }
                self.cursor += 1;
                let screens = query.split('&').next().unwrap_or_default();
                let screen = format!("{dashboard}-{}", screens.trim_start_matches("screens="));
                self.answer(
                    &request,
                    &json!({
                        "cursor": format!("1-{}", self.cursor), "etag": "e", "screens": [screen],
                        "cards": {screen.clone(): {"design": "d", "rc": "/rc", "values": {}}},
                    }),
                );
            } else if path == "/dashboards" {
                self.answer(
                    &request,
                    &json!({"dashboards": [
                    {"url_path": "home", "title": "Home", "default": true},
                    {"url_path": "door", "title": "Door"}]}),
                );
            } else if path.starts_with("/dashboards/") {
                self.answer(
                    &request,
                    &json!({"etag": "e", "views": [
                    {"path": "first", "title": "First"}, {"path": "second", "title": "Second"}]}),
                );
            } else if path.starts_with("/panels/") {
                self.answer(&request, &json!({"panel": {"cursor": "1.1"}}));
            } else {
                self.client.handle(&request, 200, b"rc");
            }
        }
    }

    /// Ends the poll with this for the panel.
    fn tell(&mut self, panel: &Value) {
        let poll = self.settle();
        self.answer(
            &poll,
            &json!({"cursor": format!("1-{}", self.cursor), "etag": "e", "panel": panel}),
        );
    }

    fn show(&mut self, dashboard: &str, view: Option<&str>, seconds: u32) {
        let show = json!({"id": 2, "kind": "show", "dashboard": dashboard, "view": view, "seconds": seconds});
        self.tell(&json!({"cursor": "1.2", "commands": [{"kind": "dance"}, show]}));
        self.settle();
    }

    fn screen(&self) -> &str {
        self.client.screen().unwrap_or_default()
    }
}

/// A panel that is up, and has told what it shows.
fn running() -> Home {
    let mut home = Home::new();
    home.settle();
    home.wait(0);
    home.wait(400);
    home.settle();
    home.wait(0);
    assert!(!home.client.is_report_waiting());
    home
}

fn said(request: &Request) -> Value {
    assert_eq!(request.method, Method::Post);
    assert_eq!(request.path, format!("{API}/panels/esp32s3-0011"));
    serde_json::from_str(&request.body).unwrap_or_default()
}

#[test]
fn it_says_who_it_is_before_all_else() {
    let mut home = Home::new();
    let report = home.next();
    let said = said(&report);
    assert_eq!(said["name"], "Kitchen");
    assert_eq!(said["width"], 800);
    assert!(said.get("dashboard").is_none(), "{said}");
    let settings = json!({"style": "ikea", "keeps_bar": true, "dark": null, "start": "door"});
    home.answer(
        &report,
        &json!({"panel": {"cursor": "4.9", "settings": settings}}),
    );
    assert_eq!(home.client.event(), Some(Event::Configured));
    let poll = home.settle();
    assert_eq!(home.screen(), "door-0", "it starts where it is set to");
    assert!(poll.path.contains("&style=ikea"), "{}", poll.path);
    assert!(
        poll.path.ends_with("&panel=esp32s3-0011&panel_since=4.9"),
        "{}",
        poll.path
    );
}

#[test]
fn it_works_with_a_home_assistant_that_takes_no_reports() {
    for status in [403, 404] {
        let mut home = Home::new();
        let report = home.next();
        home.client.handle(&report, status, b"");
        let poll = home.settle();
        assert!(!poll.path.contains("panel="), "{}", poll.path);
        home.wait(1000);
        assert!(!home.client.is_report_waiting());
        // That one may be newer when it is back.
        home.client.handle(&poll, 0, b"");
        assert!(matches!(home.client.step(), Step::WaitMs(_)));
        said(&home.next());
    }
}

#[test]
fn it_tells_what_it_shows_once_that_stays() {
    let mut home = running();
    home.client.page(true);
    home.settle();
    home.wait(0);
    home.wait(200);
    assert!(!home.client.is_report_waiting());
    home.wait(200);
    assert!(home.client.is_report_waiting());
    let report = home.next();
    let what = said(&report);
    assert_eq!(
        (
            &what["dashboard"],
            &what["view"],
            &what["view_title"],
            &what["screen"]
        ),
        (
            &json!("home"),
            &json!(1),
            &json!("Second"),
            &json!("home-1")
        )
    );
}

#[test]
fn it_shows_a_view_and_goes_back() {
    let mut home = running();
    home.show("door", Some("second"), 30);
    assert_eq!(home.screen(), "door-1");
    home.wait(20_000);
    home.client.touched();
    home.wait(20_000);
    assert_eq!(home.screen(), "door-1", "a touch keeps it for longer");
    home.wait(10_000);
    home.settle();
    assert_eq!(home.screen(), "home-0");
    assert!(!home.client.can_go_back());
}

#[test]
fn what_is_shown_meanwhile_goes_back_to_the_same_place() {
    let mut home = running();
    home.client.page(true);
    home.show("door", None, 30);
    home.show("door", Some("second"), 10);
    home.wait(10_000);
    home.settle();
    assert_eq!(home.screen(), "home-1");
}

/// The way back may be within the view: only the number tells a host to end its poll then.
#[test]
fn going_back_ends_the_poll_within_a_view_too() {
    let mut home = running();
    home.show("home", None, 10);
    let number = home.client.place_number();
    home.wait(9_999);
    assert_eq!(home.client.place_number(), number);
    home.wait(1);
    assert_ne!(home.client.place_number(), number);
}

#[test]
fn somebody_who_went_back_stays_there() {
    let mut home = running();
    home.show("door", None, 30);
    assert!(home.client.go_back());
    home.settle();
    home.client.page(true);
    home.settle();
    home.wait(60_000);
    home.settle();
    assert_eq!(home.screen(), "home-1");
}

#[test]
fn without_a_time_it_stays() {
    let mut home = running();
    home.show("door", None, 0);
    home.wait(1_000_000);
    home.settle();
    assert_eq!(home.screen(), "door-0");
    assert!(!home.client.can_go_back());
}

#[test]
fn what_is_picked_on_it_is_told_and_isnt_undone() {
    let mut home = running();
    home.client.set_style("braun");
    // Home Assistant has yet to hear of it.
    home.tell(&json!({"cursor": "2.1", "settings": {"style": "ikea"}}));
    assert_eq!(home.client.style(), "braun");
    home.settle();
    home.wait(0);
    home.wait(400);
    let report = home.next();
    assert_eq!(said(&report)["picked"], json!({"style": "braun"}));
    // It isn't lost with the connection.
    home.client.handle(&report, 0, b"");
    assert!(matches!(home.client.step(), Step::WaitMs(_)));
    assert_eq!(said(&home.next())["picked"], json!({"style": "braun"}));
}

#[test]
fn one_that_was_deleted_registers_again() {
    let mut home = running();
    home.tell(&Value::Null);
    said(&home.next());
}

/// Home Assistant answers the report, but all else fails: the panel asks less and less often.
#[track_caller]
fn asks_less_often(status: u16, body: &Value) {
    let mut home = running();
    let mut poll = home.settle();
    let mut waits = Vec::new();
    for _ in 0..4 {
        home.client.handle(&poll, 502, b"");
        let Step::WaitMs(ms) = home.client.step() else {
            panic!("asks again at once");
        };
        waits.push(ms);
        home.wait(ms.into());
        let report = home.next();
        assert_eq!(report.path, format!("{API}/panels/esp32s3-0011"));
        home.client
            .handle(&report, status, body.to_string().as_bytes());
        poll = home.next();
        assert!(poll.path.contains("/values/"), "{}", poll.path);
    }
    assert_eq!(waits, [2_500, 5_000, 10_000, 20_000]);
    // Once it works, the next failure starts over.
    home.answer(&poll, &json!({"cursor": "1-9", "etag": "e"}));
    let poll = home.settle();
    home.client.handle(&poll, 502, b"");
    assert!(matches!(home.client.step(), Step::WaitMs(2_500)));
}

#[test]
fn a_report_that_is_taken_doesnt_end_the_waits() {
    asks_less_often(200, &json!({"panel": {"cursor": "1.1"}}));
}

#[test]
fn a_report_that_is_refused_doesnt_end_the_waits() {
    asks_less_often(404, &json!({}));
}
