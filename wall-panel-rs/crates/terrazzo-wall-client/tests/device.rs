//! The panel as a device of Home Assistant: what it says of itself, and what it does when told.
#![expect(
    clippy::panic,
    clippy::arithmetic_side_effects,
    reason = "a test stops at the first request it did not expect"
)]
use serde_json::{Value, json};
use terrazzo_wall_client::{Config, Event, Identity, Method, Request, SetUp, Step, WallClient};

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
fn it_registers_later_when_home_assistant_fails_at_it() {
    let mut home = Home::new();
    let report = home.next();
    home.client.handle(&report, 503, b"");
    let poll = home.settle();
    assert!(!poll.path.contains("panel="), "all else works meanwhile");
    home.wait(59_999);
    home.client
        .handle(&poll, 200, br#"{"cursor": "1-9", "cards": {}}"#);
    let poll = home.next();
    assert!(poll.path.contains("/values/"), "{}", poll.path);
    home.wait(60_000);
    home.client
        .handle(&poll, 200, br#"{"cursor": "1-10", "cards": {}}"#);
    said(&home.next());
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

/// What the answers of a Home Assistant that has chosen views for this panel have.
fn with_own_dashboard(home: &mut Home, settings: &Value) {
    home.tell(&json!({"cursor": "2.1", "settings": settings}));
}

#[test]
fn it_takes_another_size_and_its_own_again() {
    let mut home = running();
    with_own_dashboard(&mut home, &json!({"scale": 2, "font_scale": 1.25}));
    let mut events = core::iter::from_fn(|| home.client.event());
    assert!(events.any(|event| event == Event::Configured));
    assert_eq!(home.client.scales(), [2.0, 1.25]);
    assert_eq!(home.client.set_up().scale, Some(2.0));
    let poll = home.settle();
    let size = "font_scale=1.25&width=400&height=240";
    assert!(poll.path.contains(size), "{}", poll.path);
    home.tell(&json!({"cursor": "3.1", "settings": {"scale": null, "font_scale": null}}));
    assert_eq!(home.client.scales(), [1.0, 1.0]);
    assert_eq!(home.client.set_up(), &SetUp::default());
}

#[test]
fn it_fills_its_screens_with_rich_cards_when_told() {
    let mut home = running();
    with_own_dashboard(&mut home, &json!({"layout": "rich"}));
    assert!(home.settle().path.contains("&layout=rich"));
    home.wait(0);
    home.wait(400);
    let report = home.next();
    assert_eq!(
        said(&report)["layout"],
        "rich",
        "the app shows what is in use"
    );
    home.answer(&report, &json!({"panel": {"cursor": "2.2"}}));
    // One from a newer integration is no reason to lose what it knows.
    home.tell(&json!({"cursor": "3.1", "settings": {"layout": "huge"}}));
    assert!(!home.settle().path.contains("&layout="));
}

#[test]
fn it_goes_to_the_views_chosen_for_it_and_back_to_its_own() {
    let mut home = running();
    with_own_dashboard(&mut home, &json!({"start": "terrazzo-panel.esp32s3-0011"}));
    let list = home.next();
    assert_eq!(
        list.path,
        format!("{API}/dashboards?panel=esp32s3-0011"),
        "its own is new in the list"
    );
    home.settle();
    assert_eq!(home.screen(), "terrazzo-panel.esp32s3-0011-0");
    home.tell(&json!({"cursor": "3.1", "settings": {"start": null}}));
    home.settle();
    assert_eq!(home.screen(), "home-0", "the default one");
}

#[test]
fn somebody_elsewhere_stays_there_when_the_start_changes() {
    let mut home = running();
    assert!(home.client.switch_dashboard("door"));
    home.settle();
    with_own_dashboard(&mut home, &json!({"start": "terrazzo-panel.esp32s3-0011"}));
    home.settle();
    assert_eq!(home.screen(), "door-0");
}

#[test]
fn a_dashboard_of_its_own_that_is_gone_isnt_waited_for() {
    let mut home = running();
    with_own_dashboard(&mut home, &json!({"start": "terrazzo-panel.esp32s3-0011"}));
    loop {
        let request = home.next();
        if request.path.contains("/dashboards/terrazzo-panel.") {
            home.client.handle(&request, 404, b"{}");
            break;
        }
        let list = json!({"dashboards": [{"url_path": "home", "default": true}]});
        home.answer(&request, &list);
    }
    assert_eq!(home.client.set_up().start, None);
    home.settle();
    assert_eq!(home.screen(), "home-0");
}

#[test]
fn it_is_watched_for_as_long_as_it_is_told() {
    let mut home = running();
    assert!(!home.client.is_watched());
    let path = format!("{API}/panels/esp32s3-0011/frame");
    assert_eq!(home.client.frames_path(), Some(path));
    home.tell(&json!({"cursor": "1.5", "watch": 60}));
    assert!(home.client.is_watched());
    assert_eq!(home.client.step(), Step::WaitMs(200));
    assert!(home.next().path.contains("&wait=0"), "it holds no poll");
    home.wait(59_000);
    assert!(home.client.is_watched());
    home.wait(1_000);
    assert!(!home.client.is_watched());
    assert!(home.client.posted(200, br#"{"watch": 30}"#));
    assert!(home.client.is_watched());
    assert!(!home.client.posted(409, b"{}"), "the whole screen again");
    assert!(home.client.is_watched());
    home.tell(&json!({"cursor": "1.6", "watch": 0}));
    assert!(!home.client.is_watched());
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
