//! The panel's own HTTP server, on port 8080: `terrazzo-wall-remote` has what it takes. One request
//! at a time, each on a connection of its own. It runs on the first core, so neither a slow caller
//! nor a bad one holds up drawing.
use alloc::string::String;
use core::cell::RefCell;

use allocator_api2::vec::Vec;
use embassy_net::Stack;
use embassy_net::tcp::TcpSocket;
use embassy_sync::blocking_mutex::Mutex;
use embassy_sync::blocking_mutex::raw::CriticalSectionRawMutex;
use embassy_sync::channel::Channel;
use embassy_time::{Duration, Instant, Timer, with_timeout};
use embedded_io_async::{Read, Write};
use esp_alloc::{ExternalMemory, HEAP, InternalMemory, MemoryCapability};
use esp32s3_touch_lcd_7::panel::{HEIGHT, WIDTH};
use portable_atomic::{AtomicBool, AtomicU32, Ordering};
use terrazzo_wall_remote::{
    Call, CardError, HEAD_BYTES, Key, Memory, Refusal, Status, Update, bmp, head, read,
};
use terrazzo_wall_slots::Fault;
use terrazzo_wall_slots::record::Mode;

use crate::life::{self, Life};
use crate::stage::Stage;
use crate::{net, wifi};

const PORT: u16 = 8080;
/// How long a caller may keep quiet.
const QUIET: Duration = Duration::from_secs(10);
/// Rows of a snapshot that are copied at a time.
pub(crate) const ROWS: usize = 16;
/// What this firmware calls itself in its app description.
const NAME: &str = env!("CARGO_PKG_NAME");
const _: () = assert!(
    NAME.len() < 32,
    "the app description cuts it, so no update would match"
);

/// Something for the panel task to do, between two frames.
pub(crate) enum Ask {
    Page {
        forward: bool,
    },
    Dashboard(String),
    Tap {
        x: u16,
        y: u16,
    },
    /// Copy [`ROWS`] rows of the frame on the glass, from this one on.
    Rows(usize),
    /// Answer, and then allocate nothing until [`IS_PROBED`].
    Rest,
}

/// What came of it.
pub(crate) enum Done {
    Yes,
    No,
    /// The rows, and the number of the frame they are from.
    Rows(Vec<u16, ExternalMemory>, u32),
}

/// Each with a number, to tell an answer that comes too late from the next one.
pub(crate) static ASKS: Channel<CriticalSectionRawMutex, (u32, Ask), 1> = Channel::new();
pub(crate) static DONE: Channel<CriticalSectionRawMutex, (u32, Done), 1> = Channel::new();
static ASKED: AtomicU32 = AtomicU32::new(0);
/// The largest free pieces of memory have been found.
static IS_PROBED: AtomicBool = AtomicBool::new(true);
/// Many times what finding them takes.
const PROBE: Duration = Duration::from_millis(20);

/// What the panel task shows.
#[derive(Clone, Default)]
pub(crate) struct Shown {
    pub(crate) dashboard: String,
    pub(crate) screen: String,
    pub(crate) position: [usize; 2],
    pub(crate) errors: alloc::vec::Vec<CardError>,
    pub(crate) line: String,
    pub(crate) frames: u32,
    pub(crate) last_draw_ms: u32,
    pub(crate) slowest_draw_ms: u32,
}

static SHOWN: Mutex<CriticalSectionRawMutex, RefCell<Option<Shown>>> =
    Mutex::new(RefCell::new(None));
static IS_TORN: AtomicBool = AtomicBool::new(false);

pub(crate) fn show(shown: Shown) {
    // The old one is dropped outside of the lock.
    let _old = SHOWN.lock(|cell| cell.replace(Some(shown)));
}

fn shown() -> Shown {
    SHOWN.lock(|cell| cell.borrow().clone()).unwrap_or_default()
}

/// Serves for as long as the panel runs.
#[embassy_executor::task]
pub(crate) async fn serve(stack: Stack<'static>, key: Key, mut life: Life) {
    let (mut incoming, mut outgoing) = ([0; 4096], [0; 4096]);
    loop {
        let mut socket = TcpSocket::new(stack, &mut incoming, &mut outgoing);
        if socket.accept(PORT).await.is_err() {
            Timer::after_millis(100).await;
            continue;
        }
        socket.set_timeout(Some(QUIET));
        let next = answer(&mut socket, key, &mut life).await;
        socket.close();
        let _ = with_timeout(Duration::from_secs(2), socket.flush()).await;
        socket.abort();
        let _ = with_timeout(Duration::from_millis(100), socket.flush()).await;
        if let Ok(Some(mode)) = next {
            life::restart(mode);
        }
    }
}

/// The caller is gone, or took too long.
struct Gone;

/// Answers a request, and says whether to restart then.
async fn answer(
    socket: &mut TcpSocket<'_>,
    key: Key,
    life: &mut Life,
) -> Result<Option<Mode>, Gone> {
    let mut buffer = [0; HEAD_BYTES];
    let asked = with_timeout(QUIET, ask(socket, key, &mut buffer)).await;
    let (call, body) = match asked.map_err(|_| Gone)?? {
        Ok(asked) => asked,
        Err(refusal) => {
            send(socket, refusal.status(), "text/plain", b"").await?;
            return Ok(None);
        }
    };
    let mut next = None;
    match call {
        Call::Status => {
            let largest = probe(life.start.mode).await;
            let json = status(life, largest).to_json();
            send(socket, "200 OK", JSON, json.as_bytes()).await?;
        }
        Call::Restart { safe } => {
            next = Some(if safe { Mode::Safe } else { Mode::Normal });
            say(socket, "200 OK", true, "restarting").await?;
        }
        Call::Update {
            length,
            sha256,
            rehearse,
        } => {
            let update = install(socket, life, length, sha256, rehearse, body).await?;
            match update {
                Ok(()) if rehearse => say(socket, "200 OK", true, "it would install").await?,
                Ok(()) => {
                    next = Some(Mode::Normal);
                    say(socket, "200 OK", true, "installed, restarting into it").await?;
                }
                Err(reason) => say(socket, "409 Conflict", false, reason).await?,
            }
        }
        _ if life.start.mode == Mode::Safe => {
            say(socket, "409 Conflict", false, "the panel is in safe mode").await?;
        }
        Call::Snapshot => snapshot(socket).await?,
        Call::Page { forward } => pass_on(socket, Ask::Page { forward }).await?,
        Call::Dashboard(path) => pass_on(socket, Ask::Dashboard(path)).await?,
        Call::Tap { x, y } => pass_on(socket, Ask::Tap { x, y }).await?,
    }
    // The caller has its answer, so the next build can come the same way.
    if life.start.mode == Mode::Normal && shown().frames > 0 {
        life.confirm();
    }
    Ok(next)
}

/// Reads a request's head. With it comes what has already been read of the body.
async fn ask<'a>(
    socket: &mut TcpSocket<'_>,
    key: Key,
    buffer: &'a mut [u8; HEAD_BYTES],
) -> Result<Result<(Call, &'a [u8]), Refusal>, Gone> {
    let mut count: usize = 0;
    let (call, bytes) = loop {
        match read(buffer.get(..count).unwrap_or_default(), key, net::HAS_TAPS) {
            Ok(None) => {}
            Ok(Some(asked)) => break asked,
            Err(refusal) => return Ok(Err(refusal)),
        }
        let room = buffer.get_mut(count..).unwrap_or_default();
        match Read::read(socket, room).await {
            Ok(more) if more > 0 => count = count.saturating_add(more),
            _ => return Err(Gone),
        }
    };
    Ok(Ok((call, buffer.get(bytes..count).unwrap_or_default())))
}

const JSON: &str = "application/json";

async fn send(
    socket: &mut TcpSocket<'_>,
    status: &str,
    kind: &str,
    body: &[u8],
) -> Result<(), Gone> {
    let head = head(status, kind, body.len());
    write(socket, head.as_bytes()).await?;
    write(socket, body).await?;
    socket.flush().await.map_err(|_| Gone)
}

async fn say(
    socket: &mut TcpSocket<'_>,
    status: &str,
    ok: bool,
    message: &str,
) -> Result<(), Gone> {
    let json = Update { ok, message }.to_json();
    send(socket, status, JSON, json.as_bytes()).await
}

async fn write(socket: &mut TcpSocket<'_>, bytes: &[u8]) -> Result<(), Gone> {
    socket.write_all(bytes).await.map_err(|_| Gone)
}

/// Has the panel task do something. One frame may be drawn first.
async fn have(ask: Ask, timeout: Duration) -> Option<Done> {
    let number = ASKED.load(Ordering::Relaxed).wrapping_add(1);
    ASKED.store(number, Ordering::Relaxed);
    with_timeout(timeout, async {
        ASKS.send((number, ask)).await;
        loop {
            let (of, done) = DONE.receive().await;
            if of == number {
                break done;
            }
        }
    })
    .await
    .ok()
}

/// The largest pieces of internal memory and PSRAM that are free. The heap only tells by handing
/// them out, and meanwhile nothing else may ask it: the panel task rests, and the critical section
/// keeps this core's interrupts and other threads away.
async fn probe(mode: Mode) -> Option<[usize; 2]> {
    if mode == Mode::Normal {
        IS_PROBED.store(false, Ordering::Release);
        have(Ask::Rest, Duration::from_secs(2)).await?;
    }
    let found = critical_section::with(|_| {
        let internal = |size| {
            let mut piece = Vec::<u8, _>::new_in(InternalMemory);
            piece.try_reserve_exact(size).is_ok()
        };
        let psram = |size| {
            let mut piece = Vec::<u8, _>::new_in(ExternalMemory);
            piece.try_reserve_exact(size).is_ok()
        };
        [largest(internal), largest(psram)]
    });
    IS_PROBED.store(true, Ordering::Release);
    Some(found)
}

/// Waits for [`probe`], without another task getting its turn.
pub(crate) fn rest() {
    let began = Instant::now();
    while !IS_PROBED.load(Ordering::Acquire) && began.elapsed() < PROBE {
        core::hint::spin_loop();
    }
}

async fn pass_on(socket: &mut TcpSocket<'_>, ask: Ask) -> Result<(), Gone> {
    match have(ask, QUIET).await {
        Some(Done::Yes) => say(socket, "200 OK", true, "done").await,
        Some(_) => say(socket, "409 Conflict", false, "there is no such place").await,
        None => {
            say(
                socket,
                "503 Service Unavailable",
                false,
                "the screen is busy",
            )
            .await
        }
    }
}

/// Sends the frame on the glass. The panel goes on drawing, so the rows can be from two frames: the
/// status then says so.
async fn snapshot(socket: &mut TcpSocket<'_>) -> Result<(), Gone> {
    let (width, height) = (WIDTH as u16, HEIGHT as u16);
    let length = bmp::length(width, height).unwrap_or_default() as usize;
    let mut first = None;
    let mut is_torn = false;
    for row in (0..HEIGHT).step_by(ROWS) {
        let Some(Done::Rows(rows, frame)) = have(Ask::Rows(row), QUIET).await else {
            // Nothing is promised before the first rows are here.
            if row == 0 {
                say(
                    socket,
                    "503 Service Unavailable",
                    false,
                    "the screen is busy",
                )
                .await?;
            }
            return Err(Gone);
        };
        if row == 0 {
            write(socket, head("200 OK", "image/bmp", length).as_bytes()).await?;
            write(socket, &bmp::header(width, height)).await?;
        }
        is_torn |= *first.get_or_insert(frame) != frame;
        let mut bytes = [0; 1024];
        for pixels in rows.chunks(bytes.len() / 2) {
            for (to, pixel) in bytes.as_chunks_mut::<2>().0.iter_mut().zip(pixels) {
                *to = pixel.to_le_bytes();
            }
            let count = size_of_val(pixels);
            write(socket, bytes.get(..count).unwrap_or_default()).await?;
        }
    }
    IS_TORN.store(is_torn, Ordering::Relaxed);
    socket.flush().await.map_err(|_| Gone)
}

/// Takes an app image into the other slot, and selects it.
async fn install(
    socket: &mut TcpSocket<'_>,
    life: &mut Life,
    length: u32,
    sha256: [u8; 32],
    rehearse: bool,
    begun: &[u8],
) -> Result<Result<(), &'static str>, Gone> {
    if !rehearse && life.start.mode != Mode::Safe {
        return Ok(Err("restart the panel with safe=1 first"));
    }
    let slots = match life.slots {
        Ok(slots) => slots,
        Err(fault) => return Ok(Err(explain(fault))),
    };
    let flash = &mut life.flash;
    let mut update = match slots.update(flash, length, sha256, NAME, rehearse) {
        Ok(update) => update,
        Err(fault) => return Ok(Err(explain(fault))),
    };
    if let Err(fault) = update.write(flash, begun) {
        return Ok(Err(explain(fault)));
    }
    let mut buffer = [0; 2048];
    while update.missing() > 0 {
        let room = buffer.len().min(update.missing() as usize);
        let room = buffer.get_mut(..room).unwrap_or_default();
        let count = match with_timeout(QUIET, Read::read(socket, room)).await {
            Ok(Ok(count)) if count > 0 => count,
            _ => return Err(Gone),
        };
        let bytes = buffer.get(..count).unwrap_or_default();
        if let Err(fault) = update.write(flash, bytes) {
            return Ok(Err(explain(fault)));
        }
    }
    Ok(update.finish(flash).map_err(explain))
}

fn explain(fault: Fault) -> &'static str {
    match fault {
        Fault::NoOtherSlot => "this panel's flash has no second app slot",
        Fault::Lost => "the panel can't tell which slot it runs from",
        Fault::OnTrial => "this build is on trial itself: ask for its status first",
        Fault::WrongSize => "it doesn't fit the slot",
        Fault::NotThisFirmware => "it isn't this firmware for this chip",
        Fault::WrongLength => "it isn't as long as announced",
        Fault::WrongHash => "it doesn't have that hash",
        Fault::Flash(_) => "the flash failed",
    }
}

fn status(life: &Life, largest: Option<[usize; 2]>) -> Status {
    let start = &life.start;
    let shown = shown();
    let names = |steps: [u32; 2]| steps.iter().filter_map(|step| Stage::name(*step)).collect();
    Status {
        mode: match start.mode {
            Mode::Normal => "normal",
            Mode::Safe => "safe",
        },
        version: option_env!("PANEL_VERSION").unwrap_or("unknown"),
        source: net::SOURCE,
        uptime_ms: life.began.elapsed().as_millis(),
        slot: life.slots.ok().map(|slots| slots.running()),
        on_trial: life::is_on_trial(),
        crashes: start.crashes,
        last_stop: start.last.as_ref().map_or("", |l| l.reason()).into(),
        last_steps: start.last.map(|l| names(l.steps)).unwrap_or_default(),
        steps: life::record().map(|r| names(r.steps())).unwrap_or_default(),
        second_core_was_on: life.second_core_was_on,
        memory: Memory {
            internal: HEAP.free_caps(MemoryCapability::Internal.into()),
            internal_largest: largest.map(|[internal, _]| internal),
            psram: HEAP.free_caps(MemoryCapability::External.into()),
            psram_largest: largest.map(|[_, psram]| psram),
        },
        signal: wifi::signal(),
        links_lost: wifi::links_lost(),
        dashboard: shown.dashboard,
        screen: shown.screen,
        position: shown.position,
        errors: shown.errors,
        line: shown.line,
        frames: shown.frames,
        last_draw_ms: shown.last_draw_ms,
        slowest_draw_ms: shown.slowest_draw_ms,
        is_snapshot_torn: IS_TORN.load(Ordering::Relaxed),
    }
}

/// The largest size that fits, to within a kilobyte.
fn largest(fits: impl Fn(usize) -> bool) -> usize {
    let mut size: usize = 0;
    for bit in (10..23).rev() {
        let more = size | (1 << bit);
        if fits(more) {
            size = more;
        }
    }
    size
}
