//! What answers the panel: the made-up home, or a Home Assistant.
use std::sync::mpsc::{Receiver, channel};
use std::sync::{Arc, Mutex, PoisonError};
use std::time::{Duration, Instant};

use serde_json::{Value, json};
use terrazzo_wall_client::{Method, Request};
use terrazzo_wall_sample::{Answer, Sample};

use crate::Failure;

type Answered = (Request, u16, Vec<u8>);

pub(crate) enum Home {
    Sample {
        home: Box<Sample>,
        /// Goes only as far as [`Home::wait`] takes it.
        now_ms: u64,
        asked: Option<Request>,
    },
    Server {
        server: Arc<Server>,
        since: Instant,
        asked: Option<Receiver<Answered>>,
    },
}

impl Home {
    pub(crate) fn sample() -> Self {
        Self::Sample {
            home: Box::default(),
            now_ms: 0,
            asked: None,
        }
    }

    pub(crate) fn server(server: Server) -> Self {
        Self::Server {
            server: Arc::new(server),
            since: Instant::now(),
            asked: None,
        }
    }

    pub(crate) fn now_ms(&self) -> u64 {
        match self {
            Self::Sample { now_ms, .. } => *now_ms,
            Self::Server { since, .. } => since.elapsed().as_millis() as u64,
        }
    }

    pub(crate) fn wait(&mut self, ms: u64) {
        match self {
            Self::Sample { now_ms, .. } => *now_ms += ms,
            Self::Server { .. } => std::thread::sleep(Duration::from_millis(ms)),
        }
    }

    pub(crate) fn ask(&mut self, request: Request) {
        match self {
            Self::Sample { asked, .. } => *asked = Some(request),
            Self::Server { server, asked, .. } => {
                let (sender, receiver) = channel();
                *asked = Some(receiver);
                let server = server.clone();
                std::thread::spawn(move || {
                    let (status, body) = server.exchange(&request).unwrap_or_else(|failure| {
                        eprintln!("{failure}");
                        (0, Vec::new())
                    });
                    // Nobody is there any more if it was given up.
                    let _ = sender.send((request, status, body));
                });
            }
        }
    }

    /// Drops the request being made.
    pub(crate) fn give_up(&mut self) {
        match self {
            Self::Sample { asked, .. } => *asked = None,
            Self::Server { asked, .. } => *asked = None,
        }
    }

    /// Its answer, if it's here.
    pub(crate) fn answer(&mut self) -> Option<Answered> {
        match self {
            Self::Sample {
                home,
                now_ms,
                asked,
            } => {
                let request = asked.take()?;
                match home.answer(*now_ms, &request) {
                    Answer::Now(status, body) => Some((request, status, body.into_owned())),
                    Answer::At { .. } => {
                        *asked = Some(request);
                        None
                    }
                }
            }
            Self::Server { asked, .. } => {
                let answered = asked.as_ref()?.try_recv().ok()?;
                *asked = None;
                Some(answered)
            }
        }
    }
}

/// A Home Assistant, signed in to.
pub(crate) struct Server {
    url: String,
    agent: ureq::Agent,
    access: Mutex<Access>,
}

struct Access {
    token: String,
    /// What gets the next one, for a sign-in with a password, and when.
    refresh: Option<(String, Instant)>,
}

impl Server {
    /// Signs in with what the environment has.
    pub(crate) fn sign_in(url: &str) -> Result<Self, Failure> {
        let config = ureq::Agent::config_builder().http_status_as_error(false);
        let server = Self {
            url: url.trim_end_matches('/').into(),
            agent: config.build().into(),
            access: Mutex::new(Access {
                token: String::new(),
                refresh: None,
            }),
        };
        let variable = |name| std::env::var(name).ok().filter(|value| !value.is_empty());
        let access = if let Some(token) = variable("HA_TOKEN") {
            Access {
                token,
                refresh: None,
            }
        } else if let (Some(name), Some(password)) =
            (variable("HA_USERNAME"), variable("HA_PASSWORD"))
        {
            server.log_in(&name, &password)?
        } else {
            return Err("set HA_TOKEN, or HA_USERNAME and HA_PASSWORD".into());
        };
        *server.access.lock().unwrap_or_else(PoisonError::into_inner) = access;
        Ok(server)
    }

    /// Home Assistant's own sign-in, as its web page does it.
    fn log_in(&self, name: &str, password: &str) -> Result<Access, Failure> {
        let client = format!("{}/", self.url);
        let flow = self.post_json(
            "/auth/login_flow",
            json!({
                "client_id": client, "redirect_uri": client, "handler": ["homeassistant", null],
            }),
        )?;
        let flow = flow["flow_id"]
            .as_str()
            .ok_or("Home Assistant takes no password")?;
        let done = self.post_json(
            &format!("/auth/login_flow/{flow}"),
            json!({ "client_id": client, "username": name, "password": password }),
        )?;
        if done["type"] != "create_entry" {
            return Err(match done["step_id"].as_str() {
                Some("mfa") => "this user has a second factor: use HA_TOKEN".into(),
                _ => "Home Assistant doesn't know this name and password".into(),
            });
        }
        let code = done["result"].as_str().unwrap_or_default();
        self.token(
            &[("grant_type", "authorization_code"), ("code", code)],
            None,
        )
    }

    fn token(&self, form: &[(&str, &str)], refresh: Option<&str>) -> Result<Access, Failure> {
        let client = format!("{}/", self.url);
        let form = form.iter().copied().chain([("client_id", client.as_str())]);
        let mut answer = self
            .agent
            .post(format!("{}/auth/token", self.url))
            .send_form(form)?;
        let answer: Value = serde_json::from_str(&answer.body_mut().read_to_string()?)?;
        let token = answer["access_token"].as_str().ok_or("no access token")?;
        let refresh = answer["refresh_token"].as_str().or(refresh);
        let seconds = answer["expires_in"].as_u64().unwrap_or(1800);
        // A minute early, for a poll that is held.
        let at = Instant::now() + Duration::from_secs(seconds.saturating_sub(60));
        Ok(Access {
            token: token.into(),
            refresh: refresh.map(|refresh| (refresh.into(), at)),
        })
    }

    fn post_json(&self, path: &str, body: Value) -> Result<Value, Failure> {
        let mut answer = self
            .agent
            .post(format!("{}{path}", self.url))
            .content_type("application/json")
            .send(body.to_string())?;
        Ok(serde_json::from_str(&answer.body_mut().read_to_string()?)?)
    }

    /// A token that still works.
    fn access(&self) -> Result<String, Failure> {
        let mut access = self.access.lock().unwrap_or_else(PoisonError::into_inner);
        if let Some((refresh, at)) = access.refresh.clone()
            && Instant::now() >= at
        {
            let form = [
                ("grant_type", "refresh_token"),
                ("refresh_token", refresh.as_str()),
            ];
            *access = self.token(&form, Some(&refresh))?;
        }
        Ok(access.token.clone())
    }

    fn exchange(&self, request: &Request) -> Result<(u16, Vec<u8>), Failure> {
        let url = format!("{}{}", self.url, request.path);
        let bearer = format!("Bearer {}", self.access()?);
        let timeout = Some(Duration::from_millis(request.timeout_ms.into()));
        let mut answer = match request.method {
            Method::Get => {
                let call = self.agent.get(url).header("Authorization", bearer);
                call.config().timeout_global(timeout).build().call()?
            }
            Method::Post => {
                let call = self.agent.post(url).header("Authorization", bearer);
                let call = call.config().timeout_global(timeout).build();
                call.content_type("application/json").send(&request.body)?
            }
        };
        Ok((answer.status().as_u16(), answer.body_mut().read_to_vec()?))
    }
}
