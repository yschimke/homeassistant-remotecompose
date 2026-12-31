//! What a wall panel lets someone with its key do from afar: look at its screen, ask how it is,
//! move between screens, restart it and update it.
//!
//! This reads requests and writes answers, and does no I/O. The firmware does what a [`Call`] says.
//!
//! | Request | |
//! |---|---|
//! | `GET /status` | [`Status`] as JSON |
//! | `GET /log` | What the last run and this one printed, as text |
//! | `GET /snapshot.runs` | The frame on the screen, packed as [`runs`] says |
//! | `GET /snapshot.bmp` | The same as it is, which takes long with a weak signal |
//! | `POST /page?by=1` or `-1` | The next screen or the one before, as a swipe |
//! | `POST /bench` | Times how the screen is drawn, on a build with timers, and prints it |
//! | `POST /dashboard?path=…` | Another dashboard |
//! | `POST /tap?x=…&y=…` | A tap, on a panel that shows the sample only |
//! | `POST /restart`, with `?safe=1` | Restart, into safe mode |
//! | `POST /update?sha256=…`, with `&rehearse=1` | Install the app image in the body |
//! | The same with `&unpacked=…` | The body is in zlib's format, and unpacks to this many bytes |
//!
//! Each needs the key in [`KEY_HEADER`]. Without it, the answer is a 401, whatever was asked.
#![no_std]
extern crate alloc;

pub mod bmp;
pub mod runs;
mod status;
mod trouble;

use alloc::string::String;
use alloc::vec::Vec;

use subtle::ConstantTimeEq;

pub use status::{
    CardError, Connection, Display, FailedCopy, LeftOut, Memory, StackUse, Status, Update,
};
pub use trouble::Trouble;

/// The header with the key.
pub const KEY_HEADER: &str = "X-Panel-Key";
/// The most a request's head may take.
pub const HEAD_BYTES: usize = 1024;
/// The shortest key there is: 128 bits in hexadecimal.
const KEY_LENGTH: usize = 32;

/// The key a request has to show.
#[derive(Clone, Copy)]
pub struct Key(&'static str);

impl Key {
    /// `None` if it's too short to be safe.
    pub fn new(key: &'static str) -> Option<Self> {
        (key.len() >= KEY_LENGTH).then_some(Self(key))
    }

    /// Takes as long for any key of the right length.
    fn is(self, shown: &[u8]) -> bool {
        self.0.as_bytes().ct_eq(shown).into()
    }
}

/// What a request asks for.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Call {
    /// How the panel is.
    Status,
    /// What the last run and this one printed.
    Log,
    /// The frame on the screen.
    Snapshot {
        /// With its runs packed.
        packed: bool,
    },
    /// The next screen or the one before.
    Page {
        /// The next.
        forward: bool,
    },
    /// Another dashboard, by its `url_path`.
    Dashboard(String),
    /// A tap, in pixels.
    Tap {
        /// From the left.
        x: u16,
        /// From the top.
        y: u16,
    },
    /// Time how the screen is drawn, and print it.
    Bench,
    /// Restart.
    Restart {
        /// Into safe mode.
        safe: bool,
    },
    /// Install the app image that follows.
    Update {
        /// How many bytes follow.
        length: u32,
        /// How many those unpack to, if they are packed.
        unpacked: Option<u32>,
        /// The image's hash, not packed.
        sha256: [u8; 32],
        /// Check it, but don't install it.
        rehearse: bool,
    },
}

/// Why a request isn't done.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Refusal {
    /// It doesn't show the key.
    Unauthorized,
    /// There is no such thing here.
    NotFound,
    /// It isn't HTTP/1.1, or what it asks for isn't complete.
    Malformed,
}

impl Refusal {
    /// The answer's status line, after `HTTP/1.1`.
    pub fn status(self) -> &'static str {
        match self {
            Self::Unauthorized => "401 Unauthorized",
            Self::NotFound => "404 Not Found",
            Self::Malformed => "400 Bad Request",
        }
    }
}

/// Reads a request's head: what it asks for, and how many bytes it takes. `None` until all of it is
/// here. `has_taps` says whether this panel takes taps at all.
///
/// # Errors
///
/// If it has no key, or can't be done. Anything about a request without the key is only that.
pub fn read(head: &[u8], key: Key, has_taps: bool) -> Result<Option<(Call, usize)>, Refusal> {
    let mut headers = [httparse::EMPTY_HEADER; 24];
    let mut request = httparse::Request::new(&mut headers);
    let bytes = match request.parse(head) {
        Ok(httparse::Status::Complete(bytes)) => bytes,
        Ok(httparse::Status::Partial) if head.len() < HEAD_BYTES => return Ok(None),
        _ => return Err(Refusal::Unauthorized),
    };
    let header = |name: &str| {
        let mut found = request
            .headers
            .iter()
            .filter(|h| h.name.eq_ignore_ascii_case(name));
        // Twice is a trick.
        found.next().filter(|_| found.next().is_none())
    };
    if !header(KEY_HEADER).is_some_and(|shown| key.is(shown.value)) {
        return Err(Refusal::Unauthorized);
    }

    let target = request.path.ok_or(Refusal::Malformed)?;
    let (path, query) = target.split_once('?').unwrap_or((target, ""));
    let query = Query(query);
    let call = match (request.method, path) {
        (Some("GET"), "/status") => Call::Status,
        (Some("GET"), "/log") => Call::Log,
        (Some("GET"), "/snapshot.bmp") => Call::Snapshot { packed: false },
        (Some("GET"), "/snapshot.runs") => Call::Snapshot { packed: true },
        (Some("POST"), "/page") => match query.get("by") {
            Some("1") => Call::Page { forward: true },
            Some("-1") => Call::Page { forward: false },
            _ => return Err(Refusal::Malformed),
        },
        (Some("POST"), "/dashboard") => {
            let path = query.get("path").and_then(decode);
            Call::Dashboard(path.ok_or(Refusal::Malformed)?)
        }
        (Some("POST"), "/bench") => Call::Bench,
        (Some("POST"), "/tap") if has_taps => Call::Tap {
            x: query.number("x")?,
            y: query.number("y")?,
        },
        (Some("POST"), "/restart") => Call::Restart {
            safe: query.get("safe") == Some("1"),
        },
        (Some("POST"), "/update") => {
            let length = header("content-length")
                .and_then(|h| str::from_utf8(h.value).ok())
                .and_then(|length| length.trim().parse().ok());
            Call::Update {
                length: length.ok_or(Refusal::Malformed)?,
                unpacked: match query.get("unpacked") {
                    Some(size) => Some(size.parse().map_err(|_| Refusal::Malformed)?),
                    None => None,
                },
                sha256: query
                    .get("sha256")
                    .and_then(hash)
                    .ok_or(Refusal::Malformed)?,
                rehearse: query.get("rehearse") == Some("1"),
            }
        }
        _ => return Err(Refusal::NotFound),
    };
    Ok(Some((call, bytes)))
}

/// An answer's head. The connection closes after each.
pub fn head(status: &str, kind: &str, length: usize) -> String {
    alloc::format!(
        "HTTP/1.1 {status}\r\nContent-Type: {kind}\r\nContent-Length: {length}\r\n\
         Cache-Control: no-store\r\nConnection: close\r\n\r\n"
    )
}

struct Query<'a>(&'a str);

impl<'a> Query<'a> {
    fn get(&self, name: &str) -> Option<&'a str> {
        self.0
            .split('&')
            .filter_map(|pair| pair.split_once('='))
            .find_map(|(key, value)| (key == name).then_some(value))
    }

    fn number(&self, name: &str) -> Result<u16, Refusal> {
        let number = self.get(name).and_then(|number| number.parse().ok());
        number.ok_or(Refusal::Malformed)
    }
}

fn hash(hex: &str) -> Option<[u8; 32]> {
    let (pairs, []) = hex.as_bytes().as_chunks::<2>() else {
        return None;
    };
    let bytes: Option<Vec<u8>> = pairs.iter().map(|pair| byte(*pair)).collect();
    bytes?.try_into().ok()
}

fn byte(hex: [u8; 2]) -> Option<u8> {
    if !hex.iter().all(u8::is_ascii_hexdigit) {
        return None;
    }
    u8::from_str_radix(str::from_utf8(&hex).ok()?, 16).ok()
}

fn decode(text: &str) -> Option<String> {
    let mut bytes = Vec::new();
    let mut rest = text.as_bytes();
    while let Some((&first, after)) = rest.split_first() {
        rest = after;
        if first == b'%' {
            let (hex, after) = after.split_first_chunk::<2>()?;
            bytes.push(byte(*hex)?);
            rest = after;
        } else {
            bytes.push(first);
        }
    }
    String::from_utf8(bytes)
        .ok()
        .filter(|text| !text.is_empty())
}
