//! The client against a scripted Home Assistant: each step names the request it expects.
#![expect(
    clippy::panic,
    reason = "a test stops at the first request it did not expect"
)]
use terrazzo_wall_client::{COMPACT, Config, Event, Method, RICH, Step, Value, WallClient};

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
fn only_somebody_who_turns_to_a_screen_makes_it_a_turn() {
    let mut client = loaded(config());
    let (place, turn) = (client.place_number(), client.turn_number());
    client.page(true);
    assert_eq!(client.screen(), Some("b"));
    assert_eq!(client.place_number(), place);
    assert_ne!(client.turn_number(), turn);
    let turn = client.turn_number();
    client.page(false);
    assert_ne!(client.turn_number(), turn);

    let turn = client.turn_number();
    let hides = r#"{"cursor": "1-2", "etag": "e1", "cards": {"a": {"hidden": true}}}"#;
    answer(&mut client, API, 200, hides);
    assert_eq!(client.screen(), Some("b"));
    assert_eq!(client.turn_number(), turn);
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
fn each_tap_is_told_when_it_is_answered() {
    let mut client = loaded(config());
    events(&mut client);
    assert!(client.tap("a") && client.tap("b"));
    let mut told = Vec::new();
    for status in [200, 0] {
        answer(&mut client, &format!("{API}/actions/"), status, "{}");
        told.extend(
            events(&mut client)
                .into_iter()
                .filter(|event| matches!(event, Event::Tapped(_))),
        );
    }
    assert_eq!(told, [Event::Tapped(true), Event::Tapped(false)]);
}

#[test]
fn what_a_tap_did_is_asked_for_at_once_also_after_a_failure() {
    let mut client = loaded(config());
    answer(&mut client, &format!("{API}/values/"), 503, "");
    assert!(client.tap("a"));
    answer(&mut client, &format!("{API}/actions/"), 200, "{}");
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
fn a_screen_that_comes_back_without_its_design_is_asked_for() {
    let mut client = loaded(config());
    answer(
        &mut client,
        API,
        200,
        r#"{"cursor": "1-2", "etag": "e1", "screens": ["c", "b"], "cards": {
        "c": {"design": "d3", "rc": "/rc/d3", "values": {}}}}"#,
    );
    answer(&mut client, "/rc/d3", 200, "three");
    answer(&mut client, API, 0, "");
    assert_eq!(client.step(), Step::WaitMs(2_500));
    events(&mut client);
    // What an older server says when the first screens are back.
    let back = r#"{"cursor": "1-3", "etag": "e1", "screens": ["a", "b"], "cards": {}}"#;
    answer(&mut client, API, 200, back);
    let path = answer(&mut client, API, 200, FIRST);
    assert!(!path.contains("since="), "asks for everything: {path}");
    let events = events(&mut client);
    assert!(events.contains(&show("a", "d1")), "{events:?}");
    assert_eq!(events.last(), Some(&Event::Status(String::new())));
}

#[test]
fn a_screen_no_answer_has_a_design_for_is_asked_for_once() {
    let mut client = loaded(config());
    let without = r#"{"cursor": "1-2", "etag": "e1", "screens": ["c"], "cards": {}}"#;
    answer(&mut client, API, 200, without);
    let path = answer(&mut client, API, 200, without);
    assert!(!path.contains("since="), "{path}");
    for _ in 0..3 {
        let nothing = r#"{"cursor": "1-2", "etag": "e1", "cards": {}}"#;
        let path = answer(&mut client, API, 200, nothing);
        assert!(path.contains("since=1-2"), "waits for a change: {path}");
    }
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

/// Taps the screen, and answers with what the server says the tap did.
fn tapped(client: &mut WallClient, answered: &str) {
    client.tap("");
    answer(client, &format!("{API}/actions/"), 200, answered);
}

/// The dashboard asked for next has this one view, with one screen.
fn arrives(client: &mut WallClient, dashboard: &str) {
    answer(
        client,
        &format!("{API}/dashboards/{dashboard}"),
        200,
        r#"{"etag": "x", "views": [{"title": "Hall", "path": "details"}]}"#,
    );
    answer(
        client,
        &format!("{API}/values/{dashboard}?screens=0&wait=0"),
        200,
        r#"{"cursor": "9-1", "etag": "x", "screens": ["only"], "cards": {
            "only": {"design": "d9", "rc": "/rc/d9"}}}"#,
    );
    answer(client, "/rc/d9", 200, "nine");
}

/// Back on the second screen of the wall panel, whose designs are still here.
#[track_caller]
fn is_back(client: &mut WallClient) {
    answer(client, &format!("{API}/dashboards/wall-panel"), 200, LAYOUT);
    answer(
        client,
        &format!("{API}/values/wall-panel?screens=0&wait=0"),
        200,
        FIRST,
    );
    assert_eq!(client.position(), (1, 2));
    assert_eq!(events(client).last(), Some(&show("b", "d2")));
}

#[test]
fn holding_a_card_opens_its_details_and_paging_either_way_leaves_them() {
    for forward in [true, false] {
        let mut client = loaded(config());
        client.page(true);
        client.hold(r#"{"entityId":"light.s0"}"#, 40, 300);
        let Step::Request(request) = client.step() else {
            panic!("a hold is posted at once")
        };
        assert_eq!(request.path, format!("{API}/details/wall-panel/b"));
        assert_eq!(
            request.body,
            r#"{"action":"{\"entityId\":\"light.s0\"}","x":40,"y":300,"width":800}"#
        );
        client.handle(
            &request,
            200,
            br#"{"dashboard": "terrazzo-details.light.hall"}"#,
        );
        arrives(&mut client, "terrazzo-details.light.hall");
        assert_eq!(events(&mut client).last(), Some(&show("only", "d9")));
        client.page(forward);
        is_back(&mut client);
    }
}

/// The server finds the card under a finger by the heights it packed, which text of this size gave.
#[test]
fn a_hold_tells_how_large_text_is() {
    let mut client = loaded(Config {
        scale: 1.5,
        font_scale: 4.0 / 3.0,
        ..config()
    });
    client.hold("", 40, 300);
    let Step::Request(request) = client.step() else {
        panic!("a hold is posted at once")
    };
    assert_eq!(
        request.body,
        r#"{"x":40,"y":300,"width":533,"font_scale":1.3333334}"#
    );
}

#[test]
fn holding_what_has_no_details_goes_nowhere() {
    let mut client = loaded(config());
    events(&mut client);
    for (status, body, said) in [
        (200, r#"{"dashboard": null}"#, None),
        (
            404,
            "404: Not Found",
            Some("details need a newer Terrazzo integration"),
        ),
    ] {
        client.hold("", 1, 2);
        answer(&mut client, &format!("{API}/details/"), status, body);
        let said: Vec<_> = said.map(|s| Event::Status(s.into())).into_iter().collect();
        assert_eq!(events(&mut client), said);
        assert_eq!(client.place().0, "wall-panel");
    }
}

#[test]
fn a_tap_for_more_info_opens_the_details_and_their_button_leaves_them() {
    let mut client = loaded(config());
    client.page(true);
    // An older integration doesn't say where they are.
    tapped(&mut client, r#"{"action": {"kind": "MoreInfo"}}"#);
    assert_eq!(client.place().0, "wall-panel");
    let more = r#"{"action": {"kind": "MoreInfo", "dashboard": "terrazzo-details.sensor.a"}}"#;
    tapped(&mut client, more);
    arrives(&mut client, "terrazzo-details.sensor.a");
    // A graph there is of the same entity.
    tapped(&mut client, more);
    assert_eq!(client.place().0, "terrazzo-details.sensor.a");
    let back = r#"{"action": {"kind": "Navigate", "path": "/terrazzo-details.sensor.a/back"}}"#;
    tapped(&mut client, back);
    is_back(&mut client);
}

#[test]
fn a_card_can_go_to_another_dashboard_and_paging_back_returns() {
    let mut client = loaded(config());
    client.page(true);
    tapped(
        &mut client,
        r#"{"action": {"kind": "Navigate", "path": "/config/areas"}}"#,
    );
    assert_eq!(client.place().0, "wall-panel", "not a dashboard");
    tapped(
        &mut client,
        r#"{"action": {"kind": "Navigate", "path": "/lovelace/two?edit=1"}}"#,
    );
    answer(
        &mut client,
        &format!("{API}/dashboards/lovelace"),
        200,
        r#"{"etag": "l", "views": [{"path": "one"}, {"path": "two"}]}"#,
    );
    let values = r#"{"cursor": "9-1", "etag": "l", "screens": ["only"], "cards": {
        "only": {"design": "d9", "rc": "/rc/d9"}}}"#;
    answer(
        &mut client,
        &format!("{API}/values/lovelace?screens=1&"),
        200,
        values,
    );
    answer(&mut client, "/rc/d9", 200, "nine");
    // To the view before it, as on any dashboard, and then to where the tap was.
    client.page(false);
    answer(
        &mut client,
        &format!("{API}/values/lovelace?screens=0&"),
        200,
        values,
    );
    client.page(false);
    is_back(&mut client);
}

#[test]
fn a_subview_is_left_by_paging() {
    let mut client = loaded(config());
    client.page(true);
    client.step();
    let layout = r#"{"etag": "e2", "views": [{"path": "home"}, {"path": "sub", "subview": true}]}"#;
    answer(
        &mut client,
        API,
        200,
        r#"{"cursor": "1-2", "etag": "e2", "cards": {}}"#,
    );
    answer(
        &mut client,
        &format!("{API}/dashboards/wall-panel"),
        200,
        layout,
    );
    answer(&mut client, API, 200, FIRST.replace("e1", "e2").as_str());
    tapped(
        &mut client,
        r#"{"action": {"kind": "Navigate", "path": "/wall-panel/sub"}}"#,
    );
    assert_eq!(client.place().2, 1);
    client.page(true);
    assert_eq!(client.place().2, 0);
    answer(&mut client, API, 200, FIRST.replace("e1", "e2").as_str());
    assert_eq!(client.position(), (1, 2));
}

#[test]
fn a_scale_asks_for_a_smaller_screen_at_the_same_density() {
    for (scale, size) in [
        (1.0, "width=800&height=480&profile=androidx&scale=1"),
        (1.5, "width=533&height=320&profile=androidx&scale=1.5"),
        (2.0, "width=400&height=240&profile=androidx&scale=2"),
        // No scale at all, so 1.
        (0.0, "width=800&height=480&profile=androidx&scale=1"),
        (f32::NAN, "width=800&height=480&profile=androidx&scale=1"),
    ] {
        let mut client = loaded(Config { scale, ..config() });
        let Step::Request(request) = client.step() else {
            panic!("waits")
        };
        let display = format!("&density=1&font_scale=1&{size}");
        assert!(request.path.ends_with(&display), "{}", request.path);
    }
}

#[test]
fn a_font_scale_asks_for_larger_text_on_the_same_screen() {
    for (font_scale, asked) in [
        (4.0 / 3.0, "1.3333334"),
        (2.0, "2"),
        (-1.0, "1"),
        (f32::INFINITY, "1"),
    ] {
        let mut client = loaded(Config {
            scale: 1.5,
            font_scale,
            ..config()
        });
        let Step::Request(request) = client.step() else {
            panic!("waits")
        };
        let display = format!("&density=1&font_scale={asked}&width=533&height=320&");
        assert!(request.path.contains(&display), "{}", request.path);
    }
}

#[test]
fn a_rich_layout_is_asked_for_and_a_compact_one_goes_unsaid() {
    for (layout, asked) in [(COMPACT, None), (RICH, Some("&layout=rich"))] {
        let mut client = loaded(Config {
            layout: layout.into(),
            ..config()
        });
        let Step::Request(request) = client.step() else {
            panic!("waits")
        };
        let said = request.path.find("&layout=").map(|at| &request.path[at..]);
        assert_eq!(said, asked, "{}", request.path);
    }
}

#[test]
fn it_says_which_screen_of_how_many_and_what_it_is_called() {
    let mut client = WallClient::new(config());
    assert_eq!((client.page_number(), client.title()), ((0, 0), ""));
    client = loaded(config());
    assert_eq!((client.page_number(), client.title()), ((1, 2), "Home"));
    client.page(true);
    assert_eq!(client.page_number(), (2, 2));
    // Paging doesn't stop at a hidden screen.
    answer(
        &mut client,
        API,
        200,
        r#"{"cursor": "1-2", "etag": "e1", "cards": {"a": {"hidden": true}}}"#,
    );
    assert_eq!(client.page_number(), (1, 1));
}

#[test]
fn a_view_whose_cards_were_all_hidden_takes_what_was_on_away() {
    let mut client = loaded(config());
    events(&mut client);
    let none = r#"{"cursor": "1-2", "etag": "e1", "screens": [], "cards": {}}"#;
    answer(&mut client, API, 200, none);
    let says = Event::Status("this view has nothing to show".into());
    assert_eq!(events(&mut client), [Event::Nothing, says]);
    let still = r#"{"cursor": "1-3", "etag": "e1", "cards": {}}"#;
    answer(&mut client, API, 200, still);
    assert_eq!(events(&mut client), [], "once");
}

#[test]
fn cards_hidden_by_their_conditions_are_taken_away_and_come_back() {
    let mut client = loaded(config());
    events(&mut client);
    let hidden = r#"{"cursor": "1-2", "etag": "e1",
        "cards": {"a": {"hidden": true}, "b": {"hidden": true}}}"#;
    answer(&mut client, API, 200, hidden);
    assert!(events(&mut client).contains(&Event::Nothing));
    let back = r#"{"cursor": "1-3", "etag": "e1", "cards": {"a": {"design": "d1", "values": {}}}}"#;
    answer(&mut client, API, 200, back);
    assert!(events(&mut client).contains(&show("a", "d1")));
}

#[test]
fn a_view_without_a_title_has_its_dashboards() {
    let mut client = WallClient::new(config());
    answer(&mut client, &format!("{API}/dashboards"), 200, DASHBOARDS);
    let layout = r#"{"etag": "e1", "views": [{"path": "home"}]}"#;
    answer(&mut client, &format!("{API}/dashboards/"), 200, layout);
    assert_eq!(client.title(), "Wall panel");
}

#[test]
fn it_says_which_ways_paging_goes_anywhere() {
    // One view with one screen: nowhere.
    let mut client = WallClient::new(config());
    answer(&mut client, &format!("{API}/dashboards"), 200, DASHBOARDS);
    arrives(&mut client, "wall-panel");
    let ways = |client: &WallClient| {
        (
            client.can_page(false),
            client.can_page(true),
            client.can_go_back(),
        )
    };
    assert_eq!(ways(&client), (false, false, false));
    // Once a card has led here there is a way back, and paging either way takes it.
    let mut client = loaded(config());
    assert_eq!(ways(&client), (true, true, false));
    client.page(true);
    tapped(
        &mut client,
        r#"{"action": {"kind": "Navigate", "path": "/lovelace"}}"#,
    );
    arrives(&mut client, "lovelace");
    assert!(client.can_go_back() && client.can_page(false));
    client.go_back();
    is_back(&mut client);
    assert!(!client.can_go_back());
}

#[test]
fn another_style_is_asked_for_at_once_and_keeps_the_place() {
    let mut client = loaded(config());
    client.page(true);
    events(&mut client);
    assert!(!client.set_style("home-assistant"), "it is in use");
    assert!(client.set_style("ev-dash"));
    assert_eq!(client.style(), "ev-dash");
    // What is on the screen stays, and the status says what is coming.
    assert_eq!(events(&mut client), [Event::Status("EV Dash".into())]);
    let path = answer(
        &mut client,
        &format!("{API}/values/wall-panel?screens=0&wait=0"),
        200,
        &FIRST.replace("d1", "e1").replace("d2", "e2"),
    );
    assert!(path.contains("&style=ev-dash"));
    answer(&mut client, "/rc/e2", 200, "two");
    let events = events(&mut client);
    assert!(events.contains(&show("b", "e2")));
    assert_eq!(events.last(), Some(&Event::Status(String::new())));
}

#[test]
fn a_bar_that_stays_has_lower_designs_made_and_keeps_the_place() {
    let mut client = loaded(Config {
        scale: 1.5,
        ..config()
    });
    client.page(true);
    events(&mut client);
    assert!(!client.set_keeps_bar(false), "it is like that");
    assert!(client.set_keeps_bar(true) && client.keeps_bar());
    assert_eq!(events(&mut client), [], "what is on the screen stays");
    let first = FIRST.replace("d1", "e1").replace("d2", "e2");
    let values = format!("{API}/values/wall-panel?screens=0&wait=0");
    let path = answer(&mut client, &values, 200, &first);
    assert!(path.contains("&width=533&height=272&"), "{path}");
    answer(&mut client, "/rc/e2", 200, "two");
    assert!(events(&mut client).contains(&show("b", "e2")));
    assert!(client.set_keeps_bar(false));
    let path = answer(&mut client, &values, 200, FIRST);
    assert!(path.contains("&width=533&height=320&"), "{path}");
}

#[test]
fn after_a_style_that_cannot_be_fetched_another_can() {
    let mut client = loaded(config());
    events(&mut client);
    client.set_style("lcars");
    answer(&mut client, API, 200, &FIRST.replace("d1", "e1"));
    answer(&mut client, "/rc/e1", 500, "");
    let said = events(&mut client);
    assert!(matches!(said.last(), Some(Event::Status(why)) if why.contains("500")));
    assert!(client.set_style("home-assistant"));
    let path = answer(&mut client, &format!("{API}/values/"), 200, FIRST);
    assert!(path.contains("&style=home-assistant"));
    let events = events(&mut client);
    assert!(
        events.contains(&show("a", "d1")),
        "its designs are still here"
    );
    assert_eq!(events.last(), Some(&Event::Status(String::new())));
}

/// The list may be from long ago by the time somebody looks at it.
#[test]
fn the_dashboards_are_asked_for_again_when_somebody_looks() {
    let mut client = loaded(config());
    client.refresh_dashboards();
    assert!(client.is_list_due());
    let more = r#"{"dashboards": [{"url_path": "wall-panel"}, {"url_path": "new"}]}"#;
    answer(&mut client, &format!("{API}/dashboards"), 200, more);
    assert!(!client.is_list_due());
    assert!(client.switch_dashboard("new"));

    // One that fails leaves the list as it was, and isn't asked for over and over.
    let mut client = loaded(config());
    client.refresh_dashboards();
    answer(&mut client, &format!("{API}/dashboards"), 0, "");
    assert!(!client.is_list_due());
    assert!(client.switch_dashboard("lovelace"));
}
