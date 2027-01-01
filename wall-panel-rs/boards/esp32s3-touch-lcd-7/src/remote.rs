//! The panel's own HTTP server, on port 8080: `terrazzo-wall-remote` has what it takes. Two
//! requests at a time, each on a connection of its own, so the status can be asked while a picture or
//! an update is on its way. It runs on the first core, so neither a slow caller
//! nor a bad one holds up drawing.
use alloc::string::String;

use allocator_api2::vec::Vec;
use embassy_net::Stack;
use embassy_net::tcp::TcpSocket;
use embassy_sync::blocking_mutex::Mutex;
use embassy_sync::blocking_mutex::raw::CriticalSectionRawMutex;
use embassy_sync::channel::Channel;
use embassy_sync::mutex;
use embassy_time::{Duration, Instant, Timer, with_timeout};
use embedded_io_async::{Read, Write};
use esp_alloc::{ExternalMemory, HEAP, InternalMemory, MemoryCapability};
use esp_bootloader_esp_idf::partitions::FlashStorage;
use esp32s3_touch_lcd_7::panel::{HEIGHT, WIDTH};
use portable_atomic::{AtomicBool, AtomicU32, Ordering};
use terrazzo_wall_remote::{
    Call, CardError, Display, HEAD_BYTES, Key, LeftOut, Memory, Refusal, Status, Update, bmp, head,
    read, runs,
};
use terrazzo_wall_slots::Fault;
use terrazzo_wall_slots::inflate::Inflate;
use terrazzo_wall_slots::log::Run;
use terrazzo_wall_slots::record::Mode;

use crate::life::{self, Life};
use crate::stage::Stage;
use crate::{census, memory, net, second_core, wifi};

const PORT: u16 = 8080;
/// How long a caller may keep quiet.
const QUIET: Duration = Duration::from_secs(10);
/// How many requests are answered at a time.
pub(crate) const CALLERS: usize = 2;
/// What may be on its way in, and out, for each. It does more than 100 KB/s with a good signal.
const BUFFER: usize = 4096;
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
    /// Copy the frame on the glass.
    Frame,
    /// Answer, and then time the screen.
    #[cfg(feature = "bench")]
    Bench,
    /// Answer, and then allocate nothing until [`IS_PROBED`].
    Rest,
    /// Answer, and then do nothing but [send the screen its picture](crate::fed::send).
    Send,
}

/// What came of it.
pub(crate) enum Done {
    Yes,
    No,
    Frame(Vec<u16, ExternalMemory>),
}

/// Each with a number, to tell an answer that comes too late from the next one.
pub(crate) static ASKS: Channel<CriticalSectionRawMutex, (u32, Ask), 1> = Channel::new();
pub(crate) static DONE: Channel<CriticalSectionRawMutex, (u32, Done), 1> = Channel::new();
/// Held while the panel task is asked something: it answers one at a time.
static TURN: mutex::Mutex<CriticalSectionRawMutex, ()> = mutex::Mutex::new(());
static ASKED: AtomicU32 = AtomicU32::new(0);
/// The largest free pieces of memory have been found.
static IS_PROBED: AtomicBool = AtomicBool::new(true);
/// Many times what finding them takes.
const PROBE: Duration = Duration::from_millis(20);

/// What the panel task shows.
#[derive(Clone, Default)]
pub(crate) struct Shown {
    pub(crate) is_saved: bool,
    pub(crate) dashboard: String,
    pub(crate) screen: String,
    pub(crate) position: [usize; 2],
    pub(crate) errors: alloc::vec::Vec<CardError>,
    pub(crate) left_out: alloc::vec::Vec<LeftOut>,
    pub(crate) line: String,
    pub(crate) frames: u32,
    pub(crate) last_draw_ms: u32,
    pub(crate) slowest_draw_ms: u32,
    pub(crate) display: Option<Display>,
}

static SHOWN: Mutex<CriticalSectionRawMutex, Option<Shown>> = Mutex::new(None);

pub(crate) fn show(shown: Shown) {
    // The old one is dropped outside of the lock.
    let _old = SHOWN.lock(|kept| kept.replace(shown));
}

fn shown() -> Shown {
    SHOWN.lock(|kept| kept.clone()).unwrap_or_default()
}

/// Serves for as long as the panel runs.
#[embassy_executor::task(pool_size = CALLERS)]
pub(crate) async fn serve(stack: Stack<'static>, key: Key, life: &'static Life) {
    let (incoming, outgoing) = (buffer(BUFFER), buffer(BUFFER));
    loop {
        let mut socket = TcpSocket::new(stack, incoming, outgoing);
        if socket.accept(PORT).await.is_err() {
            Timer::after_millis(100).await;
            continue;
        }
        socket.set_timeout(Some(QUIET));
        // The end of an answer shouldn't wait for word of what came before it.
        socket.set_nagle_enabled(false);
        let next = answer(&mut socket, key, life).await;
        socket.close();
        let _ = with_timeout(Duration::from_secs(2), socket.flush()).await;
        socket.abort();
        let _ = with_timeout(Duration::from_millis(100), socket.flush()).await;
        if let Ok(Some(mode)) = next {
            life::restart(mode);
        }
    }
}

/// For as long as the panel runs, in PSRAM where there is any: the radio needs the chip's own memory.
pub(crate) fn buffer(size: usize) -> &'static mut [u8] {
    let mut buffer = Vec::new_in(ExternalMemory);
    if buffer.try_reserve_exact(size).is_ok() {
        buffer.resize(size, 0);
        return buffer.leak();
    }
    let mut buffer = Vec::new_in(InternalMemory);
    buffer.resize(size, 0);
    buffer.leak()
}

/// The caller is gone, or took too long.
struct Gone;

/// Answers a request, and says whether to restart then.
async fn answer(socket: &mut TcpSocket<'_>, key: Key, life: &Life) -> Result<Option<Mode>, Gone> {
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
            send(socket, OK, JSON, json.as_bytes()).await?;
        }
        Call::Log => send(socket, OK, "text/plain", &printed()).await?,
        Call::Restart { safe } => {
            next = Some(if safe { Mode::Safe } else { Mode::Normal });
            say(socket, OK, true, "restarting").await?;
        }
        Call::Update {
            length,
            unpacked,
            sha256,
            rehearse,
        } => {
            let size = Size { length, unpacked };
            let update = install(socket, life, size, sha256, rehearse, body).await?;
            match update {
                Ok(()) if rehearse => say(socket, OK, true, "it would install").await?,
                Ok(()) => {
                    next = Some(Mode::Normal);
                    say(socket, OK, true, "installed, restarting into it").await?;
                }
                Err(reason) => say(socket, "409 Conflict", false, reason).await?,
            }
        }
        _ if life.start.mode == Mode::Safe => {
            say(socket, "409 Conflict", false, "the panel is in safe mode").await?;
        }
        Call::Snapshot { packed } => snapshot(socket, packed).await?,
        Call::Page { forward } => pass_on(socket, Ask::Page { forward }).await?,
        Call::Dashboard(path) => pass_on(socket, Ask::Dashboard(path)).await?,
        #[cfg(feature = "bench")]
        Call::Bench => pass_on(socket, Ask::Bench).await?,
        #[cfg(not(feature = "bench"))]
        Call::Bench => say(socket, "409 Conflict", false, "this build has no timers").await?,
        Call::Tap { x, y } => pass_on(socket, Ask::Tap { x, y }).await?,
    }
    // The caller has its answer, so the next build can come the same way.
    if life.start.mode == Mode::Normal && shown().frames > 0 {
        life.confirm();
    }
    Ok(next)
}

/// What the last run and this one printed, each after a line with the build it was.
fn printed() -> alloc::vec::Vec<u8> {
    let mut all = alloc::vec::Vec::new();
    if let Some(log) = life::kept_log() {
        for (run, name) in [(Run::Last, "last"), (Run::This, "this")] {
            all.extend_from_slice(alloc::format!("=== {name} run, build ").as_bytes());
            all.extend(log.build(run));
            all.push(b'\n');
            all.extend(log.text(run));
        }
    }
    all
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
const BYTES: &str = "application/octet-stream";
const OK: &str = "200 OK";
const BUSY: &str = "503 Service Unavailable";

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
pub(crate) async fn have(ask: Ask, timeout: Duration) -> Option<Done> {
    with_timeout(timeout, async {
        let _turn = TURN.lock().await;
        let number = ASKED.load(Ordering::Relaxed).wrapping_add(1);
        ASKED.store(number, Ordering::Relaxed);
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
    let look = || {
        let internal = |size| {
            let mut piece = Vec::<u8, _>::new_in(InternalMemory);
            piece.try_reserve_exact(size).is_ok()
        };
        let psram = |size| {
            let mut piece = Vec::<u8, _>::new_in(ExternalMemory);
            piece.try_reserve_exact(size).is_ok()
        };
        [largest(internal), largest(psram)]
    };
    let found = critical_section::with(|_| census::without(look));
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
        Some(Done::Yes) => say(socket, OK, true, "done").await,
        Some(_) => say(socket, "409 Conflict", false, "there is no such place").await,
        None => say(socket, BUSY, false, "the screen is busy").await,
    }
}

/// Sends the frame that is on the glass now.
async fn snapshot(socket: &mut TcpSocket<'_>, packed: bool) -> Result<(), Gone> {
    let Some(Done::Frame(frame)) = have(Ask::Frame, QUIET).await else {
        return say(socket, BUSY, false, "the screen is busy").await;
    };
    let (width, height) = (WIDTH as u16, HEIGHT as u16);
    if packed {
        let mut size: usize = 0;
        runs::pack(&frame, |bytes| size = size.saturating_add(bytes.len()));
        let mut body = Vec::new_in(ExternalMemory);
        if body.try_reserve_exact(size).is_err() {
            return say(socket, BUSY, false, "too little memory to pack it").await;
        }
        runs::pack(&frame, |bytes| body.extend_from_slice(bytes));
        drop(frame);
        let start = runs::header(width, height);
        let length = body.len().saturating_add(start.len());
        write(socket, head(OK, BYTES, length).as_bytes()).await?;
        write(socket, &start).await?;
        write(socket, &body).await?;
    } else {
        let length = bmp::length(width, height).unwrap_or_default() as usize;
        write(socket, head(OK, "image/bmp", length).as_bytes()).await?;
        write(socket, &bmp::header(width, height)).await?;
        let mut bytes = [0; 1024];
        for pixels in frame.chunks(bytes.len() / 2) {
            for (to, pixel) in bytes.as_chunks_mut::<2>().0.iter_mut().zip(pixels) {
                *to = pixel.to_le_bytes();
            }
            let count = size_of_val(pixels);
            write(socket, bytes.get(..count).unwrap_or_default()).await?;
        }
    }
    socket.flush().await.map_err(|_| Gone)
}

/// How many bytes an image comes in, and is if those are packed.
struct Size {
    length: u32,
    unpacked: Option<u32>,
}

/// Takes an app image into the other slot, and selects it.
async fn install(
    socket: &mut TcpSocket<'_>,
    life: &Life,
    size: Size,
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
    let Ok(mut flash) = life.flash.try_lock() else {
        return Ok(Err("another update is on its way"));
    };
    let Some(flash) = flash.as_mut() else {
        return Ok(Err("the panel doesn't know its flash chip"));
    };
    let mut inflate = match size.unpacked.map(|_| Inflate::new()) {
        Some(None) => return Ok(Err("too little memory to unpack it: send it as it is")),
        Some(inflate) => inflate,
        None => None,
    };
    let length = size.unpacked.unwrap_or(size.length);
    let mut update = match slots.update(flash, length, sha256, NAME, rehearse) {
        Ok(update) => update,
        Err(fault) => return Ok(Err(explain(fault))),
    };
    let mut take = |bytes: &[u8], flash: &mut FlashStorage<'_>| match &mut inflate {
        Some(inflate) => inflate.write(bytes, |bytes| update.write(flash, bytes)),
        None => update.write(flash, bytes),
    };
    let mut missing = size.length as usize;
    let begun = begun.get(..missing).unwrap_or(begun);
    missing = missing.saturating_sub(begun.len());
    if let Err(fault) = take(begun, flash) {
        return Ok(Err(explain(fault)));
    }
    let mut buffer = [0; 2048];
    while missing > 0 {
        let room = buffer.len().min(missing);
        let room = buffer.get_mut(..room).unwrap_or_default();
        let count = match with_timeout(QUIET, Read::read(socket, room)).await {
            Ok(Ok(count)) if count > 0 => count,
            _ => return Err(Gone),
        };
        missing = missing.saturating_sub(count);
        let bytes = buffer.get(..count).unwrap_or_default();
        if let Err(fault) = take(bytes, flash) {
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
        Fault::WrongPacking => "it isn't packed right",
        Fault::WrongHash => "it doesn't have that hash",
        Fault::Flash(_) => "the flash failed",
    }
}

fn status(life: &Life, largest: Option<[usize; 2]>) -> Status {
    let start = &life.start;
    let shown = shown();
    let low = census::low();
    let names = |steps: [u32; 2]| steps.iter().filter_map(|step| Stage::name(*step)).collect();
    Status {
        mode: match start.mode {
            Mode::Normal => "normal",
            Mode::Safe => "safe",
        },
        version: life::VERSION,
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
            internal: memory::free(),
            internal_lowest: low.free,
            internal_lowest_at_ms: low.at_ms,
            internal_largest: largest.map(|[internal, _]| internal),
            internal_taken: census::largest().map(|(size, _)| size),
            psram: HEAP.free_caps(MemoryCapability::External.into()),
            psram_largest: largest.map(|[_, psram]| psram),
        },
        drawing_stack: second_core::stack(),
        signal: wifi::signal(),
        links_lost: wifi::links_lost(),
        home: net::connection(),
        is_saved: shown.is_saved,
        dashboard: shown.dashboard,
        screen: shown.screen,
        position: shown.position,
        errors: shown.errors,
        left_out: shown.left_out,
        line: shown.line,
        frames: shown.frames,
        last_draw_ms: shown.last_draw_ms,
        slowest_draw_ms: shown.slowest_draw_ms,
        display: shown.display,
        takes_packed: true,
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
