//! The network task: makes the requests the panel asks for, one at a time.
use alloc::string::{String, ToString};

use embassy_futures::select::{Either, select};
use embassy_net::Stack;
use embassy_net::dns::DnsQueryType;
use embassy_net::tcp::TcpSocket;
use embassy_sync::blocking_mutex::raw::CriticalSectionRawMutex;
use embassy_sync::channel::Channel;
use embassy_sync::signal::Signal;
use embassy_time::{Duration, with_timeout};
use terrazzo_wall_client::Request;

use crate::http::{self, Body, Error, Server};

/// What the panel hears from the network.
pub(crate) enum News {
    /// Something to say on the screen. Empty: all is well.
    Say(String),
    /// A request's answer, or why there is none.
    Answer(Request, Result<(u16, Body), Error>),
    /// A request was given up, as [`GIVE_UP`] asked.
    GivenUp,
}

/// The request to make next. The panel sends one, and waits for its news.
pub(crate) static REQUESTS: Channel<CriticalSectionRawMutex, Request, 1> = Channel::new();
/// What came of it.
pub(crate) static NEWS: Channel<CriticalSectionRawMutex, News, 2> = Channel::new();
/// Asks to give up the request being made. One that comes too late or too early does nothing, so
/// the panel asks until it hears.
pub(crate) static GIVE_UP: Signal<CriticalSectionRawMutex, ()> = Signal::new();

/// Makes requests for as long as the panel runs.
pub(crate) async fn run(stack: Stack<'static>, server: Server, token: &'static str) -> ! {
    loop {
        let request = REQUESTS.receive().await;
        GIVE_UP.reset();
        let (mut incoming, mut outgoing) = ([0; 4096], [0; 1024]);
        let mut socket = TcpSocket::new(stack, &mut incoming, &mut outgoing);
        let timeout = Duration::from_millis(request.timeout_ms.into());
        let asked = with_timeout(timeout, ask(stack, &mut socket, &server, token, &request));
        let news = match select(asked, GIVE_UP.wait()).await {
            Either::First(answer) => {
                let answer = answer.unwrap_or(Err(Error::Broken));
                if let Err(error) = &answer {
                    defmt::warn!("{=str}", error.to_string().as_str());
                }
                News::Answer(request, answer)
            }
            Either::Second(()) => News::GivenUp,
        };
        // Tells Home Assistant, which may still be holding a poll.
        socket.abort();
        let _ = with_timeout(Duration::from_millis(100), socket.flush()).await;
        drop(socket);
        NEWS.send(news).await;
    }
}

async fn ask(
    stack: Stack<'static>,
    socket: &mut TcpSocket<'_>,
    server: &Server,
    token: &str,
    request: &Request,
) -> Result<(u16, Body), Error> {
    let addresses = stack
        .dns_query(server.host, DnsQueryType::A)
        .await
        .map_err(|_| Error::Broken)?;
    let address = *addresses.first().ok_or(Error::Broken)?;
    socket
        .connect((address, server.port))
        .await
        .map_err(|_| Error::Broken)?;
    http::exchange(socket, server, token, request).await
}
