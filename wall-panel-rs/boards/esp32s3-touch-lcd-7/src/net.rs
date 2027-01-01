//! The network task: makes the requests the panel asks for, one at a time, on a connection that
//! stays open. Dropping a request closes it, as Home Assistant may still be holding a poll.
//!
//! What the panel tells of itself after each page has a [connection of its own](Lane::Reports), which
//! stays open too. Else each page would end the poll and then connect twice, and that work at the same
//! time as the drawing keeps the screen's rows waiting for memory.
use alloc::boxed::Box;
use alloc::format;
use alloc::string::String;
use alloc::vec::Vec;

use core::future::pending;

use embassy_futures::select::{Either, Either3, select, select3};
use embassy_net::Stack;
use embassy_net::dns::DnsQueryType;
use embassy_net::tcp::TcpSocket;
use embassy_sync::blocking_mutex::Mutex;
use embassy_sync::blocking_mutex::raw::CriticalSectionRawMutex;
use embassy_sync::channel::Channel;
use embassy_sync::signal::Signal;
use embassy_time::{Duration, Instant, Timer, with_timeout};
use embedded_io_async::{Read, Write};
use portable_atomic::{AtomicBool, Ordering::Relaxed};
use terrazzo_wall_client::{Method, Request};
use terrazzo_wall_frames::Frame;
use terrazzo_wall_home::{Access, Answer, DEMO, DEMO_GUEST, Error, Home, Server, SignedIn};
use terrazzo_wall_remote::Connection;
use terrazzo_wall_sample::{self as sample, Sample};

use crate::log;
use crate::remote;
use crate::tls::Tls;
use crate::wifi;

/// Whether the panel shows the public demo.
const HAS_DEMO: bool = option_env!("PANEL_DEMO").is_some();
/// Whether there is somebody's Home Assistant behind this panel.
const HAS_HOME: bool = option_env!("HA_URL").is_some() && !HAS_DEMO;
/// Whether the devices of that Home Assistant are made up, as whoever built this says.
const IS_MADE_UP: bool = option_env!("HA_IS_MADE_UP").is_some();
/// Whether the panel can be tapped from afar. Never with a real home behind it, whose lights and
/// locks a tap would switch. The demo refuses every tap itself.
pub(crate) const HAS_TAPS: bool = !HAS_HOME || IS_MADE_UP;
/// Where the values come from.
pub(crate) const SOURCE: &str = if HAS_DEMO {
    "demo"
} else if HAS_HOME && IS_MADE_UP {
    "made-up-home-assistant"
} else if HAS_HOME {
    "home-assistant"
} else {
    "sample"
};

/// Which home it is: another one's pages aren't shown after a restart.
pub(crate) const WHERE: &str = match (option_env!("HA_URL"), HAS_DEMO) {
    (_, true) => "demo",
    (Some(url), false) => url,
    (None, false) => "sample",
};

/// Whether the made-up home lets the panel join Wi-Fi before there is anything to draw, to tell
/// whether drawing gets in the way of joining.
const WAITS: bool = option_env!("PANEL_WAITS_FOR_WIFI").is_some();
const WAIT: Duration = Duration::from_secs(10);

/// How long each step of connecting may take. Without help from the chip, checking a certificate
/// takes seconds.
const LOOKUP: Duration = Duration::from_secs(10);
const CONNECT: Duration = Duration::from_secs(10);
const SECURE: Duration = Duration::from_secs(30);
const SIGN_IN: Duration = Duration::from_secs(30);
/// After this long without a request, the server may have closed the connection. A tap isn't posted
/// on it then: if there is no answer, nobody knows whether it was done.
const IDLE: Duration = Duration::from_secs(10);
/// How long a frame may take: the next poll waits for it.
const POST: Duration = Duration::from_secs(15);
/// What may be on its way in, and out.
pub(crate) const INCOMING: usize = 4096;
pub(crate) const OUTGOING: usize = 1024;
/// The last step of connecting.
const CONNECTED: &str = "connected";
/// An answer goes to PSRAM from this size on: see `memory.rs`.
const ROOM: usize = 16 * 1024;

/// What the panel hears from the network.
pub(crate) enum News {
    /// Something to say on the screen. Empty: all is well.
    Say(String),
    /// A request's answer, or why there is none.
    Answer(Request, Result<Answer, String>),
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

/// A report to make beside the poll, while [`takes_reports`]. The panel sends one, and waits for its
/// news.
pub(crate) static REPORTS: Channel<CriticalSectionRawMutex, Request, 1> = Channel::new();
static TAKES_REPORTS: AtomicBool = AtomicBool::new(false);

/// Whether there is a connection for [`REPORTS`].
pub(crate) fn takes_reports() -> bool {
    TAKES_REPORTS.load(Relaxed)
}

/// What is on the glass, to post where somebody watches it, and where that is. The panel sends one, and
/// waits for what [`POSTED`] says.
pub(crate) static FRAMES: Channel<CriticalSectionRawMutex, (String, Frame), 1> = Channel::new();
/// The status and body of the answer to it. 0: there was none.
pub(crate) static POSTED: Signal<CriticalSectionRawMutex, (u16, Vec<u8>)> = Signal::new();

static CONNECTION: Mutex<CriticalSectionRawMutex, Option<Connection>> = Mutex::new(None);

/// How the panel gets on with Home Assistant, if there is one.
pub(crate) fn connection() -> Option<Connection> {
    CONNECTION.lock(|kept| kept.clone())
}

fn note(change: impl FnOnce(&mut Connection)) {
    CONNECTION.lock(|kept| change(kept.get_or_insert_default()));
}

/// Where the build has the panel find Home Assistant. `None`: nowhere, and the home is made up.
pub(crate) fn home() -> Option<Result<Home, &'static str>> {
    let (url, access) = if HAS_DEMO {
        (DEMO, Some(Access::Guest(DEMO_GUEST)))
    } else {
        (
            option_env!("HA_URL")?,
            option_env!("HA_TOKEN").map(Access::Token),
        )
    };
    let home = Server::parse(url).zip(access);
    Some(
        home.map(|(server, access)| Home::new(server, access))
            .ok_or("built without a good HA_URL and an HA_TOKEN"),
    )
}

/// One of the connections.
#[derive(Clone, Copy, PartialEq, Eq)]
pub(crate) enum Lane {
    /// For all there is to ask.
    Main,
    /// For [`REPORTS`], so that the poll on the main one needn't give way.
    Reports,
}

impl Lane {
    async fn next(self) -> Request {
        match self {
            Self::Main => {
                let request = REQUESTS.receive().await;
                GIVE_UP.reset();
                request
            }
            Self::Reports => REPORTS.receive().await,
        }
    }

    async fn given_up(self) {
        match self {
            Self::Main => GIVE_UP.wait().await,
            Self::Reports => pending().await,
        }
    }

    async fn frame(self) -> (String, Frame) {
        match self {
            Self::Main => FRAMES.receive().await,
            Self::Reports => pending().await,
        }
    }

    /// Changes what the status says of the main one.
    fn note(self, change: impl FnOnce(&mut Connection)) {
        if self == Self::Main {
            note(change);
        }
    }

    fn step(self, step: &'static str) {
        self.note(|c| c.step = step);
    }

    /// Where it failed, if the main one is at `step`.
    fn failed_at(self, step: &'static str) -> &'static str {
        match self {
            Self::Main => step,
            Self::Reports => CONNECTED,
        }
    }
}

/// Makes reports on a connection of their own for as long as the panel runs. Only where that costs
/// little: another one with TLS would take tens of KB of the memory that the radio needs, and a guest
/// would have to sign in twice.
pub(crate) async fn run_reports(stack: Stack<'static>, home: Option<Home>) -> ! {
    let Some(home) = home.filter(|home| !home.server().is_tls && !home.is_guest()) else {
        loop {
            pending::<()>().await;
        }
    };
    let (incoming, outgoing) = (remote::buffer(INCOMING), remote::buffer(OUTGOING));
    TAKES_REPORTS.store(true, Relaxed);
    run(Lane::Reports, stack, home, incoming, outgoing).await
}

/// Why a step of a request didn't end well.
enum End {
    /// The panel has something better to do.
    GivenUp,
    TimedOut(Duration),
    Failed(Error),
}

async fn within<T>(
    lane: Lane,
    limit: Duration,
    step: impl Future<Output = Result<T, Error>>,
) -> Result<T, End> {
    match select(with_timeout(limit, step), lane.given_up()).await {
        Either::First(Ok(done)) => done.map_err(End::Failed),
        Either::First(Err(_)) => Err(End::TimedOut(limit)),
        Either::Second(()) => Err(End::GivenUp),
    }
}

/// Makes requests for as long as the panel runs.
pub(crate) async fn run(
    lane: Lane,
    stack: Stack<'static>,
    mut home: Home,
    incoming: &mut [u8],
    outgoing: &mut [u8],
) -> ! {
    let server = *home.server();
    let mut tls = server.is_tls.then(|| Tls::new(server.host));
    let mut again = None;
    loop {
        let request = match again.take() {
            Some(request) => request,
            None => lane.next().await,
        };
        if let Some(rest) = home.rest(Instant::now().as_millis()) {
            NEWS.send(News::Answer(request, Ok(rest))).await;
            continue;
        }
        let mut socket = TcpSocket::new(stack, &mut *incoming, &mut *outgoing);
        again = match open(lane, stack, &server, &mut socket).await {
            Err(end) => fail(lane, request, end).await,
            Ok(()) => match &mut tls {
                None => {
                    count(None);
                    serve(lane, &mut socket, &mut home, request).await
                }
                Some(tls) => {
                    lane.step("TLS");
                    let began = Instant::now();
                    match within(lane, SECURE, tls.open(&mut socket)).await {
                        Err(end) => fail(lane, request, end).await,
                        Ok(mut stream) => {
                            count(Some(ms(began)));
                            serve(lane, &mut stream, &mut home, request).await
                        }
                    }
                }
            },
        };
        // Tells Home Assistant.
        socket.abort();
        let _ = with_timeout(Duration::from_millis(100), socket.flush()).await;
    }
}

/// Finds Home Assistant and connects to it.
async fn open(
    lane: Lane,
    stack: Stack<'static>,
    server: &Server,
    socket: &mut TcpSocket<'_>,
) -> Result<(), End> {
    let broken = |why| Error::Broken(why);
    lane.step("name lookup");
    let began = Instant::now();
    let address = within(lane, LOOKUP, async {
        let found = stack.dns_query(server.host, DnsQueryType::A).await;
        let found = found.map_err(|error| broken(format!("{error:?}")))?;
        let address = found.first().copied();
        address.ok_or_else(|| broken("the name has no address".into()))
    });
    let address = address.await?;
    lane.note(|c| c.name_ms = Some(ms(began)));
    lane.step("connecting");
    let began = Instant::now();
    within(lane, CONNECT, async {
        let connected = socket.connect((address, server.port)).await;
        connected.map_err(|error| broken(format!("{error:?}")))
    })
    .await?;
    // A request is written at once, and shouldn't wait for word of the one before.
    socket.set_nagle_enabled(false);
    lane.note(|c| c.connect_ms = Some(ms(began)));
    Ok(())
}

/// Makes requests on one connection for as long as it lasts. Returns one that it turned out too old
/// for.
async fn serve<S: Read + Write>(
    lane: Lane,
    stream: &mut S,
    home: &mut Home,
    mut request: Request,
) -> Option<Request> {
    let mut is_fresh = true;
    loop {
        if let Some(rest) = home.rest(Instant::now().as_millis()) {
            NEWS.send(News::Answer(request, Ok(rest))).await;
        } else {
            let answer = match ask(lane, stream, home, &request).await {
                Ok(answer) => answer,
                Err(End::Failed(Error::Closed | Error::Broken(_)))
                    if !is_fresh && (request.method == Method::Get || request.is_report()) =>
                {
                    return Some(request);
                }
                Err(end) => return fail(lane, request, end).await,
            };
            let keeps = answer.keeps;
            NEWS.send(News::Answer(request, Ok(answer))).await;
            if !keeps {
                return None;
            }
        }
        is_fresh = false;
        let mut idle = Instant::now();
        request = loop {
            match select(lane.next(), lane.frame()).await {
                Either::First(request) => break request,
                Either::Second((path, frame)) => {
                    if !post(stream, home, &path, &frame).await {
                        return None;
                    }
                    idle = Instant::now();
                }
            }
        };
        // A report may come twice.
        if request.method == Method::Post && !request.is_report() && idle.elapsed() > IDLE {
            return Some(request);
        }
    }
}

/// Posts what is on the glass. False if the connection is of no more use.
async fn post<S: Read + Write>(stream: &mut S, home: &mut Home, path: &str, frame: &Frame) -> bool {
    let body = frame.body();
    let now = Instant::now().as_millis();
    let answer = with_timeout(POST, home.post_bytes(stream, path, &body, now)).await;
    let (status, body, keeps) = match answer {
        Ok(Ok(answer)) => (answer.status, answer.body, answer.keeps),
        _ => (0, Vec::new(), false),
    };
    POSTED.signal((status, body));
    keeps
}

/// Makes one request, and signs in before it if that is needed.
async fn ask<S: Read + Write>(
    lane: Lane,
    stream: &mut S,
    home: &mut Home,
    request: &Request,
) -> Result<Answer, End> {
    let began = Instant::now();
    if home.needs_sign_in(began.as_millis()) {
        lane.step("signing in");
        let how = within(lane, SIGN_IN, home.sign_in(stream, began.as_millis())).await?;
        let took = ms(began);
        lane.note(|c| c.sign_in_ms = Some(took));
        match how {
            SignedIn::Anew => log!("home: signed in, in {took} ms"),
            SignedIn::Renewed => log!("home: got the next token, in {took} ms"),
        }
    }
    lane.step(CONNECTED);
    let began = Instant::now();
    let limit = Duration::from_millis(request.timeout_ms.into());
    let answer = within(lane, limit, home.ask(stream, request, began.as_millis())).await?;
    let (status, bytes) = (answer.status, answer.body.len());
    let is_first = connection().is_some_and(|c| c.polls == 0);
    // Not every poll: they would be all there is in the log.
    if !request.is_poll() || is_first || status != 200 {
        let (what, took) = (request.what(), ms(began));
        log!("home: {what}: {status}, {bytes} bytes in {took} ms");
    }
    note(|c| {
        c.answers = c.answers.saturating_add(1);
        c.polls = c.polls.saturating_add(request.is_poll().into());
        c.answered_at_ms = Instant::now().as_millis();
        if status == 200 {
            c.failures_in_a_row = 0;
        }
    });
    Ok(answer)
}

/// Tells the panel why there is no answer.
async fn fail(lane: Lane, request: Request, end: End) -> Option<Request> {
    let is_silent = matches!(end, End::TimedOut(_));
    let why = match end {
        End::GivenUp => {
            NEWS.send(News::GivenUp).await;
            return None;
        }
        End::TimedOut(limit) => format!("no answer in {} s", limit.as_secs()),
        End::Failed(error) => format!("{error}"),
    };
    let mut step = "";
    let mut failures: u32 = 0;
    note(|c| {
        c.failures = c.failures.saturating_add(1);
        c.failures_in_a_row = c.failures_in_a_row.saturating_add(1);
        (step, failures) = (lane.failed_at(c.step), c.failures_in_a_row);
    });
    let what = request.what();
    let why = match step {
        CONNECTED => format!("{what}: {why}"),
        step => format!("{step}: {why}"),
    };
    if failures.is_power_of_two() {
        log!("home: {why} ({failures} in a row)");
        // Less and less often: it may be Home Assistant that is away.
        if is_silent && failures > 1 {
            wifi::rejoin();
        }
    }
    note(|c| c.last_error.clone_from(&why));
    NEWS.send(News::Answer(request, Err(why))).await;
    None
}

/// Notes a new connection, and prints the first few and some of the others.
fn count(tls_ms: Option<u32>) {
    let mut told = Connection::default();
    note(|c| {
        c.connections = c.connections.saturating_add(1);
        c.tls_ms = tls_ms;
        told = c.clone();
    });
    if told.connections <= 3 || told.connections.is_power_of_two() {
        log!(
            "home: connection {}: name in {} ms, TCP in {} ms, TLS in {} ms",
            told.connections,
            told.name_ms.unwrap_or_default(),
            told.connect_ms.unwrap_or_default(),
            tls_ms.unwrap_or_default(),
        );
    }
}

fn ms(since: Instant) -> u32 {
    u32::try_from(since.elapsed().as_millis()).unwrap_or(u32::MAX)
}

/// Answers requests from the made-up home, for a panel with no Home Assistant.
pub(crate) async fn run_sample(stack: Option<Stack<'static>>) -> ! {
    if WAITS && let Some(stack) = stack {
        let _ = with_timeout(WAIT, stack.wait_config_up()).await;
    }
    let mut home = Sample::new();
    TAKES_REPORTS.store(true, Relaxed);
    loop {
        let request = match select(Lane::Main.next(), Lane::Reports.next()).await {
            Either::First(request) | Either::Second(request) => request,
        };
        NEWS.send(sample_news(&mut home, request).await).await;
    }
}

async fn sample_news(home: &mut Sample, request: Request) -> News {
    loop {
        match home.answer(Instant::now().as_millis(), &request) {
            sample::Answer::Now(status, answer) => {
                let mut body = Vec::new();
                if body.try_reserve_exact(answer.len().max(ROOM)).is_err() {
                    return News::Answer(request, Err(format!("{}", Error::TooLarge)));
                }
                body.extend_from_slice(&answer);
                let keeps = true;
                let answer = Answer {
                    status,
                    body,
                    keeps,
                };
                return News::Answer(request, Ok(answer));
            }
            sample::Answer::At { ms } => {
                let until = Timer::at(Instant::from_millis(ms));
                // A report comes beside it, and is answered at once.
                match select3(until, GIVE_UP.wait(), REPORTS.receive()).await {
                    Either3::First(()) => {}
                    Either3::Second(()) => return News::GivenUp,
                    Either3::Third(report) => {
                        let news = Box::pin(sample_news(home, report)).await;
                        NEWS.send(news).await;
                    }
                }
            }
        }
    }
}
