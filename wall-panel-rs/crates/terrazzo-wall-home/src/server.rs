//! Where Home Assistant is.

/// Its address, taken apart.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Server {
    /// Its name or address.
    pub host: &'static str,
    /// The TCP port.
    pub port: u16,
    /// Whether the connection has to be over TLS.
    pub is_tls: bool,
    /// The name with its port, as the `Host` header has it.
    pub(crate) authority: &'static str,
    /// What goes before each path.
    pub(crate) prefix: &'static str,
}

impl Server {
    /// From `http[s]://<host>[:<port>][/<prefix>]`. `None` for anything else.
    pub fn parse(url: &'static str) -> Option<Self> {
        let (scheme, rest) = url.split_once("://")?;
        let (is_tls, port) = match scheme {
            "http" => (false, 80),
            "https" => (true, 443),
            _ => return None,
        };
        let rest = rest.trim_end_matches('/');
        let slash = rest.find('/').unwrap_or(rest.len());
        let (authority, prefix) = rest.split_at_checked(slash)?;
        let (host, port) = match authority.split_once(':') {
            Some((host, port)) => (host, port.parse().ok()?),
            None => (authority, port),
        };
        (!host.is_empty()).then_some(Self {
            host,
            port,
            is_tls,
            authority,
            prefix,
        })
    }
}
