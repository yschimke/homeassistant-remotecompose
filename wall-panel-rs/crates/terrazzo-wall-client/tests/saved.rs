//! What a panel shows after a restart, before Home Assistant answers.
#![expect(
    clippy::panic,
    clippy::unwrap_used,
    reason = "a test stops at the first thing it did not expect"
)]
use terrazzo_wall_client::{Config, Event, Saver, Step, Value, WallClient, fitting};

const MINUTE: u64 = 60_000;
const HOME: &str = "http://192.168.1.10:8123";
const DASHBOARDS: &str = r#"{"dashboards": [
  {"url_path": "wall-panel", "title": "Wall panel", "default": true},
  {"url_path": "other", "title": "Other"}]}"#;
const LAYOUT: &str = r#"{"etag": "e1", "views": [
  {"path": "home", "title": "Home"}, {"path": "lights", "title": "Lights"}]}"#;
const VALUES: &str = r#"{"cursor": "1-1", "etag": "e1", "screens": ["a", "b", "c"], "cards": {
  "a": {"design": "d1", "rc": "/rc/d1", "values": {"light.s0.is_on": true, "light.s0.state": "On",
    "sensor.s1.numeric_state": null, "sensor.s2.numeric_state": 3.0, "sensor.s3.count": 4,
    "camera.s4.picture_url": "/pictures/x?v=1"}},
  "b": {"design": "d2", "rc": "/rc/d2", "values": {"light.s0.state": "Off"}},
  "c": {"error": "no design"}}}"#;

fn answer(client: &mut WallClient, body: &str) -> String {
    match client.step() {
        Step::Request(request) => {
            client.handle(&request, 200, body.as_bytes());
            request.path
        }
        Step::WaitMs(ms) => panic!("waits {ms} ms"),
    }
}

fn events(client: &mut WallClient) -> Vec<Event> {
    std::iter::from_fn(|| client.event()).collect()
}

fn connect(client: &mut WallClient) {
    for body in [DASHBOARDS, LAYOUT, VALUES] {
        answer(client, body);
    }
}

fn live() -> WallClient {
    let mut client = WallClient::new(Config::default());
    connect(&mut client);
    answer(&mut client, "one");
    answer(&mut client, "two");
    events(&mut client);
    client
}

fn designs(client: &WallClient) -> Vec<u8> {
    let mut saver = Saver::new(HOME);
    assert_eq!(saver.next(client, 0), None);
    saver.next(client, MINUTE).unwrap().designs.unwrap()
}

fn restarted(config: Config) -> (WallClient, bool) {
    let before = live();
    let saved = before.saved(HOME).unwrap();
    let mut client = WallClient::new(config);
    let is_shown = client.restore(HOME, saved.as_bytes(), &designs(&before));
    (client, is_shown)
}

#[test]
fn the_pages_from_before_come_first() {
    let mut before = live();
    let (mut client, is_shown) = restarted(Config::default());
    assert!(is_shown && client.is_saved());
    assert_eq!(client.position(), (0, 2));
    // As it was drawn before: every value in the type it had.
    before.page(true);
    before.page(false);
    events(&mut before);
    let shown = events(&mut client);
    let set = |name: &str, value| Event::Set {
        name: name.into(),
        value,
    };
    for event in [
        set("USER:light.s0.is_on", Value::Bool(true)),
        set("USER:light.s0.state", Value::Text("On".into())),
        set("USER:sensor.s2.numeric_state", Value::Float(3.0)),
        set("USER:sensor.s3.count", Value::Int(4)),
    ] {
        assert!(shown.contains(&event), "{event:?} in {shown:?}");
    }
    assert!(shown.iter().any(
        |e| matches!(e, Event::Set { name, value: Value::Float(f) } if name.ends_with("s1.numeric_state") && f.is_nan())
    ));
    assert_eq!(
        shown.last(),
        Some(&Event::Show {
            screen: "a".into(),
            design: "d1".into()
        })
    );
}

#[test]
fn until_it_is_connected_it_can_be_paged_but_not_tapped() {
    let (mut client, _) = restarted(Config::default());
    client.tap("light.toggle");
    client.hold("", 1, 1);
    assert!(!client.is_post_waiting());
    assert!(
        client
            .picture("rc-slot://camera.s4/entity_picture", 9, 9)
            .is_none()
    );
    assert!(!client.is_picture_missing());
    for screen in ["b", "a", "b"] {
        client.page(true);
        assert_eq!(client.screen(), Some(screen));
    }
    assert!(!client.switch_dashboard("other"));
    assert!(client.saved(HOME).is_none(), "it isn't news");
}

#[test]
fn the_first_answer_takes_over_without_fetching_the_designs_again() {
    let (mut client, _) = restarted(Config::default());
    client.page(true);
    events(&mut client);
    connect(&mut client);
    assert!(!client.is_saved());
    // The same page, with its values, and no new document.
    assert_eq!(client.screen(), Some("b"));
    let state = Event::Set {
        name: "USER:light.s0.state".into(),
        value: Value::Text("Off".into()),
    };
    assert_eq!(events(&mut client), [state]);
    match client.step() {
        Step::Request(request) => assert!(request.is_poll(), "{}", request.path),
        Step::WaitMs(ms) => panic!("waits {ms} ms"),
    }
    client.tap("");
    assert!(client.is_post_waiting());
}

#[test]
fn no_answer_leaves_them_up() {
    let (mut client, _) = restarted(Config::default());
    events(&mut client);
    let Step::Request(request) = client.step() else {
        panic!("it asks for nothing");
    };
    client.handle(&request, 0, &[]);
    assert!(client.is_saved());
    assert_eq!(client.position(), (0, 2));
    assert_eq!(
        events(&mut client),
        [Event::Status("can't reach Home Assistant".into())]
    );
}

#[test]
fn another_view_size_or_home_is_not_shown() {
    let other = |change: fn(&mut Config)| {
        let mut config = Config::default();
        change(&mut config);
        restarted(config).1
    };
    assert!(other(|_| {}));
    assert!(!other(|c| c.dashboard = "other".into()));
    assert!(!other(|c| c.view = 1));
    assert!(!other(|c| c.scale = 2.0));
    assert!(!other(|c| c.font_scale = 1.5));
    assert!(!other(|c| c.layout = "rich".into()));
    assert!(!other(|c| c.dark = false));
    let before = live();
    let saved = before.saved(HOME).unwrap();
    let mut client = WallClient::new(Config::default());
    assert!(!client.restore("http://elsewhere", saved.as_bytes(), &designs(&before)));
    for text in ["", "{}", "null", &saved[..saved.len() / 2]] {
        assert!(!client.restore(HOME, text.as_bytes(), &designs(&before)));
    }
    assert!(!client.is_saved());
    assert_eq!(events(&mut client), []);
}

#[test]
fn a_page_without_its_design_is_left_out() {
    let before = live();
    let saved = before.saved(HOME).unwrap();
    let mut client = WallClient::new(Config::default());
    let designs = designs(&before);
    // The first one's length and name, then its contents.
    let second = &designs[4 + 2 + 4 + 3..];
    assert!(client.restore(HOME, saved.as_bytes(), second));
    assert_eq!((client.screen(), client.position()), (Some("b"), (0, 1)));
    assert!(!client.restore(HOME, saved.as_bytes(), &[]));
}

#[test]
fn a_design_too_large_for_the_room_there_is_costs_only_its_own_page() {
    let packed = |rc: usize| {
        let sha = [&2_u32.to_le_bytes()[..], b"d1"].concat();
        [&sha[..], &(rc as u32).to_le_bytes(), &vec![7; rc]].concat()
    };
    let (large, small) = (packed(100), packed(20));
    let all = [&large[..], &small, &large, &small].concat();
    assert_eq!(fitting(&all, all.len()).unwrap(), all);
    let room = small.len() * 2;
    assert_eq!(fitting(&all, room).unwrap(), [&small[..], &small].concat());
    assert_eq!(fitting(&all, room - 1).unwrap(), small);
    assert!(fitting(&all, 0).unwrap().is_empty());
    // The end of it is missing.
    let cut = &all[..all.len() - 1];
    assert_eq!(fitting(cut, room).unwrap(), small);
}

#[test]
fn only_the_whole_first_view_is_saved() {
    let mut client = WallClient::new(Config::default());
    assert!(client.saved(HOME).is_none());
    connect(&mut client);
    assert!(client.saved(HOME).is_none(), "no design is here");
    answer(&mut client, "one");
    assert!(client.saved(HOME).is_none(), "one design is here");
    answer(&mut client, "two");
    let saved = client.saved(HOME).unwrap();
    assert!(!saved.contains("picture"), "{saved}");
    assert!(client.switch_view(1));
    assert!(client.saved(HOME).is_none());
    assert!(client.switch_dashboard("other"));
    assert!(client.saved(HOME).is_none());
}

#[test]
fn it_is_saved_soon_after_a_start_and_then_once_an_hour_at_most() {
    let mut client = live();
    let mut saver = Saver::new(HOME);
    assert_eq!(saver.next(&client, 5_000), None);
    assert_eq!(saver.next(&client, 34_000), None);
    let first = saver.next(&client, 35_000).unwrap();
    assert!(first.designs.is_some());
    let change = |client: &mut WallClient, state: &str| {
        answer(
            client,
            &format!(
                r#"{{"cursor": "2", "etag": "e1", "cards": {{"a": {{"values": {{"light.s0.state": "{state}"}}}}}}}}"#
            ),
        );
    };
    change(&mut client, "Dim");
    assert_eq!(saver.next(&client, 50 * MINUTE), None);
    let second = saver.next(&client, 61 * MINUTE).unwrap();
    assert_eq!(second.designs, None, "they are the same");
    assert!(second.text.contains("Dim"));
    // Nothing new, so nothing to write until there is.
    assert_eq!(saver.next(&client, 200 * MINUTE), None);
    change(&mut client, "Off");
    assert!(saver.next(&client, 202 * MINUTE).is_some());
    saver.failed();
    let again = saver.next(&client, 300 * MINUTE).unwrap();
    assert!(again.designs.is_some());
}

#[test]
fn what_was_restored_is_not_written_again() {
    let before = live();
    let text = before.saved(HOME).unwrap();
    let mut client = WallClient::new(Config::default());
    let mut saver = Saver::new(HOME);
    assert!(saver.restore(&mut client, text.as_bytes(), &designs(&before)));
    connect(&mut client);
    assert_eq!(saver.next(&client, 0), None);
    assert_eq!(saver.next(&client, MINUTE), None);
    assert!(saver.next(&live(), 9 * MINUTE).is_none());
}

#[test]
fn without_room_for_all_designs_the_first_pages_are_there() {
    let before = live();
    let saved = before.saved(HOME).unwrap();
    let mut designs = designs(&before);
    designs.pop();
    let mut client = WallClient::new(Config::default());
    assert!(client.restore(HOME, saved.as_bytes(), &designs));
    assert_eq!(client.position(), (0, 1));
    assert_eq!(client.design("d1"), Some(&b"one"[..]));
}

#[test]
fn pages_saved_in_another_style_do_not_come_back() {
    let config = Config {
        style: "ev-dash".into(),
        ..Config::default()
    };
    let (mut client, is_shown) = restarted(config);
    assert!(!is_shown && !client.is_saved());
    assert_eq!(events(&mut client), []);
}

#[test]
fn pages_saved_without_the_bar_do_not_come_back_with_it() {
    let config = Config {
        keeps_bar: true,
        ..Config::default()
    };
    let (mut client, is_shown) = restarted(config);
    assert!(!is_shown && !client.is_saved());
    assert_eq!(events(&mut client), []);
}

#[test]
fn a_new_style_is_saved_soon() {
    let mut client = live();
    let mut saver = Saver::new(HOME);
    assert_eq!(saver.next(&client, 0), None);
    assert!(saver.next(&client, MINUTE).is_some());
    client.set_style("ev-dash");
    saver.hurry();
    assert_eq!(saver.next(&client, 2 * MINUTE), None);
    answer(&mut client, &VALUES.replace("d1", "e1").replace("d2", "e2"));
    for _ in 0..2 {
        answer(&mut client, "design");
    }
    let save = saver.next(&client, 3 * MINUTE).unwrap();
    let mut after = WallClient::new(Config {
        style: "ev-dash".into(),
        ..Config::default()
    });
    assert!(after.restore(HOME, save.text.as_bytes(), &save.designs.unwrap()));
}
