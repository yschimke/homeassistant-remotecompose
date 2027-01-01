//! One HTTP/1.1 request, on a connection that may have had some before.
use alloc::format;
use alloc::string::String;
use alloc::vec::Vec;

use embedded_io_async::{Read, Write};

use crate::{Error, Server};

/// The largest body to take: a screen with a design or two that bring their photos.
const BODY_BYTES: usize = 512 * 1024;
/// The most an answer's status line and headers may take.
const HEAD_BYTES: usize = 4 * 1024;
/// What is set aside for an answer at first. A host with two kinds of memory can tell from the size
/// that it belongs in the slower one.
const ROOM: usize = 16 * 1024;

pub(crate) struct Answer {
    pub(crate) status: u16,
    pub(crate) body: Vec<u8>,
    pub(crate) keeps: bool,
    pub(crate) retry_after_s: Option<u32>,
}

/// Sends a request, a POST if it has a kind of body and a body, and reads the answer.
pub(crate) async fn exchange<S: Read + Write>(
    stream: &mut S,
    server: &Server,
    path: &str,
    token: Option<&str>,
    post: Option<(&str, &[u8])>,
) -> Result<Answer, Error> {
    send(stream, server, path, token, post)
        .await
        .map_err(|error| Error::Broken(format!("{error:?}")))?;

    let mut answer = Vec::new();
    answer
        .try_reserve_exact(ROOM)
        .map_err(|_| Error::TooLarge)?;
    let head = loop {
        if let Some(head) = parse(&answer)? {
            break head;
        }
        if answer.len() >= HEAD_BYTES {
            return Err(Error::TooLarge);
        }
        if read(stream, &mut answer, HEAD_BYTES).await? == 0 {
            return Err(if answer.is_empty() {
                Error::Closed
            } else {
                ended_early()
            });
        }
    };
    answer.drain(..head.bytes);
    match head.length {
        Some(length) if length > BODY_BYTES => return Err(Error::TooLarge),
        Some(length) => {
            let missing = length.saturating_sub(answer.len());
            answer
                .try_reserve_exact(missing)
                .map_err(|_| Error::TooLarge)?;
            answer.truncate(length);
            while answer.len() < length {
                if read(stream, &mut answer, length).await? == 0 {
                    return Err(ended_early());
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
    Ok(Answer {
        status: head.status,
        body: answer,
        keeps: head.keeps && head.length.is_some(),
        retry_after_s: head.retry_after_s,
    })
}

fn ended_early() -> Error {
    Error::Broken("it ended in the middle of an answer".into())
}

/// All of it at once, so that TLS makes one record of it.
async fn send<S: Write>(
    stream: &mut S,
    server: &Server,
    path: &str,
    token: Option<&str>,
    post: Option<(&str, &[u8])>,
) -> Result<(), S::Error> {
    let method = if post.is_some() { "POST" } else { "GET" };
    let mut whole = String::from(method);
    for part in [
        " ",
        server.prefix,
        path,
        " HTTP/1.1\r\nHost: ",
        server.authority,
        "\r\n",
    ] {
        whole.push_str(part);
    }
    if let Some(token) = token {
        whole.push_str("Authorization: Bearer ");
        whole.push_str(token);
        whole.push_str("\r\n");
    }
    if let Some((kind, body)) = post {
        let length = body.len();
        whole.push_str(&format!(
            "Content-Type: {kind}\r\nContent-Length: {length}\r\n"
        ));
    }
    whole.push_str("\r\n");
    let mut whole = whole.into_bytes();
    let body = post.map_or(&[][..], |(_, body)| body);
    if whole.try_reserve_exact(body.len()).is_ok() {
        whole.extend_from_slice(body);
        stream.write_all(&whole).await?;
    } else {
        stream.write_all(&whole).await?;
        stream.write_all(body).await?;
    }
    stream.flush().await
}

/// Reads once, up to `limit` bytes in all, and says how many came.
async fn read<S: Read>(stream: &mut S, into: &mut Vec<u8>, limit: usize) -> Result<usize, Error> {
    let mut chunk = [0; 1024];
    let room = limit.saturating_sub(into.len()).min(chunk.len());
    let chunk = chunk.get_mut(..room).unwrap_or_default();
    let count = stream
        .read(chunk)
        .await
        .map_err(|error| Error::Broken(format!("{error:?}")))?;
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
    /// Whether the connection stays open.
    keeps: bool,
    retry_after_s: Option<u32>,
}

/// The head of an answer, once all of it is here.
fn parse(answer: &[u8]) -> Result<Option<Head>, Error> {
    let mut headers = [httparse::EMPTY_HEADER; 32];
    let mut response = httparse::Response::new(&mut headers);
    let httparse::Status::Complete(bytes) = response.parse(answer).map_err(|_| Error::Malformed)?
    else {
        return Ok(None);
    };
    let mut head = Head {
        status: response.code.ok_or(Error::Malformed)?,
        bytes,
        length: None,
        keeps: response.version == Some(1),
        retry_after_s: None,
    };
    for header in response.headers.iter() {
        let is = |name| header.name.eq_ignore_ascii_case(name);
        let value = core::str::from_utf8(header.value).unwrap_or_default();
        if is("transfer-encoding") {
            // Home Assistant says how long its answers are. Only a proxy would send chunks.
            return Err(Error::Malformed);
        } else if is("content-length") {
            head.length = Some(value.trim().parse().map_err(|_| Error::Malformed)?);
        } else if is("connection") {
            head.keeps &= !value.trim().eq_ignore_ascii_case("close");
        } else if is("retry-after") {
            head.retry_after_s = value.trim().parse().ok();
        }
    }
    Ok(Some(head))
}
