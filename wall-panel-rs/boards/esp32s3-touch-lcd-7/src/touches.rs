//! Reads the touch controller on the first core, as the second can't while it draws a frame. It does
//! so from an interrupt, so that encryption and long answers don't hold it up either.
use core::cell::RefCell;

use embassy_sync::blocking_mutex::Mutex;
use embassy_sync::blocking_mutex::raw::CriticalSectionRawMutex;
use embassy_sync::signal::Signal;
use embassy_time::{Duration, Instant, Timer};
use esp_hal::interrupt::Priority;
use esp_hal::peripherals::FROM_CPU_INTR3;
use esp_rtos::embassy::InterruptExecutor;
use esp32s3_touch_lcd_7::board::TouchReader;
use portable_atomic::{AtomicBool, Ordering::Relaxed};
use static_cell::StaticCell;
use terrazzo_wall_panel::{Seen, Touches};

use crate::log;

/// The controller, once the screen is on.
pub(crate) static READER: Signal<CriticalSectionRawMutex, TouchReader> = Signal::new();
/// What the finger did, until the panel takes it.
static TOUCHES: Mutex<CriticalSectionRawMutex, RefCell<Touches>> =
    Mutex::new(RefCell::new(Touches::new()));

/// Whether a finger came down that wasn't taken yet.
static IS_PRESSED: AtomicBool = AtomicBool::new(false);

/// The next of what the finger did, in order.
pub(crate) fn take() -> Option<Seen> {
    let now = Instant::now().as_millis();
    change(|touches| touches.take(now))
}

fn change<T>(how: impl FnOnce(&mut Touches) -> T) -> T {
    TOUCHES.lock(|touches| {
        let mut touches = touches.borrow_mut();
        let result = how(&mut touches);
        IS_PRESSED.store(touches.has_press(), Relaxed);
        result
    })
}

/// Whether a finger came down that wasn't taken yet: what is being drawn can wait.
pub(crate) fn is_pressed() -> bool {
    IS_PRESSED.load(Relaxed)
}

/// Starts to look for a finger. That goes before all else on this core but the screen's interrupts, and
/// takes about a millisecond at most.
pub(crate) fn start(interrupt: FROM_CPU_INTR3<'static>) {
    static EXECUTOR: StaticCell<InterruptExecutor<3>> = StaticCell::new();
    let spawner = EXECUTOR
        .init(InterruptExecutor::new(interrupt))
        .start(Priority::Priority2);
    if let Ok(read) = read() {
        spawner.spawn(read);
    }
}

/// Looks for a finger all the time.
#[embassy_executor::task]
async fn read() {
    let mut reader = READER.wait().await;
    let mut has_failed = false;
    loop {
        match reader.read() {
            Ok(touch) => {
                has_failed = false;
                let now = Instant::now().as_millis();
                change(|touches| touches.look(touch, now));
            }
            // The first in a row, as the log has room for little.
            Err(error) if !has_failed => {
                has_failed = true;
                log!("touch: it can't be read: {error:?}");
            }
            Err(_) => {}
        }
        let now = Instant::now().as_millis();
        let next = TOUCHES.lock(|touches| touches.borrow().next_look(now));
        Timer::after(Duration::from_millis(next)).await;
    }
}
