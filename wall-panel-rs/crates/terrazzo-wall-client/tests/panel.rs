//! The client against a scripted Home Assistant: each step names the request it expects.
#![expect(
    clippy::panic,
    reason = "a test stops at the first request it did not expect"
)]
use terrazzo_wall_client::{Config, Event, Method, Step, Value, WallClient};

const DASHBOARDS: &str = r#"{"dashboards": [
  {"url_path": "lovelace", "title": "Overview", "default": false},
  {"url_path": "wall-panel", "title": "Wall panel", "default": true}]}"#;
const LAYOUT: &str = r#"{"dashboard": "wall-panel", "etag": "e1", "views": [
  {"index": 0, "path": "home", "title": "Home"}, {"index": 1, "path": "lights", "title": "Lights"}]}"#;
const FIRST: &str = r#"{"cursor": "1-1", "etag": "e1", "screens": ["a", "b"], "cards": {
  "a": {"design": "d1", "rc": "/rc/d1", "values": {
    "light.s0.is_on": true, "light.s0.state": "On", "sensor.s1.numeric_state": null,
    "camera.s0.picture_url": "/pictures/x", "HA:sun.sun.elevation": 12.5}},
  "b": {"design": "d2", "rc": "/rc/d2", "values": {"sensor.s0.count": 3}}}}"#;

fn config() -> Config {
    Config {
        wait_s: 25,
        ..Config::default()
    }
}

/// Answers the next request, which must be for a path that starts with `path`.
#[track_caller]
fn answer(client: &mut WallClient, path: &str, status: u16, body: &str) -> String {
    match client.step() {
        Step::Request(request) => {
            assert!(
                request.path.starts_with(path),
                "asked for {}, not {path}",
                request.path
            );
            client.handle(&request, status, body.as_bytes());
            request.path
        }
        Step::WaitMs(ms) => panic!("waits {ms} ms, not a request for {path}"),
    }
}

fn events(client: &mut WallClient) -> Vec<Event> {
    std::iter::from_fn(|| client.event()).collect()
}

fn set(name: &str, value: Value) -> Event {
    Event::Set {
        name: name.into(),
        value,
    }
}

fn show(screen: &str, design: &str) -> Event {
    Event::Show {
        screen: screen.into(),
        design: design.into(),
    }
}

const API: &str = "/api/terrazzo/wall/v1";

/// A panel with its first view up.
fn loaded(config: Config) -> WallClient {
    let mut client = WallClient::new(config);
    answer(&mut client, &format!("{API}/dashboards"), 200, DASHBOARDS);
    answer(
        &mut client,
        &format!("{API}/dashboards/wall-panel"),
        200,
        LAYOUT,
    );
    answer(
        &mut client,
        &format!("{API}/values/wall-panel?screens=0&wait=0"),
        200,
        FIRST,
    );
    answer(&mut client, "/rc/d1", 200, "one");
    answer(&mut client, "/rc/d2", 200, "two");
    client
}

#[test]
fn the_first_frame_has_its_values() {
    let mut client = loaded(config());
    let events = events(&mut client);
    let Some((last, values)) = events.split_last() else {
        panic!("no events")
    };
    assert_eq!(*last, show("a", "d1"));
    assert_eq!(client.design("d1"), Some(&b"one"[..]));
    assert_eq!(
        values.len(),
        4,
        "a picture's address is not a slot: {values:?}"
    );
    assert!(values.contains(&set("USER:light.s0.is_on", Value::Bool(true))));
    assert!(values.contains(&set("USER:light.s0.state", Value::Text("On".into()))));
    assert!(values.contains(&set("HA:sun.sun.elevation", Value::Float(12.5))));
    assert!(values.iter().any(|e| matches!(
        e, Event::Set { name, value: Value::Float(f) } if name.ends_with("numeric_state") && f.is_nan())));
}

#[test]
fn a_change_sends_only_what_changed() {
    let mut client = loaded(config());
    events(&mut client);
    let path = answer(
        &mut client,
        API,
        200,
        r#"{"cursor": "1-2", "etag": "e1", "cards": {
        "a": {"values": {"light.s0.state": "Off", "sensor.s1.numeric_state": null}},
        "b": {"values": {"sensor.s0.count": 4}}}}"#,
    );
    assert!(path.contains("&since=1-1&wait=25"), "{path}");
    assert_eq!(
        events(&mut client),
        [set("USER:light.s0.state", Value::Text("Off".into()))]
    );
    // The other screen's change is there when it is paged to.
    client.page(true);
    assert_eq!(
        events(&mut client),
        [set("USER:sensor.s0.count", Value::Int(4)), show("b", "d2")]
    );
}

#[test]
fn a_new_design_replaces_the_one_on_screen_once_it_is_here() {
    let mut client = loaded(config());
    events(&mut client);
    answer(
        &mut client,
        API,
        200,
        r#"{"cursor": "1-2", "etag": "e1", "cards": {
        "a": {"design": "d3", "rc": "/rc/d3", "values": {"light.s0.state": "Dim"}}}}"#,
    );
    assert_eq!(events(&mut client), []);
    answer(&mut client, "/rc/d3", 200, "three");
    assert_eq!(
        events(&mut client),
        [
            set("USER:light.s0.state", Value::Text("Dim".into())),
            show("a", "d3")
        ]
    );
}

#[test]
fn hidden_and_failed_screens_are_paged_past() {
    let mut client = loaded(config());
    events(&mut client);
    answer(
        &mut client,
        API,
        200,
        r#"{"cursor": "1-2", "etag": "e1", "cards": {"a": {"hidden": true}}}"#,
    );
    assert_eq!(client.screen(), Some("b"));
    assert_eq!(events(&mut client).last(), Some(&show("b", "d2")));
    answer(
        &mut client,
        API,
        200,
        r#"{"cursor": "1-3", "etag": "e1", "cards": {"b": {"error": "no design"}}}"#,
    );
    assert_eq!(events(&mut client), [Event::Status("b: no design".into())]);
}

#[test]
fn paging_goes_on_to_the_next_view_and_back_to_the_end_of_this_one() {
    let mut client = loaded(config());
    client.page(true);
    assert_eq!((client.screen(), client.place().2), (Some("b"), 0));
    events(&mut client);
    client.page(true);
    assert_eq!(client.place().2, 1);
    assert_eq!(events(&mut client), [Event::Status("Lights".into())]);
    let values = format!("{API}/values/wall-panel?screens=1&wait=0");
    answer(&mut client, &values, 200, FIRST);
    assert_eq!(client.screen(), Some("a"));
    // Back again: the last screen of the view before.
    client.page(false);
    let values = format!("{API}/values/wall-panel?screens=0&wait=0");
    answer(&mut client, &values, 200, FIRST);
    assert_eq!((client.screen(), client.place().2), (Some("b"), 0));
    client.page(false);
    assert_eq!((client.screen(), client.place().2), (Some("a"), 0));
}

#[test]
fn paging_leaves_subviews_out() {
    let layout =
        r#"{"etag": "e1", "views": [{"title": "Home"}, {"title": "More", "subview": true}]}"#;
    let mut client = WallClient::new(config());
    answer(&mut client, &format!("{API}/dashboards"), 200, DASHBOARDS);
    answer(&mut client, &format!("{API}/dashboards/"), 200, layout);
    answer(&mut client, &format!("{API}/values/"), 200, FIRST);
    client.page(true);
    client.page(true);
    assert_eq!((client.screen(), client.place().2), (Some("a"), 0));
    // From a subview, round its own screens.
    client.switch_view(1);
    answer(&mut client, &format!("{API}/values/"), 200, FIRST);
    client.page(false);
    assert_eq!((client.screen(), client.place().2), (Some("b"), 1));
}

#[test]
fn a_tap_goes_before_the_next_poll() {
    let mut client = loaded(config());
    let action = r#"{"type":"Toggle","entityId":"light.s0"}"#;
    client.tap(action);
    let Step::Request(request) = client.step() else {
        panic!("waits")
    };
    assert_eq!(request.method, Method::Post);
    assert_eq!(request.path, format!("{API}/actions/wall-panel/a"));
    assert_eq!(
        request.body,
        r#"{"action":"{\"type\":\"Toggle\",\"entityId\":\"light.s0\"}"}"#
    );
    client.handle(
        &request,
        200,
        br#"{"ran": "homeassistant.toggle", "action": {"kind": "Toggle"}}"#,
    );
    answer(
        &mut client,
        &format!("{API}/values/"),
        200,
        r#"{"cursor": "1-2", "etag": "e1"}"#,
    );
}

#[test]
fn navigate_goes_to_the_view_by_its_path() {
    let mut client = loaded(config());
    client.tap("");
    answer(
        &mut client,
        &format!("{API}/actions/"),
        200,
        r#"{"ran": null, "action": {"kind": "Navigate", "path": "/wall-panel/lights"}}"#,
    );
    assert_eq!(client.place().2, 1);
    answer(
        &mut client,
        &format!("{API}/values/wall-panel?screens=1&wait=0"),
        200,
        FIRST,
    );
}

#[test]
fn an_answer_for_a_place_since_left_is_dropped() {
    let mut client = loaded(config());
    let Step::Request(poll) = client.step() else {
        panic!("waits")
    };
    assert!(client.switch_dashboard("lovelace"));
    assert!(!client.switch_dashboard("not-mine"));
    events(&mut client);
    client.handle(&poll, 200, FIRST.as_bytes());
    assert_eq!(events(&mut client), []);
    answer(
        &mut client,
        &format!("{API}/dashboards/lovelace"),
        200,
        LAYOUT,
    );
}

#[test]
fn an_edited_dashboard_is_laid_out_again() {
    let mut client = loaded(config());
    answer(
        &mut client,
        API,
        200,
        r#"{"cursor": "2-1", "etag": "e2", "reset": true, "cards": {}}"#,
    );
    answer(
        &mut client,
        &format!("{API}/dashboards/wall-panel"),
        200,
        &LAYOUT.replace("e1", "e2"),
    );
    let path = answer(
        &mut client,
        &format!("{API}/values/"),
        200,
        &FIRST.replace("e1", "e2"),
    );
    assert!(!path.contains("since="), "{path}");
}

#[test]
fn cards_left_out_are_told_until_the_screens_change() {
    let mut client = loaded(config());
    assert!(client.left_out().is_empty());
    let path = format!("{API}/values/");
    let answers = [
        (
            r#"{"cursor": "1-2", "etag": "e1", "screens": ["a"],
                "left_out": [{"id": "v0.s1.c2", "type": "entities"}]}"#,
            1,
        ),
        (r#"{"cursor": "1-3", "etag": "e1"}"#, 1),
        (
            r#"{"cursor": "1-4", "etag": "e1", "screens": ["a", "b"]}"#,
            0,
        ),
    ];
    for (body, count) in answers {
        answer(&mut client, &path, 200, body);
        assert_eq!(client.left_out().len(), count, "{body}");
    }
}

#[test]
fn errors_back_off_and_say_why() {
    let mut client = loaded(config());
    events(&mut client);
    for wait in [2_500, 5_000, 10_000, 20_000, 40_000, 60_000, 60_000] {
        answer(&mut client, API, 0, "");
        assert_eq!(client.step(), Step::WaitMs(wait));
    }
    assert_eq!(
        events(&mut client),
        [Event::Status("can't reach Home Assistant".into())]
    );
    answer(&mut client, API, 200, r#"{"cursor": "1-2", "etag": "e1"}"#);
    assert_eq!(events(&mut client), [Event::Status(String::new())]);
    answer(&mut client, API, 401, "");
    assert_eq!(client.step(), Step::WaitMs(2_500));
}

#[test]
fn a_design_that_fails_is_asked_for_again() {
    let mut client = WallClient::new(config());
    answer(&mut client, API, 200, DASHBOARDS);
    answer(&mut client, API, 200, LAYOUT);
    answer(&mut client, API, 200, FIRST);
    answer(&mut client, "/rc/d1", 502, "");
    answer(&mut client, "/rc/d2", 200, "two");
    assert_eq!(client.step(), Step::WaitMs(2_500));
    answer(&mut client, "/rc/d1", 200, "one");
    assert_eq!(
        events(&mut client).last(),
        Some(&Event::Status(String::new()))
    );
}

#[test]
fn designs_no_screen_uses_go_first() {
    let mut client = loaded(Config {
        design_bytes: 8,
        ..config()
    });
    answer(
        &mut client,
        API,
        200,
        r#"{"cursor": "1-2", "etag": "e1", "cards": {
        "a": {"design": "d3", "rc": "/rc/d3", "values": {}}}}"#,
    );
    answer(&mut client, "/rc/d3", 200, "three");
    assert_eq!(client.design("d1"), None);
    assert!(client.design("d2").is_some() && client.design("d3").is_some());
}

#[test]
fn without_a_held_poll_it_asks_on_a_timer() {
    let mut client = loaded(Config {
        wait_s: 0,
        ..config()
    });
    assert_eq!(client.step(), Step::WaitMs(30_000));
    answer(
        &mut client,
        &format!("{API}/values/"),
        200,
        r#"{"cursor": "1-2", "etag": "e1"}"#,
    );
}

#[test]
fn damaged_answers_are_an_error_not_a_panic() {
    for (n, whole) in [DASHBOARDS, LAYOUT, FIRST].into_iter().enumerate() {
        for cut in 0..whole.len() {
            let mut client = WallClient::new(config());
            for body in [DASHBOARDS, LAYOUT].into_iter().take(n) {
                answer(&mut client, API, 200, body);
            }
            answer(&mut client, API, 200, &whole[..cut]);
            assert_eq!(
                client.step(),
                Step::WaitMs(2_500),
                "answer {n} cut at {cut}"
            );
        }
    }
}
