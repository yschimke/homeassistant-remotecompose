//! The network task: makes the requests the panel asks for, one at a time.
use alloc::string::{String, ToString};

use embassy_futures::select::{Either, select};
use embassy_net::Stack;
use embassy_net::dns::DnsQueryType;
use embassy_net::tcp::TcpSocket;
use embassy_sync::blocking_mutex::raw::CriticalSectionRawMutex;
use embassy_sync::channel::Channel;
use embassy_sync::signal::Signal;
use embassy_time::{Duration, Instant, Timer, with_timeout};
use esp_alloc::ExternalMemory;
use terrazzo_wall_client::Request;
use terrazzo_wall_sample::{Answer, Sample};

use crate::http::{self, Body, Error, Server};

/// Whether there is a Home Assistant behind this panel, or only the sample.
const HAS_HOME: bool = option_env!("HA_URL").is_some();
/// Whether the panel can be tapped from afar. Never with a real home behind it, whose lights and
/// locks a tap would switch.
pub(crate) const HAS_TAPS: bool = !HAS_HOME;
/// Where the values come from.
pub(crate) const SOURCE: &str = if HAS_HOME { "home-assistant" } else { "sample" };

/// Whether the made-up home lets the panel join Wi-Fi before there is anything to draw, to tell
/// whether drawing gets in the way of joining.
const WAITS: bool = option_env!("PANEL_WAITS_FOR_WIFI").is_some();
const WAIT: Duration = Duration::from_secs(10);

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

/// Answers requests from the made-up home, for a panel with no Home Assistant.
pub(crate) async fn run_sample(stack: Option<Stack<'static>>) -> ! {
    if WAITS && let Some(stack) = stack {
        let _ = with_timeout(WAIT, stack.wait_config_up()).await;
    }
    let mut home = Sample::new();
    loop {
        let request = REQUESTS.receive().await;
        GIVE_UP.reset();
        let news = loop {
            match home.answer(Instant::now().as_millis(), &request) {
                Answer::Now(status, answer) => {
                    let mut body = Body::new_in(ExternalMemory);
                    if body.try_reserve_exact(answer.len()).is_err() {
                        break News::Answer(request, Err(Error::TooLarge));
                    }
                    body.extend_from_slice(&answer);
                    break News::Answer(request, Ok((status, body)));
                }
                Answer::At { ms } => {
                    let until = Timer::at(Instant::from_millis(ms));
                    if let Either::Second(()) = select(until, GIVE_UP.wait()).await {
                        break News::GivenUp;
                    }
                }
            }
        };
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
