//! Home Assistant is a script here: what it answers, and what it was asked.
#![allow(
    clippy::unwrap_used,
    clippy::panic,
    clippy::indexing_slicing,
    reason = "a test"
)]
use std::collections::VecDeque;
use std::convert::Infallible;
use std::future::Future;
use std::pin::pin;
use std::task::{Context, Poll, Waker};

use embedded_io_async::{ErrorType, Read, Write};
use terrazzo_wall_client::{Config, Request, Step, WallClient};
use terrazzo_wall_home::{Access, DEMO, DEMO_GUEST, Error, Home, Server, SignedIn};

/// Nothing here ever waits.
fn run<T>(future: impl Future<Output = T>) -> T {
    match pin!(future).poll(&mut Context::from_waker(Waker::noop())) {
        Poll::Ready(value) => value,
        Poll::Pending => panic!("it waits"),
    }
}

/// Gives an answer after each request, a few bytes at a time, and then closes.
#[derive(Default)]
struct Script {
    answers: VecDeque<String>,
    asked: Vec<String>,
    coming: VecDeque<u8>,
    is_asked: bool,
}

impl Script {
    fn new<const N: usize>(answers: [&str; N]) -> Self {
        Self {
            answers: answers.map(String::from).into(),
            ..Self::default()
        }
    }
}

impl ErrorType for Script {
    type Error = Infallible;
}

impl Read for Script {
    async fn read(&mut self, buf: &mut [u8]) -> Result<usize, Infallible> {
        if std::mem::take(&mut self.is_asked) {
            assert!(self.coming.is_empty(), "an answer was left unread");
            self.coming
                .extend(self.answers.pop_front().unwrap_or_default().bytes());
        }
        let count = buf.len().min(self.coming.len()).min(7);
        for (to, byte) in buf.iter_mut().zip(self.coming.drain(..count)) {
            *to = byte;
        }
        Ok(count)
    }
}

impl Write for Script {
    async fn write(&mut self, buf: &[u8]) -> Result<usize, Infallible> {
        self.asked.push(String::from_utf8(buf.to_vec()).unwrap());
        self.is_asked = true;
        Ok(buf.len())
    }

    async fn flush(&mut self) -> Result<(), Infallible> {
        Ok(())
    }
}

fn answer(head: &str, body: &str) -> String {
    let length = body.len();
    format!("HTTP/1.1 {head}\r\nContent-Length: {length}\r\n\r\n{body}")
}

fn request() -> Request {
    let Step::Request(request) = WallClient::new(Config::default()).step() else {
        panic!("a new client asks something");
    };
    request
}

fn demo() -> Home {
    Home::new(Server::parse(DEMO).unwrap(), Access::Guest(DEMO_GUEST))
}

fn home() -> Home {
    let server = Server::parse("http://ha.test:8123/under/").unwrap();
    Home::new(server, Access::Token("abc"))
}

const TOKEN: &str = r#"{"access_token":"one","refresh_token":"again","expires_in":1800}"#;

fn login() -> [String; 3] {
    [
        answer("200 OK", r#"{"type":"form","flow_id":"f1"}"#),
        answer("200 OK", r#"{"type":"create_entry","result":"c0de"}"#),
        answer("200 OK", TOKEN),
    ]
}

#[test]
fn an_address_is_taken_apart() {
    let server = Server::parse("https://ha.test").unwrap();
    assert_eq!(
        (server.host, server.port, server.is_tls),
        ("ha.test", 443, true)
    );
    let server = Server::parse("http://ha.test:8123/").unwrap();
    assert_eq!(
        (server.host, server.port, server.is_tls),
        ("ha.test", 8123, false)
    );
    for url in ["ha.test", "ftp://ha.test", "https://", "http://ha.test:x"] {
        assert_eq!(Server::parse(url), None);
    }
}

#[test]
fn requests_share_a_connection() {
    let (one, two) = (answer("200 OK", "[1]"), answer("404 Not Found", ""));
    let mut script = Script::new([&one, &two]);
    let mut home = home();
    assert!(!home.needs_sign_in(u64::MAX));
    let first = run(home.ask(&mut script, &request(), 0)).unwrap();
    assert_eq!((first.status, first.body.as_slice()), (200, &b"[1]"[..]));
    assert!(first.keeps);
    assert_eq!(
        run(home.ask(&mut script, &request(), 0)).unwrap().status,
        404
    );
    assert_eq!(
        script.asked[0],
        "GET /under/api/terrazzo/wall/v1/dashboards HTTP/1.1\r\nHost: ha.test:8123\r\n\
         Authorization: Bearer abc\r\n\r\n"
    );
    let error = run(home.ask(&mut script, &request(), 0)).err();
    assert_eq!(error, Some(Error::Closed));
}

#[test]
fn the_end_of_a_connection_is_told() {
    let whole = "HTTP/1.1 200 OK\r\n\r\nto the end";
    let last = run(home().ask(&mut Script::new([whole]), &request(), 0)).unwrap();
    assert_eq!(
        (last.body.as_slice(), last.keeps),
        (&b"to the end"[..], false)
    );
    let closing = answer("200 OK\r\nConnection: close", "x");
    let last = run(home().ask(&mut Script::new([&closing]), &request(), 0)).unwrap();
    assert!(!last.keeps);
    let cut = "HTTP/1.1 200 OK\r\nContent-Length: 9\r\n\r\nhalf";
    let error = run(home().ask(&mut Script::new([cut]), &request(), 0)).err();
    assert!(matches!(error, Some(Error::Broken(_))));
}

#[test]
fn an_answer_that_is_too_large_is_refused() {
    let head = "HTTP/1.1 200 OK\r\nContent-Length: 999999\r\n\r\n";
    let error = run(home().ask(&mut Script::new([head]), &request(), 0)).err();
    assert_eq!(error, Some(Error::TooLarge));
}

#[test]
fn how_large_an_answer_may_be_is_the_hosts_choice() {
    let body = "x".repeat(300 * 1024);
    // With its length before it, and ending where the connection does.
    let known = answer("200 OK", &body);
    let open = format!("HTTP/1.1 200 OK\r\n\r\n{body}");
    for whole in [&known, &open] {
        let ask = |mut home: Home| run(home.ask(&mut Script::new([whole]), &request(), 0));
        assert_eq!(ask(home()).err(), Some(Error::TooLarge));
        let larger = home().with_answers_up_to(body.len());
        assert_eq!(ask(larger).unwrap().body.len(), body.len());
        let smaller = home().with_answers_up_to(body.len() - 1);
        assert_eq!(ask(smaller).err(), Some(Error::TooLarge));
    }
}

#[test]
fn a_guest_signs_in_and_gets_the_next_token_in_time() {
    let [page, code, token] = login();
    let next = answer("200 OK", r#"{"access_token":"two","expires_in":1800}"#);
    let mut script = Script::new([&page, &code, &token, &answer("200 OK", "[]"), &next]);
    let mut home = demo();
    assert!(home.needs_sign_in(0));
    assert_eq!(run(home.sign_in(&mut script, 1000)), Ok(SignedIn::Anew));
    assert!(script.asked[1].starts_with("POST /auth/login_flow/f1 HTTP/1.1\r\n"));
    assert!(script.asked[1].contains(r#""password":"demo""#));
    assert!(script.asked[2].contains("client_id=https%3A%2F%2Fyschimke.github.io%2F"));
    assert!(script.asked[2].contains("&code=c0de&redirect_uri=rcha%3A%2F%2Fauth-callback"));
    // The password and the code go without a token.
    assert!(!script.asked[..3].concat().contains("Authorization"));

    run(home.ask(&mut script, &request(), 1000)).unwrap();
    assert!(script.asked[3].contains("Bearer one\r\n"));
    let renew_at = 1000 + (1800 - 90) * 1000;
    assert!(!home.needs_sign_in(renew_at - 1));
    assert!(home.needs_sign_in(renew_at));
    assert_eq!(
        run(home.sign_in(&mut script, renew_at)),
        Ok(SignedIn::Renewed)
    );
    assert!(script.asked[4].ends_with("&grant_type=refresh_token&refresh_token=again"));
    assert!(!home.needs_sign_in(renew_at));
}

#[test]
fn a_token_that_ended_is_replaced() {
    let [page, code, token] = login();
    let refused = answer("401 Unauthorized", "");
    let gone = answer("400 Bad Request", "{}");
    let mut script = Script::new([&page, &code, &token, &refused, &gone, &page, &code, &token]);
    let mut home = demo();
    run(home.sign_in(&mut script, 0)).unwrap();
    run(home.ask(&mut script, &request(), 0)).unwrap();
    assert!(home.needs_sign_in(0));
    // The one to renew it with has ended as well.
    assert_eq!(run(home.sign_in(&mut script, 0)), Ok(SignedIn::Anew));
    assert_eq!(script.asked.len(), 8);
}

#[test]
fn a_lost_connection_does_not_lose_the_sign_in() {
    let [page, code, token] = login();
    let mut home = demo();
    run(home.sign_in(&mut Script::new([&page, &code, &token]), 0)).unwrap();
    let late = 1800 * 1000;
    assert_eq!(
        run(home.sign_in(&mut Script::new([]), late)),
        Err(Error::Closed)
    );
    assert_eq!(
        run(home.sign_in(&mut Script::new([&token]), late)),
        Ok(SignedIn::Renewed)
    );
}

#[test]
fn a_refused_sign_in_says_at_which_step() {
    let [page, ..] = login();
    let wrong = answer("200 OK", r#"{"type":"form","step_id":"init"}"#);
    let error = run(demo().sign_in(&mut Script::new([&page, &wrong]), 0)).unwrap_err();
    assert_eq!(
        error.to_string(),
        "can't sign in (name and password): Home Assistant doesn't know them"
    );
    let error = run(demo().sign_in(&mut Script::new([&answer("403 Forbidden", "")]), 0));
    assert_eq!(
        error.unwrap_err().to_string(),
        "can't sign in (login page): HTTP 403"
    );
}

#[test]
fn a_server_that_was_asked_too_much_is_left_alone() {
    let busy = answer("429 Too Many Requests\r\nRetry-After: 5", "later");
    let mut home = home();
    assert!(home.rest(0).is_none());
    run(home.ask(&mut Script::new([&busy]), &request(), 1000)).unwrap();
    let rest = home.rest(5999).unwrap();
    assert_eq!((rest.status, rest.body.as_slice()), (429, &b"later"[..]));
    assert!(home.rest(6000).is_none());
}
