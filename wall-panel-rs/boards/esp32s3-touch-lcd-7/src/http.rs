//! One HTTP/1.1 request on a connection of its own.
use core::fmt;

use allocator_api2::vec::Vec;
use embedded_io_async::{Read, Write};
use esp_alloc::ExternalMemory;
use terrazzo_wall_client::{Method, Request};

/// The largest body to take, the size of the client's design cache.
const BODY_BYTES: usize = 256 * 1024;
/// The most an answer's status line and headers may take.
const HEAD_BYTES: usize = 4 * 1024;

/// A body, in PSRAM.
pub(crate) type Body = Vec<u8, ExternalMemory>;

/// Why there is no answer.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Error {
    /// The connection failed, or closed too early.
    Broken,
    /// It isn't HTTP/1.1 that this reads.
    Malformed,
    /// It is over the limit, or over what PSRAM has left.
    TooLarge,
}

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(match self {
            Self::Broken => "the connection to Home Assistant broke",
            Self::Malformed => "Home Assistant's answer can't be read",
            Self::TooLarge => "Home Assistant's answer is too large",
        })
    }
}

/// Where Home Assistant is.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct Server {
    /// Its name or address, and with its port as the `Host` header has it.
    pub(crate) host: &'static str,
    authority: &'static str,
    pub(crate) port: u16,
    /// What goes before each path.
    prefix: &'static str,
}

impl Server {
    /// From `http://<host>[:<port>][/<prefix>]`. `None` for any other URL, `https` too.
    pub(crate) fn parse(url: &'static str) -> Option<Self> {
        let rest = url.strip_prefix("http://")?.trim_end_matches('/');
        let slash = rest.find('/').unwrap_or(rest.len());
        let (authority, prefix) = rest.split_at_checked(slash)?;
        let (host, port) = match authority.split_once(':') {
            Some((host, port)) => (host, port.parse().ok()?),
            None => (authority, 80),
        };
        (!host.is_empty()).then_some(Self {
            host,
            authority,
            port,
            prefix,
        })
    }
}

/// Sends a request and reads the answer: its status and body.
pub(crate) async fn exchange<S: Read + Write>(
    stream: &mut S,
    server: &Server,
    token: &str,
    request: &Request,
) -> Result<(u16, Body), Error> {
    send(stream, server, token, request)
        .await
        .map_err(|_| Error::Broken)?;

    let mut answer = Vec::new_in(ExternalMemory);
    let head = loop {
        if let Some(head) = parse(&answer)? {
            break head;
        }
        if answer.len() >= HEAD_BYTES {
            return Err(Error::TooLarge);
        }
        if read(stream, &mut answer, HEAD_BYTES).await? == 0 {
            return Err(Error::Broken);
        }
    };
    answer.drain(..head.bytes);
    match head.length {
        Some(length) if length > BODY_BYTES => return Err(Error::TooLarge),
        Some(length) => {
            answer.truncate(length);
            while answer.len() < length {
                if read(stream, &mut answer, length).await? == 0 {
                    return Err(Error::Broken);
                }
            }
        }
        // It ends where the connection does.
        None => {
            while read(stream, &mut answer, BODY_BYTES.saturating_add(1)).await? > 0 {
                if answer.len() > BODY_BYTES {
                    return Err(Error::TooLarge);
                }
            }
        }
    }
    Ok((head.status, answer))
}

async fn send<S: Write>(
    stream: &mut S,
    server: &Server,
    token: &str,
    request: &Request,
) -> Result<(), S::Error> {
    let method = match request.method {
        Method::Get => "GET ",
        Method::Post => "POST ",
    };
    let head = [
        method,
        server.prefix,
        &request.path,
        " HTTP/1.1\r\nHost: ",
        server.authority,
        "\r\nAuthorization: Bearer ",
        token,
        "\r\nConnection: close\r\n",
    ];
    for part in head {
        stream.write_all(part.as_bytes()).await?;
    }
    if request.method == Method::Post {
        let length = alloc::format!(
            "Content-Type: application/json\r\nContent-Length: {}\r\n",
            request.body.len()
        );
        stream.write_all(length.as_bytes()).await?;
    }
    stream.write_all(b"\r\n").await?;
    stream.write_all(request.body.as_bytes()).await?;
    stream.flush().await
}

/// Reads once, up to `limit` bytes in all, and says how many came.
async fn read<S: Read>(stream: &mut S, into: &mut Body, limit: usize) -> Result<usize, Error> {
    let mut chunk = [0; 1024];
    let room = limit.saturating_sub(into.len()).min(chunk.len());
    let chunk = chunk.get_mut(..room).unwrap_or_default();
    let count = stream.read(chunk).await.map_err(|_| Error::Broken)?;
    into.try_reserve(count).map_err(|_| Error::TooLarge)?;
    into.extend_from_slice(chunk.get(..count).unwrap_or_default());
    Ok(count)
}

struct Head {
    status: u16,
    /// How long it is itself.
    bytes: usize,
    /// How long the body is, if it says.
    length: Option<usize>,
}

/// The head of an answer, once all of it is here.
fn parse(answer: &[u8]) -> Result<Option<Head>, Error> {
    let mut headers = [httparse::EMPTY_HEADER; 32];
    let mut response = httparse::Response::new(&mut headers);
    let httparse::Status::Complete(bytes) = response.parse(answer).map_err(|_| Error::Malformed)?
    else {
        return Ok(None);
    };
    let mut length = None;
    for header in response.headers.iter() {
        if header.name.eq_ignore_ascii_case("transfer-encoding") {
            // Home Assistant says how long its answers are. Only a proxy would send chunks.
            return Err(Error::Malformed);
        }
        if header.name.eq_ignore_ascii_case("content-length") {
            let value = core::str::from_utf8(header.value).map_err(|_| Error::Malformed)?;
            length = Some(value.trim().parse().map_err(|_| Error::Malformed)?);
        }
    }
    Ok(Some(Head {
        status: response.code.ok_or(Error::Malformed)?,
        bytes,
        length,
    }))
}
