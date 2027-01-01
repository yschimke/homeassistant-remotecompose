//! Fetching the pictures of the screen that is on.
#![expect(
    clippy::panic,
    reason = "a test stops at the first thing it did not expect"
)]
use terrazzo_wall_client::{Config, Event, Request, Step, WallClient};

const CAMERA: &str = "rc-slot://camera.s0/entity_picture";
const OTHER: &str = "rc-slot://camera.s1/entity_picture";

fn request(client: &mut WallClient) -> Request {
    match client.step() {
        Step::Request(request) => request,
        Step::WaitMs(ms) => panic!("waits {ms} ms"),
    }
}

fn answer(client: &mut WallClient, body: &str) {
    let request = request(client);
    client.handle(&request, 200, body.as_bytes());
}

fn events(client: &mut WallClient) -> Vec<Event> {
    std::iter::from_fn(|| client.event()).collect()
}

fn live() -> WallClient {
    let mut client = WallClient::new(Config::default());
    answer(
        &mut client,
        r#"{"dashboards": [{"url_path": "wall", "title": "Wall"}]}"#,
    );
    answer(
        &mut client,
        r#"{"etag": "e", "views": [{"title": "Home"}]}"#,
    );
    answer(
        &mut client,
        r#"{"cursor": "1", "etag": "e", "screens": ["a", "b"], "cards": {
          "a": {"design": "d", "rc": "/rc/d", "values": {
            "camera.s0.picture_url": "/pictures/a0?v=1", "camera.s1.picture_url": "/pictures/a1?v=1"}},
          "b": {"design": "d", "rc": "/rc/d", "values": {"camera.s0.picture_url": "/pictures/b0?v=1"}}}}"#,
    );
    answer(&mut client, "design");
    events(&mut client);
    client
}

/// Has the picture asked for, and gives it these bytes.
fn fetch(client: &mut WallClient, status: u16, bytes: &[u8]) -> String {
    let request = request(client);
    assert!(request.what().starts_with("picture"), "{}", request.path);
    client.handle(&request, status, bytes);
    request.path
}

#[test]
fn a_picture_is_fetched_at_the_size_it_is_drawn() {
    let mut client = live();
    assert!(!client.is_picture_missing());
    assert!(client.picture(CAMERA, 400, 225).is_none());
    assert!(client.is_picture_missing());
    let path = fetch(&mut client, 200, b"jpeg");
    assert_eq!(path, "/pictures/a0?v=1&w=400&h=225&fit=cover&format=jpeg");
    assert_eq!(events(&mut client), [Event::Picture]);
    assert!(!client.is_picture_missing());
    let (version, bytes) = client.picture(CAMERA, 400, 225).unwrap();
    assert_eq!((version, bytes), (1, &b"jpeg"[..]));
    // Then it goes on asking for values.
    assert!(request(&mut client).is_poll());
}

#[test]
fn it_is_asked_for_again_after_a_minute_and_keeps_its_number_if_it_is_the_same() {
    let mut client = live();
    client.picture(CAMERA, 40, 30);
    fetch(&mut client, 200, b"one");
    events(&mut client);
    client.set_time(59_000);
    assert!(request(&mut client).is_poll());
    client.set_time(61_000);
    assert!(
        !client.is_picture_missing(),
        "an old one needn't stop a poll"
    );
    fetch(&mut client, 200, b"one");
    assert_eq!(events(&mut client), []);
    client.set_time(122_000);
    fetch(&mut client, 200, b"two");
    assert_eq!(events(&mut client), [Event::Picture]);
    assert_eq!(client.picture(CAMERA, 40, 30), Some((2, &b"two"[..])));
}

#[test]
fn another_address_is_asked_for_at_once() {
    let mut client = live();
    client.picture(CAMERA, 40, 30);
    fetch(&mut client, 200, b"one");
    answer(
        &mut client,
        r#"{"cursor": "2", "etag": "e", "cards": {"a": {"values": {"camera.s0.picture_url": "/pictures/a0?v=2"}}}}"#,
    );
    assert!(fetch(&mut client, 200, b"two").contains("v=2"));
    // And one that is gone isn't asked for.
    answer(
        &mut client,
        r#"{"cursor": "3", "etag": "e", "cards": {"a": {"values": {"camera.s0.picture_url": null}}}}"#,
    );
    client.set_time(100_000);
    assert!(request(&mut client).is_poll());
}

#[test]
fn one_that_fails_waits_and_holds_nothing_up() {
    let mut client = live();
    client.picture(CAMERA, 40, 30);
    client.picture(OTHER, 40, 30);
    fetch(&mut client, 502, b"");
    assert!(fetch(&mut client, 200, b"other").contains("a1"));
    assert_eq!(events(&mut client), [Event::Picture]);
    assert!(!client.is_picture_missing());
    assert!(request(&mut client).is_poll());
    client.set_time(21_000);
    fetch(&mut client, 200, b"one");
    assert_eq!(events(&mut client), [Event::Picture]);
}

#[test]
fn no_connection_backs_off() {
    let mut client = live();
    client.picture(CAMERA, 40, 30);
    fetch(&mut client, 0, b"");
    assert!(matches!(client.step(), Step::WaitMs(_)));
    assert_eq!(
        events(&mut client),
        [Event::Status("can't reach Home Assistant".into())]
    );
}

#[test]
fn only_the_screen_that_is_on_has_its_pictures_fetched() {
    let mut client = live();
    client.picture(CAMERA, 40, 30);
    client.page(true);
    events(&mut client);
    assert!(request(&mut client).is_poll());
    client.picture(CAMERA, 40, 30);
    assert!(fetch(&mut client, 200, b"b").contains("b0"));
    client.page(false);
    assert!(client.picture(CAMERA, 40, 30).is_none());
    fetch(&mut client, 200, b"a");
    // Both are kept.
    client.page(true);
    assert_eq!(client.picture(CAMERA, 40, 30), Some((1, &b"b"[..])));
}

#[test]
fn another_size_replaces_the_one_before() {
    let mut client = live();
    client.picture(CAMERA, 40, 30);
    client.set_time(100);
    client.picture(CAMERA, 80, 60);
    assert!(fetch(&mut client, 200, b"large").contains("w=80&h=60"));
    assert!(request(&mut client).is_poll());
    for url in ["", "http://x/y", "rc-slot://camera.s0"] {
        assert!(client.picture(url, 40, 30).is_none());
    }
    client.picture(OTHER, 0, 30);
    client.picture(OTHER, 4000, 30);
    assert!(request(&mut client).is_poll());
}

#[test]
fn the_same_one_at_two_sizes_is_kept_twice_until_one_is_gone() {
    let mut client = live();
    for now in [0, 100] {
        client.set_time(now);
        client.picture(CAMERA, 40, 30);
        client.picture(CAMERA, 80, 60);
        fetch(&mut client, 200, b"jpeg");
    }
    client.set_time(200);
    assert!(client.picture(CAMERA, 40, 30).is_some());
    assert!(client.picture(CAMERA, 80, 60).is_some());
    assert!(request(&mut client).is_poll());
    // The screen is drawn again, with one other size of it.
    client.set_time(300);
    assert!(client.picture(CAMERA, 50, 50).is_none());
    assert!(fetch(&mut client, 200, b"jpeg").contains("w=50"));
    client.set_time(70_000);
    assert!(fetch(&mut client, 200, b"jpeg").contains("w=50"));
    assert!(request(&mut client).is_poll());
}

#[test]
fn a_picture_says_nothing_about_the_rest() {
    let mut client = live();
    client.picture(CAMERA, 40, 30);
    fetch(&mut client, 200, b"one");
    let mut waits = Vec::new();
    for now_ms in [61_000, 122_000, 183_000] {
        let poll = request(&mut client);
        client.handle(&poll, 502, b"");
        if let Step::WaitMs(ms) = client.step() {
            waits.push(ms);
        }
        client.set_time(now_ms);
        fetch(&mut client, 200, b"one");
    }
    assert_eq!(waits, [2_500, 5_000, 10_000]);
}
