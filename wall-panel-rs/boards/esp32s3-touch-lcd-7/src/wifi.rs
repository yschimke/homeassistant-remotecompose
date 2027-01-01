//! Joining Wi-Fi, for as long as it takes. The board's crate has a way that gives up, and has room
//! for one connection only.
use alloc::string::String;
use core::fmt;

use embassy_executor::Spawner;
use embassy_futures::select::{Either, select};
use embassy_net::{ConfigV4, DhcpConfig, Runner, Stack, StackResources};
use embassy_sync::blocking_mutex::Mutex;
use embassy_sync::blocking_mutex::raw::CriticalSectionRawMutex;
use embassy_sync::signal::Signal;
use embassy_time::{Duration, Timer, with_timeout};
use esp_hal::peripherals::WIFI;
use esp_hal::rng::Rng;
use esp_radio::wifi::sta::{ScanMethod, StationConfig};
use esp_radio::wifi::{
    AuthenticationMethodConfig, Config, ConnectionError, ControllerConfig, DisconnectReason,
    Interface, PowerSaveMode, WifiController, WifiError,
};
use portable_atomic::{AtomicI32, AtomicU32, Ordering::Relaxed};
use static_cell::StaticCell;

use crate::log;

/// DHCP, DNS, two connections to Home Assistant, two to this panel, and one that is closing.
const SOCKETS: usize = 7;

static SIGNAL: AtomicI32 = AtomicI32::new(0);
static LINKS_LOST: AtomicU32 = AtomicU32::new(0);
/// Asks to leave the access point and join the best one there is now.
static REJOIN: Signal<CriticalSectionRawMutex, ()> = Signal::new();
/// How long the radio may take to leave.
const LEAVE: Duration = Duration::from_secs(5);
/// How long the radio may take to say whether it joined.
const JOIN: Duration = Duration::from_secs(30);

/// How long the first request for an address has. It goes out as soon as the panel has joined, and
/// has gone unanswered then.
const FIRST_ASKED: Duration = Duration::from_secs(1);

/// Where joining is. No state names the network, so all of it can be shown and printed.
#[derive(Clone, Copy)]
enum State {
    Starting,
    /// The radio never started, and why.
    Off(&'static str),
    /// The tries so far, and how the last one ended.
    Joining(u32, Option<Refusal>),
    NoAddress,
    Online,
}

#[derive(Clone, Copy)]
enum Refusal {
    /// The access point's, or the radio's about it.
    Reason(DisconnectReason),
    Radio(WifiError),
    /// The radio never said.
    Silent,
}

impl fmt::Display for Refusal {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Reason(reason) => write!(f, "{reason:?}"),
            Self::Radio(error) => write!(f, "the radio's error {error:?}"),
            Self::Silent => write!(f, "no answer from the radio"),
        }
    }
}

static STATE: Mutex<CriticalSectionRawMutex, State> = Mutex::new(State::Starting);

fn reached(state: State) {
    STATE.lock(|now| *now = state);
}

/// Notes whether the panel has an address, once it has joined.
pub(crate) fn has_address(has: bool) {
    STATE.lock(|now| match (*now, has) {
        (State::NoAddress, true) => *now = State::Online,
        (State::Online, false) => *now = State::NoAddress,
        _ => {}
    });
}

/// Why there is no network, for the screen. Empty: there is.
pub(crate) fn problem() -> String {
    match STATE.lock(|now| *now) {
        State::Starting => "No Wi-Fi: the radio is starting".into(),
        State::Off(why) => alloc::format!("No Wi-Fi: {why}"),
        State::Joining(tries, Some(Refusal::Radio(WifiError::OutOfMemory))) => {
            alloc::format!("No Wi-Fi: the panel is out of memory for its radio, try {tries}")
        }
        State::Joining(tries, None) => alloc::format!("No Wi-Fi: joining, try {tries}"),
        State::Joining(tries, Some(refusal)) => {
            alloc::format!("No Wi-Fi: joining, try {tries}. The one before: {refusal}")
        }
        State::NoAddress => "No Wi-Fi: joined, but the router gives no address".into(),
        State::Online => String::new(),
    }
}

/// The same, but only what doesn't get better by waiting.
pub(crate) fn lasting_problem() -> String {
    match STATE.lock(|now| *now) {
        State::Off(_) | State::Joining(_, Some(Refusal::Radio(WifiError::OutOfMemory))) => {
            problem()
        }
        _ => String::new(),
    }
}

/// Starts joining the network whose name and password are in the build, and says why not.
pub(crate) fn start(spawner: Spawner, wifi: WIFI<'static>) -> Result<Stack<'static>, &'static str> {
    let stack = stack(spawner, wifi);
    if let Err(why) = stack {
        log!("Wi-Fi: {why}");
        reached(State::Off(why));
    }
    stack
}

fn stack(spawner: Spawner, wifi: WIFI<'static>) -> Result<Stack<'static>, &'static str> {
    let (Some(name), Some(password)) = (
        option_env!("WIFI_TEST_SSID"),
        option_env!("WIFI_TEST_PASSWORD"),
    ) else {
        return Err("built without WIFI_TEST_SSID and WIFI_TEST_PASSWORD");
    };
    let controller = controller(wifi, name, password).map_err(|error| {
        log!("Wi-Fi: {error:?}");
        match error {
            WifiError::OutOfMemory => "the radio has too little memory to start",
            _ => "the radio doesn't start",
        }
    })?;

    static RESOURCES: StaticCell<StackResources<SOCKETS>> = StaticCell::new();
    let rng = Rng::new();
    let seed = (u64::from(rng.random()) << 32) | u64::from(rng.random());
    let (stack, runner) = embassy_net::new(
        Interface::station(),
        embassy_net::Config::dhcpv4(dhcp()),
        RESOURCES.init(StackResources::new()),
        seed,
    );
    spawner.spawn(run(runner).map_err(|_| "Wi-Fi was started twice")?);
    spawner.spawn(keep_joined(controller, stack).map_err(|_| "Wi-Fi was started twice")?);
    Ok(stack)
}

/// Asks again after 5 seconds, not 10. Sooner wouldn't do: some routers first look whether an address
/// is free, and an answer to anything but the newest request doesn't count.
fn dhcp() -> DhcpConfig {
    let mut config = DhcpConfig::default();
    config.retry_config.discover_timeout = config.retry_config.initial_request_timeout;
    config
}

fn controller(
    wifi: WIFI<'static>,
    name: &str,
    password: &str,
) -> Result<WifiController<'static>, WifiError> {
    // Each frame that waits holds 1.7 KB of internal memory. The radio's own 32 of either would take
    // more than `terrazzo-wall-memory` keeps for it.
    let queues = ControllerConfig::default()
        .with_rx_queue_size(5)
        .with_tx_queue_size(3);
    let mut controller = WifiController::new(wifi, queues)?;
    let authentication = AuthenticationMethodConfig::WpaWpa2Personal(password.try_into()?);
    controller.set_config(&Config::Station(
        StationConfig::default()
            .with_ssid(name.try_into()?)
            // The radio's own way takes the first access point it hears, however weak.
            .with_scan_method(ScanMethod::AllChannels)
            .with_authentication(authentication),
    ))?;
    // Waking from light sleep has aborted while the panel streamed from PSRAM.
    controller.set_power_saving(PowerSaveMode::None)?;
    Ok(controller)
}

/// The signal in dBm, while there is one.
pub(crate) fn signal() -> Option<i32> {
    Some(SIGNAL.load(Relaxed)).filter(|&signal| signal != 0)
}

pub(crate) fn links_lost() -> u32 {
    LINKS_LOST.load(Relaxed)
}

/// Nothing gets through although the panel has joined: a weak link can stay up like that for minutes.
/// Looks for a better access point.
pub(crate) fn rejoin() {
    REJOIN.signal(());
}

#[embassy_executor::task]
async fn run(mut runner: Runner<'static, Interface>) {
    runner.run().await;
}

#[embassy_executor::task]
async fn keep_joined(mut controller: WifiController<'static>, stack: Stack<'static>) {
    loop {
        let (mut tries, mut last) = (0_u32, None);
        let joined = loop {
            tries = tries.saturating_add(1);
            reached(State::Joining(tries, last));
            // The rest of what an error says names the network.
            let refusal = match with_timeout(JOIN, controller.connect_async()).await {
                Ok(Ok(joined)) => break joined,
                Ok(Err(ConnectionError::Failed(info))) => Refusal::Reason(info.reason),
                Ok(Err(ConnectionError::WifiError(error))) => Refusal::Radio(error),
                Ok(Err(_)) => Refusal::Radio(WifiError::Other),
                Err(_) => Refusal::Silent,
            };
            // Now and then is enough: the start of the log would be lost.
            if tries.is_power_of_two() {
                log!("Wi-Fi: try {tries} failed: {refusal}");
            }
            last = Some(refusal);
            Timer::after_secs(2).await;
        };
        // Enough to tell access points apart. The whole address could be looked up on a map.
        log!(
            "Wi-Fi: joined ..{:02x} on channel {}, try {tries}, signal {:?}",
            joined.bssid[5],
            joined.channel,
            controller.rssi().ok()
        );
        reached(State::NoAddress);
        REJOIN.reset();
        // Asked now and then as well, in case the news of a lost link is missed.
        let mut signal = 0;
        let mut wait = FIRST_ASKED;
        while let Ok(now) = controller.rssi() {
            signal = now;
            SIGNAL.store(signal, Relaxed);
            let lost = with_timeout(wait, controller.wait_for_disconnect_async());
            let ended = match select(lost, REJOIN.wait()).await {
                Either::First(ended) => ended,
                Either::Second(()) => {
                    log!("Wi-Fi: nothing gets through, joining again");
                    let _ = with_timeout(LEAVE, controller.disconnect_async()).await;
                    break;
                }
            };
            match ended {
                Ok(Ok(info)) => {
                    log!("Wi-Fi: {:?}", info.reason);
                    break;
                }
                Ok(Err(error)) => {
                    log!("Wi-Fi: {error:?}");
                    break;
                }
                Err(_) if wait == FIRST_ASKED && !stack.is_config_up() => {
                    stack.set_config_v4(ConfigV4::Dhcp(dhcp()));
                }
                Err(_) => {}
            }
            wait = Duration::from_secs(5);
        }
        SIGNAL.store(0, Relaxed);
        LINKS_LOST.add(1, Relaxed);
        log!("Wi-Fi: link lost, signal {signal} dBm before");
        reached(State::Joining(0, None));
        Timer::after_secs(1).await;
    }
}
