//! Staying repairable: whatever a build does wrong, the panel should take the next one over Wi-Fi.
//!
//! - A panic restarts, and so does a watchdog that is only fed while both cores get on with their
//!   work. If that restart leads nowhere either, it resets the whole chip, as a power cut does.
//! - A new build is on trial, and any restart undoes it, until it has drawn a frame and answered a
//!   request with the key. It gets [`TRIAL`] for that.
//! - A build that keeps crashing starts in safe mode: one core, no screen, and only what is in
//!   `remote.rs`. Updates are only installed there, where nothing else needs the flash or PSRAM.
//!
//! How far a run got, and why it stopped, stays in memory for the next one to tell, and goes to the
//! USB port as it happens. So does everything else the firmware prints with [`log!`](crate::log).
use alloc::string::String;
use alloc::vec::Vec;
use core::fmt;
use core::panic::PanicInfo;

use embassy_net::Stack;
use embassy_sync::blocking_mutex::Mutex;
use embassy_sync::blocking_mutex::raw::CriticalSectionRawMutex;
use embassy_sync::mutex;
use embassy_time::{Duration, Instant, Timer};
use esp_backtrace::Backtrace;
use esp_bootloader_esp_idf::partitions::{Error, FlashStorage};
use esp_hal::peripherals::{FLASH, RTC_TIMER};
use esp_hal::rtc_cntl::{Rtc, Rwdt, RwdtStage, RwdtStageAction};
use esp_hal::system::{Cpu, software_reset};
use esp_println::{Printer, println};
use portable_atomic::{AtomicBool, AtomicU32, Ordering::Relaxed};
use terrazzo_wall_remote::Trouble;
use terrazzo_wall_slots::log::{self, Log, Run};
use terrazzo_wall_slots::record::{self, Mode, Record, Start};
use terrazzo_wall_slots::{Fault, Slots, has_to_prove_itself};

use crate::stage::Stage;
use crate::{census, memory, wifi};

pub(crate) const VERSION: &str = match option_env!("PANEL_VERSION") {
    Some(version) => version,
    None => "unknown",
};
/// Longer than any step takes, or any frame.
const WATCHDOG: esp_hal::time::Duration = esp_hal::time::Duration::from_secs(20);
/// How long the watchdog's restart, or one that was asked for, has to get to the bootloader. That
/// sets the watchdog up for itself.
const LAST_RESORT: esp_hal::time::Duration = esp_hal::time::Duration::from_secs(10);
/// How long a new build has to prove itself.
const TRIAL: Duration = Duration::from_secs(5 * 60);
/// A run this long isn't one of several crashes in a row.
pub(crate) const STEADY: Duration = Duration::from_secs(5 * 60);
/// The radio may be stuck after this long without an address, though it's likelier the router.
const OFFLINE: Duration = Duration::from_secs(15 * 60);
/// What another firmware may keep at the start of the same memory.
const OTHERS: usize = 256;

/// RTC slow memory: ESP-IDF has the fast kind in its heap.
#[esp_hal::ram(unstable(rtc_slow, persistent))]
static KEPT: [AtomicU32; WORDS] = [const { AtomicU32::new(0) }; WORDS];
/// The record comes first, where every build before this has it.
const WORDS: usize = OTHERS + record::WORDS + log::WORDS;
static RWDT: Mutex<CriticalSectionRawMutex, Option<Rwdt>> = Mutex::new(None);
/// Counts up for as long as the first core gets to its tasks.
static BEAT: AtomicU32 = AtomicU32::new(0);
static BEAT_SEEN: AtomicU32 = AtomicU32::new(0);
static IS_ON_TRIAL: AtomicBool = AtomicBool::new(true);
/// The screen has been fine for long enough to end a trial.
static IS_SCREEN_STEADY: AtomicBool = AtomicBool::new(false);
/// From here on only a reset helps, so the watchdog gets nothing more.
static IS_STOPPING: AtomicBool = AtomicBool::new(false);

pub(crate) fn record() -> Option<Record<'static>> {
    KEPT.get(OTHERS..)?.first_chunk().map(Record::new)
}

pub(crate) fn kept_log() -> Option<Log<'static>> {
    KEPT.last_chunk().map(Log::new)
}

/// Prints a line, and keeps it for as long as there is room. It goes over the network unencrypted,
/// so it mustn't have anything secret in it, or the network's name.
#[macro_export]
macro_rules! log {
    ($($what:tt)*) => {
        $crate::life::print(format_args!($($what)*))
    };
}

pub(crate) fn print(what: fmt::Arguments<'_>) {
    let ms = Instant::now().as_millis();
    if let Some(log) = kept_log() {
        // The other core may print too. A few bytes at a time, as the screen's next rows wait.
        log.line_in(ms, what, |work| critical_section::with(|_| work()));
    }
    println!("{}.{:03} {what}", ms / 1000, ms % 1000);
}

/// Prints what the last run did, for whoever has only the USB port.
fn print_last() {
    let Some(log) = kept_log() else { return };
    let mut line = [0; 64];
    let mut text = log.text(Run::Last).peekable();
    if text.peek().is_some() {
        println!("--- the last run:");
        while text.peek().is_some() {
            let mut count: usize = 0;
            for (to, byte) in line.iter_mut().zip(&mut text) {
                *to = byte;
                count = count.saturating_add(1);
            }
            Printer::write_bytes(line.get(..count).unwrap_or_default());
        }
        println!("--- this run:");
    }
}

/// This run: how it started, and the flash it came from.
pub(crate) struct Life {
    /// Held by whoever takes an update.
    /// `None` if the chip isn't one the driver knows.
    pub(crate) flash: mutex::Mutex<CriticalSectionRawMutex, Option<FlashStorage<'static>>>,
    pub(crate) slots: Result<Slots, Fault>,
    pub(crate) start: Start,
    pub(crate) second_core_was_on: bool,
    /// The clock may go on through a restart.
    pub(crate) began: Instant,
}

/// Starts the watchdog, and finds out what this run is to be. Call it first, while only one core
/// runs and PSRAM isn't mapped.
pub(crate) fn start(
    flash: FLASH<'static>,
    timer: RTC_TIMER<'static>,
    second_core_was_on: bool,
) -> Life {
    let start = record().map_or(
        Start {
            mode: Mode::Normal,
            crashes: 0,
            last: None,
        },
        Record::start,
    );
    if let Some(log) = kept_log() {
        log.start(VERSION);
    }
    let mut rwdt = Rtc::new(timer).rwdt;
    rwdt.enable();
    rwdt.set_timeout(RwdtStage::Stage0, WATCHDOG);
    // Not the whole system, which would clear the record.
    rwdt.set_stage_action(RwdtStage::Stage0, RwdtStageAction::ResetCore);
    rwdt.set_timeout(RwdtStage::Stage1, LAST_RESORT);
    rwdt.set_stage_action(RwdtStage::Stage1, RwdtStageAction::ResetSystem);
    rwdt.feed();
    RWDT.lock(|kept| *kept = Some(rwdt));

    // Has the other core wait while flash is written: its code is there too.
    let mut flash = FlashStorage::new(flash, Default::default()).ok();
    let (slots, is_on_trial) = match &mut flash {
        Some(flash) => {
            let slots = Slots::find(flash, |table| table.booted_partition());
            (slots, has_to_prove_itself(slots, flash))
        }
        None => (Err(Fault::Flash(Error::StorageError)), true),
    };
    IS_ON_TRIAL.store(is_on_trial, Relaxed);
    print_last();
    log!(
        "start: {:?}, on trial: {is_on_trial}, crashes: {}, slot: {:?}, second core left on: {second_core_was_on}",
        start.mode,
        start.crashes,
        slots.map(|slots| slots.running()),
    );
    if let Some(last) = &start.last {
        let [first, second] = last
            .steps
            .map(|step| Stage::name(step).unwrap_or("not started"));
        let reason = match last.reason() {
            "" => "no reason kept",
            reason => reason,
        };
        log!("last run: {reason}. First core: {first}. Second core: {second}");
    }
    Life {
        flash: mutex::Mutex::new(flash),
        slots,
        start,
        second_core_was_on,
        began: Instant::now(),
    }
}

impl Life {
    /// How the last run ended, if it wasn't asked to.
    pub(crate) fn trouble(&self) -> String {
        let Some(last) = self.start.last.filter(|_| self.start.crashes > 0) else {
            return String::new();
        };
        let steps: Vec<_> = last
            .steps
            .iter()
            .filter_map(|step| Stage::name(*step))
            .collect();
        Trouble::of_run(&steps, last.reason())
    }

    /// Ends the trial, if this is one and the screen has been fine: this build starts from now on.
    pub(crate) fn confirm(&self) {
        if !is_on_trial() || !IS_SCREEN_STEADY.load(Relaxed) {
            return;
        }
        let Ok(slots) = self.slots else {
            // There is nothing to write it to, but it has proved itself.
            IS_ON_TRIAL.store(false, Relaxed);
            return;
        };
        // An update is a rehearsal while on trial, and the next request tries again.
        let Ok(mut flash) = self.flash.try_lock() else {
            return;
        };
        let Some(flash) = flash.as_mut() else {
            return;
        };
        // Not in a critical section: the driver waits for the other core to stop, which it doesn't
        // while it waits for that section.
        let confirmed = slots.confirm(flash);
        log!("confirmed: {confirmed:?}");
        // If it failed, the next request tries again.
        IS_ON_TRIAL.store(confirmed.is_err(), Relaxed);
    }
}

/// Whether the next restart goes back to the build before this one.
pub(crate) fn is_on_trial() -> bool {
    IS_ON_TRIAL.load(Relaxed)
}

/// Says whether the screen has been fine for long enough to end a trial.
pub(crate) fn screen(is_steady: bool) {
    IS_SCREEN_STEADY.store(is_steady, Relaxed);
}

/// Notes a stage, which also gives the next one its time.
pub(crate) fn reached(stage: Stage) {
    if let Some(record) = record() {
        record.step(stage.track(), stage as u8);
    }
    log!("at: {}", Stage::name(stage as u32).unwrap_or_default());
    feed();
}

/// Restarts because someone asked.
pub(crate) fn restart(next: Mode) -> ! {
    IS_STOPPING.store(true, Relaxed);
    if let Some(record) = record() {
        record.restart(next);
    }
    log!("restart: {next:?}");
    reset()
}

/// Restarts because something is wrong.
pub(crate) fn stop(reason: fmt::Arguments<'_>) -> ! {
    // The first failure can be cut short by another, on the other core or its own doing.
    let again = if IS_STOPPING.swap(true, Relaxed) {
        " again"
    } else {
        ""
    };
    // Before anything that can wait for the other core.
    if let Some(record) = record() {
        record.stop(reason);
    }
    log!("stopped{again}, on {:?}: {reason}", Cpu::current());
    log!("called from: {}", Calls);
    reset()
}

fn reset() -> ! {
    // For the USB port to send what it has.
    esp_hal::rom::ets_delay_us(200_000);
    software_reset()
}

/// Where this was called from: addresses that `panel.py crash` finds the functions of.
struct Calls;

impl fmt::Display for Calls {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        for frame in Backtrace::capture().frames() {
            write!(f, "{:#x} ", frame.program_counter())?;
        }
        Ok(())
    }
}

#[panic_handler]
fn panic(info: &PanicInfo<'_>) -> ! {
    let message = info.message();
    match info.location() {
        Some(at) => stop(format_args!(
            "{}:{}: {message}",
            from_crate(at.file()),
            at.line()
        )),
        None => stop(format_args!("{message}")),
    }
}

/// A library's file without the directories cargo keeps it in: there is little room for a reason.
fn from_crate(file: &str) -> &str {
    file.split_once("/registry/src/")
        .and_then(|(_, file)| file.split_once('/'))
        .map_or(file, |(_, file)| file)
}

/// The first core's sign of life. In safe mode it is the only one.
#[embassy_executor::task]
pub(crate) async fn beat(mode: Mode, began: Instant) {
    let mut is_steady = false;
    loop {
        BEAT.store(BEAT.load(Relaxed).wrapping_add(1), Relaxed);
        if mode == Mode::Safe {
            feed();
        }
        let age = began.elapsed();
        if is_on_trial() && age > TRIAL {
            stop(format_args!(
                "no request with the key while on trial, or no steady screen"
            ));
        }
        if !is_steady && age > STEADY {
            is_steady = true;
            if let Some(record) = record() {
                record.steady();
            }
        }
        Timer::after_secs(1).await;
    }
}

/// The second core's sign of life, which counts only with the first one's.
pub(crate) fn alive() {
    let beat = BEAT.load(Relaxed);
    if beat != BEAT_SEEN.load(Relaxed) {
        BEAT_SEEN.store(beat, Relaxed);
        feed();
    }
}

/// Prints it each time that internal memory gets scarcer by this much, so that what ran out before a
/// crash is in the log.
const SCARCER: usize = 4 * 1024;
/// When everything that is only for the start should be over.
const SETTLED: Duration = Duration::from_secs(20);

/// Restarts, as if asked, when there has been no network for long. On trial, that ends sooner.
#[embassy_executor::task]
pub(crate) async fn watch_network(stack: Stack<'static>, mode: Mode) {
    let mut online_at = Instant::now();
    let began = online_at;
    let mut told = usize::MAX;
    let mut is_explained = false;
    let mut told_largest = 0;
    loop {
        if let Some((size, at_ms)) = census::largest().filter(|(size, _)| *size > told_largest) {
            told_largest = size;
            log!(
                "memory: the first core took {size} bytes of internal memory at once, at {at_ms} ms"
            );
        }
        let low = census::low();
        if low.free.saturating_add(SCARCER) <= told {
            told = low.free;
            is_explained = false;
            let core = if low.is_first_core { "first" } else { "second" };
            log!(
                "memory: {} bytes of internal memory left at the least, at {} ms, when the {core} core took {}. In use then: {}",
                low.free,
                low.at_ms,
                low.size,
                low.in_use()
            );
        } else if !is_explained && online_at.duration_since(began) > SETTLED {
            is_explained = true;
            log!("memory: given back since the least: {}", low.given_back());
        }
        if stack.is_config_up() {
            online_at = Instant::now();
            wifi::has_address(true);
            // The radio has what it starts with.
            memory::share();
        } else if online_at.elapsed() > OFFLINE {
            restart(mode);
        } else {
            wifi::has_address(false);
        }
        Timer::after_secs(1).await;
    }
}

fn feed() {
    if IS_STOPPING.load(Relaxed) {
        return;
    }
    RWDT.lock(|kept| {
        if let Some(rwdt) = kept {
            rwdt.feed();
        }
    });
}
