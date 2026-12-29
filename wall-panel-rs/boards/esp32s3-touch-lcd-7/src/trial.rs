//! Trying this firmware once, on a panel that got it over the network.
//!
//! Whatever goes wrong, the panel should end up with the firmware it had. So the next restart
//! starts that one, and a panic or a hang restarts: [`panic`] does, and so does a watchdog that is
//! only fed while both cores get on with their work. How far the trial got, and why it stopped,
//! stays in memory for the next trial to tell, and goes to the USB port as it happens.
use core::cell::RefCell;
use core::panic::PanicInfo;

use alloc::string::String;

use embassy_sync::blocking_mutex::Mutex;
use embassy_sync::blocking_mutex::raw::CriticalSectionRawMutex;
use embassy_time::Timer;
use esp_bootloader_esp_idf::partitions::FlashStorage;
use esp_hal::peripherals::{FLASH, RTC_TIMER, SYSTEM};
use esp_hal::rtc_cntl::{Rtc, Rwdt, RwdtStage, RwdtStageAction};
use esp_hal::system::{Cpu, is_running, software_reset};
use esp_hal::time::Duration;
use esp_println::println;
use portable_atomic::{AtomicU32, Ordering::Relaxed};
use terrazzo_wall_slots::record::{Last, Record, WORDS};

use crate::stage::Stage;

/// Longer than any step takes, or any frame.
const WATCHDOG: Duration = Duration::from_secs(20);
/// How long joining Wi-Fi may take, with an address.
pub(crate) const JOIN: embassy_time::Duration = embassy_time::Duration::from_secs(60);
/// What another firmware may keep at the start of the same memory.
const OTHERS: usize = 256;

/// RTC slow memory: ESP-IDF has the fast kind in its heap.
#[esp_hal::ram(unstable(rtc_slow, persistent))]
static KEPT: [AtomicU32; OTHERS + WORDS] = [const { AtomicU32::new(0) }; OTHERS + WORDS];
static RWDT: Mutex<CriticalSectionRawMutex, RefCell<Option<Rwdt>>> = Mutex::new(RefCell::new(None));
/// Counts up for as long as the first core gets to its tasks.
static BEAT: AtomicU32 = AtomicU32::new(0);
static BEAT_SEEN: AtomicU32 = AtomicU32::new(0);

fn record() -> Option<Record<'static>> {
    KEPT.last_chunk().map(Record::new)
}

/// Starts the watchdog, and makes the next restart start the firmware in the other slot. Returns
/// what there is to say about this trial and the last one.
///
/// Call it before the second core runs, which would need the flash too, and before PSRAM is mapped.
pub(crate) fn start(flash: FLASH<'static>, timer: RTC_TIMER<'static>) -> Start {
    let last = record().and_then(Record::take);
    let mut rwdt = Rtc::new(timer).rwdt;
    rwdt.enable();
    rwdt.set_timeout(RwdtStage::Stage0, WATCHDOG);
    // Not the whole system, which would clear the record.
    rwdt.set_stage_action(RwdtStage::Stage0, RwdtStageAction::ResetCore);
    rwdt.feed();
    RWDT.lock(|cell| cell.replace(Some(rwdt)));

    let was_second_core_on = is_running(Cpu::AppCpu);
    if was_second_core_on {
        stop_second_core();
    }

    let mut flash = FlashStorage::new(flash);
    let way_back =
        terrazzo_wall_slots::select_previous(&mut flash, |table| table.booted_partition());
    println!("trial: second core left on: {was_second_core_on}, way back: {way_back:?}");
    if let Some(last) = &last {
        println!("trial: the last one {}", tell(last));
    }
    Start {
        last,
        was_second_core_on,
        fault: way_back.err(),
    }
}

/// What [`start`] found.
pub(crate) struct Start {
    last: Option<Last>,
    was_second_core_on: bool,
    fault: Option<terrazzo_wall_slots::Fault>,
}

impl Start {
    /// What to put on the screen, most important first.
    pub(crate) fn lines(&self) -> impl Iterator<Item = String> {
        let fault = self.fault.as_ref();
        let last = self.last.as_ref();
        [
            fault.map(|fault| alloc::format!("a restart won't go back: {fault:?}")),
            last.map(|last| alloc::format!("last trial {}", tell(last))),
            fault.is_none().then(|| {
                alloc::format!(
                    "trial: a restart goes back. Second core was {}",
                    if self.was_second_core_on { "on" } else { "off" }
                )
            }),
        ]
        .into_iter()
        .flatten()
    }
}

fn tell(last: &Last) -> String {
    let [main, panel] = last
        .steps
        .map(|step| Stage::name(step).unwrap_or("nothing"));
    match last.reason() {
        "" => alloc::format!("got to: {main}; {panel}"),
        reason => alloc::format!("stopped: {reason} (at: {main}; {panel})"),
    }
}

/// Turns the second core off, as a power cut leaves it.
///
/// ESPHome restarts from that core, which leaves it on and waiting in the chip's ROM. Then the
/// flash can't be written, as the core might need it, and starting the core fails.
fn stop_second_core() {
    let control = SYSTEM::regs().core_1_control_0();
    // In reset first: a core stopped during an atomic access holds on to the memory.
    control.modify(|_, w| w.control_core_1_reseting().set_bit());
    control.modify(|_, w| w.control_core_1_runstall().set_bit());
    control.modify(|_, w| w.control_core_1_clkgate_en().clear_bit());
    control.modify(|_, w| w.control_core_1_reseting().clear_bit());
}

/// Notes a stage, which also gives the next one its time.
pub(crate) fn reached(stage: Stage) {
    if let Some(record) = record() {
        record.step(stage.track(), stage as u8);
    }
    println!("trial: {}", Stage::name(stage as u32).unwrap_or_default());
    feed();
}

/// Ends the trial.
pub(crate) fn stop(reason: core::fmt::Arguments<'_>) -> ! {
    // Before anything that can wait for the other core.
    if let Some(record) = record() {
        record.stop(reason);
    }
    println!("trial stopped: {reason}");
    // For the USB port to send it.
    esp_hal::rom::ets_delay_us(200_000);
    software_reset()
}

#[panic_handler]
fn panic(info: &PanicInfo<'_>) -> ! {
    stop(format_args!("{info}"))
}

/// The first core's sign of life.
#[embassy_executor::task]
pub(crate) async fn beat() {
    loop {
        BEAT.store(BEAT.load(Relaxed).wrapping_add(1), Relaxed);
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

fn feed() {
    RWDT.lock(|cell| {
        if let Some(rwdt) = cell.borrow_mut().as_mut() {
            rwdt.feed();
        }
    });
}
