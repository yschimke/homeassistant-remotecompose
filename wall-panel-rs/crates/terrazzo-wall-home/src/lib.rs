//! Home Assistant, as a wall panel talks to it: signed in, one request after the other on a
//! connection that stays open.
//!
//! It opens no connection itself. The host does, over TLS or not, and passes it to
//! [`Home::sign_in`] and [`Home::ask`]. After an [`Error`], or an [`Answer`] that doesn't
//! [keep](Answer::keeps) the connection, the host opens the next one.
#![no_std]
extern crate alloc;

mod http;
mod server;

use alloc::format;
use alloc::string::{String, ToString};
use alloc::vec::Vec;
use core::fmt;

use embedded_io_async::{Read, Write};
use serde::Deserialize;
use serde_json::{Value, json};
use terrazzo_wall_client::{Method, Request};

pub use server::Server;

/// The public demo: a Home Assistant of made-up devices that anyone may read and nobody may
/// control. See `deploy/demo-ha/README.md`.
pub const DEMO: &str = "https://ha-demo.coo.ee";
/// Its guest, as its documentation gives it. It lets in only what signs in as Terrazzo's app does.
pub const DEMO_GUEST: Guest = Guest {
    client: "https://yschimke.github.io/homeassistant-remotecompose/terrazzo-auth/index.html",
    redirect: "rcha://auth-callback",
    name: "demo",
    password: "demo",
};

const OK: u16 = 200;
const UNAUTHORIZED: u16 = 401;
const TOO_MANY: u16 = 429;
/// What to wait after that, if the server doesn't say, and at most.
const REST_S: u32 = 60;
const LONGEST_REST_S: u32 = 15 * 60;
/// How long before a token ends the next one is asked for: longer than a poll is held.
const EARLY_S: u64 = 90;

/// How the panel gets in.
#[derive(Clone, Copy)]
pub enum Access {
    /// With a long-lived access token.
    Token(&'static str),
    /// With a name and a password.
    Guest(Guest),
}

/// Someone who signs in as they would on Home Assistant's own page.
#[derive(Clone, Copy)]
pub struct Guest {
    /// The app they sign in to, a URL.
    pub client: &'static str,
    /// Where that app would have the browser go next.
    pub redirect: &'static str,
    /// Their name.
    pub name: &'static str,
    /// Their password.
    pub password: &'static str,
}

/// Why there is no answer.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Error {
    /// The connection ended before any of the answer came: one that was open for long may.
    Closed,
    /// The connection failed, with what it said.
    Broken(String),
    /// It isn't HTTP/1.1 that this reads.
    Malformed,
    /// It's over the limit, or over what memory is left.
    TooLarge,
    /// Home Assistant doesn't let the panel in, and at which step.
    Refused(&'static str, String),
}

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Closed => f.write_str("Home Assistant closed the connection"),
            Self::Broken(why) => write!(f, "the connection to Home Assistant broke: {why}"),
            Self::Malformed => f.write_str("Home Assistant's answer can't be read"),
            Self::TooLarge => f.write_str("Home Assistant's answer is too large"),
            Self::Refused(step, why) => write!(f, "can't sign in ({step}): {why}"),
        }
    }
}

/// What Home Assistant answered.
pub struct Answer {
    /// The HTTP status.
    pub status: u16,
    /// The body.
    pub body: Vec<u8>,
    /// Whether the connection takes another request.
    pub keeps: bool,
}

/// What [`Home::sign_in`] did.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SignedIn {
    /// Signed in with the name and password.
    Anew,
    /// Only got the next token.
    Renewed,
}

/// Home Assistant, and what lets the panel in.
pub struct Home {
    server: Server,
    access: Access,
    token: String,
    refresh: Option<String>,
    /// When to get the next token.
    renew_at_ms: u64,
    /// It said that it's asked too much: until when, and in which words.
    rests: Option<(u64, Vec<u8>)>,
}

/// A step of Home Assistant's own sign-in.
#[derive(Deserialize)]
struct Flow {
    #[serde(rename = "type")]
    kind: String,
    flow_id: Option<String>,
    step_id: Option<String>,
    result: Option<String>,
}

#[derive(Deserialize)]
struct Token {
    access_token: String,
    refresh_token: Option<String>,
    expires_in: Option<u64>,
}

impl Home {
    /// Nothing is asked yet.
    pub fn new(server: Server, access: Access) -> Self {
        let token = match access {
            Access::Token(token) => token.into(),
            Access::Guest(_) => String::new(),
        };
        Self {
            server,
            access,
            token,
            refresh: None,
            renew_at_ms: 0,
            rests: None,
        }
    }

    /// Where it is.
    pub fn server(&self) -> &Server {
        &self.server
    }

    /// Whether it signs in for its token.
    pub fn is_guest(&self) -> bool {
        matches!(self.access, Access::Guest(_))
    }

    /// Whether [`sign_in`](Self::sign_in) has to come before the next request.
    pub fn needs_sign_in(&self, now_ms: u64) -> bool {
        matches!(self.access, Access::Guest(_))
            && (self.token.is_empty() || now_ms >= self.renew_at_ms)
    }

    /// The answer to any request while Home Assistant wants to be left alone, for which there is
    /// no need to ask.
    pub fn rest(&self, now_ms: u64) -> Option<Answer> {
        let (until, body) = self.rests.as_ref()?;
        (now_ms < *until).then(|| Answer {
            status: TOO_MANY,
            body: body.clone(),
            keeps: true,
        })
    }

    /// Gets a token: the next one if there was one, or by signing in as Home Assistant's own page
    /// does.
    pub async fn sign_in<S: Read + Write>(
        &mut self,
        stream: &mut S,
        now_ms: u64,
    ) -> Result<SignedIn, Error> {
        let Access::Guest(guest) = self.access else {
            return Ok(SignedIn::Renewed);
        };
        self.token.clear();
        if let Some(refresh) = self.refresh.take() {
            let form = [("grant_type", "refresh_token"), ("refresh_token", &refresh)];
            let token = self.token(stream, guest, &form, now_ms).await;
            match token {
                Ok(()) => {
                    // The answer to this one has no other.
                    self.refresh.get_or_insert(refresh);
                    return Ok(SignedIn::Renewed);
                }
                // It doesn't hold any more.
                Err(Error::Refused(..)) if self.rest(now_ms).is_none() => {}
                Err(error) => {
                    self.refresh = Some(refresh);
                    return Err(error);
                }
            }
        }
        let (client, redirect) = (guest.client, guest.redirect);
        let ask = json!({
            "client_id": client, "redirect_uri": redirect, "handler": ["homeassistant", null],
        });
        let step = "login page";
        let flow = self
            .post_json(stream, step, "/auth/login_flow", &ask, now_ms)
            .await?;
        let flow = flow
            .flow_id
            .ok_or_else(|| Error::Refused(step, "it takes no password".into()))?;
        let path = format!("/auth/login_flow/{flow}");
        let ask = json!({
            "client_id": client, "username": guest.name, "password": guest.password,
        });
        let step = "name and password";
        let done = self.post_json(stream, step, &path, &ask, now_ms).await?;
        let Some(code) = done.result.filter(|_| done.kind == "create_entry") else {
            let why = match done.step_id.as_deref() {
                Some("mfa") => "this user has a second factor",
                _ => "Home Assistant doesn't know them",
            };
            return Err(Error::Refused(step, why.into()));
        };
        let form = [
            ("grant_type", "authorization_code"),
            ("code", &code),
            ("redirect_uri", redirect),
        ];
        self.token(stream, guest, &form, now_ms).await?;
        Ok(SignedIn::Anew)
    }

    /// Makes a request. Sign in first, if [needed](Self::needs_sign_in).
    pub async fn ask<S: Read + Write>(
        &mut self,
        stream: &mut S,
        request: &Request,
        now_ms: u64,
    ) -> Result<Answer, Error> {
        let post = match request.method {
            Method::Get => None,
            Method::Post => Some(("application/json", request.body.as_bytes())),
        };
        self.exchange(stream, &request.path, post, now_ms).await
    }

    /// Posts bytes that no [`Request`] has, such as what is on the screen. As with [`ask`](Self::ask),
    /// sign in before it if that is needed.
    pub async fn post_bytes<S: Read + Write>(
        &mut self,
        stream: &mut S,
        path: &str,
        body: &[u8],
        now_ms: u64,
    ) -> Result<Answer, Error> {
        let post = Some(("application/octet-stream", body));
        self.exchange(stream, path, post, now_ms).await
    }

    async fn exchange<S: Read + Write>(
        &mut self,
        stream: &mut S,
        path: &str,
        post: Option<(&str, &[u8])>,
        now_ms: u64,
    ) -> Result<Answer, Error> {
        let token = Some(self.token.as_str());
        let answer = http::exchange(stream, &self.server, path, token, post).await?;
        self.heed(&answer, now_ms);
        if answer.status == UNAUTHORIZED {
            // Whatever this token was good for. One that was given can't be replaced.
            self.renew_at_ms = 0;
        }
        Ok(Answer {
            status: answer.status,
            body: answer.body,
            keeps: answer.keeps,
        })
    }

    async fn token<S: Read + Write>(
        &mut self,
        stream: &mut S,
        guest: Guest,
        form: &[(&str, &str)],
        now_ms: u64,
    ) -> Result<(), Error> {
        let step = "token";
        let mut body = format!("client_id={}", encode(guest.client));
        for (name, value) in form {
            body.push_str(&format!("&{name}={}", encode(value)));
        }
        let kind = "application/x-www-form-urlencoded";
        let answer = self
            .post(stream, step, "/auth/token", kind, &body, now_ms)
            .await?;
        let token: Token = serde_json::from_slice(&answer).map_err(|_| Error::Malformed)?;
        self.token = token.access_token;
        self.refresh = token.refresh_token;
        let seconds = token.expires_in.unwrap_or(1800).saturating_sub(EARLY_S);
        self.renew_at_ms = now_ms.saturating_add(seconds.saturating_mul(1000));
        Ok(())
    }

    async fn post_json<S: Read + Write>(
        &mut self,
        stream: &mut S,
        step: &'static str,
        path: &str,
        body: &Value,
        now_ms: u64,
    ) -> Result<Flow, Error> {
        let kind = "application/json";
        let answer = self
            .post(stream, step, path, kind, &body.to_string(), now_ms)
            .await?;
        serde_json::from_slice(&answer).map_err(|_| Error::Malformed)
    }

    /// A step of signing in. It needs its connection for the next.
    async fn post<S: Read + Write>(
        &mut self,
        stream: &mut S,
        step: &'static str,
        path: &str,
        kind: &str,
        body: &str,
        now_ms: u64,
    ) -> Result<Vec<u8>, Error> {
        let post = Some((kind, body.as_bytes()));
        let answer = http::exchange(stream, &self.server, path, None, post).await?;
        self.heed(&answer, now_ms);
        if answer.status != OK {
            return Err(Error::Refused(step, format!("HTTP {}", answer.status)));
        }
        Ok(answer.body)
    }

    /// Leaves Home Assistant alone for as long as it asks to be.
    fn heed(&mut self, answer: &http::Answer, now_ms: u64) {
        if answer.status == TOO_MANY {
            let seconds = answer.retry_after_s.unwrap_or(REST_S).min(LONGEST_REST_S);
            let until = now_ms.saturating_add(u64::from(seconds).saturating_mul(1000));
            self.rests = Some((until, answer.body.clone()));
        }
    }
}

/// A form's value.
fn encode(value: &str) -> String {
    let mut out = String::new();
    for byte in value.bytes() {
        if byte.is_ascii_alphanumeric() || b"-_.~".contains(&byte) {
            out.push(char::from(byte));
        } else {
            out.push_str(&format!("%{byte:02X}"));
        }
    }
    out
}
