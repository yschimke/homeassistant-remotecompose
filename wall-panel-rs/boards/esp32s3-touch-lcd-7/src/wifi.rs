//! Joining Wi-Fi, for as long as it takes. The board's crate has a way that gives up, and has room
//! for one connection only.
use embassy_executor::Spawner;
use embassy_net::{Runner, Stack, StackResources};
use embassy_time::{Duration, Timer, with_timeout};
use esp_hal::peripherals::WIFI;
use esp_hal::rng::Rng;
use esp_radio::wifi::sta::StationConfig;
use esp_radio::wifi::{
    AuthenticationMethodConfig, Config, Interface, PowerSaveMode, WifiController, WifiError,
};
use portable_atomic::{AtomicI32, AtomicU32, Ordering::Relaxed};
use static_cell::StaticCell;

/// DHCP, DNS, a request to Home Assistant, one to this panel, and one that is closing.
const SOCKETS: usize = 5;

static SIGNAL: AtomicI32 = AtomicI32::new(0);
static LINKS_LOST: AtomicU32 = AtomicU32::new(0);

/// Starts joining the network whose name and password are in the build, and says why not.
pub(crate) fn start(spawner: Spawner, wifi: WIFI<'static>) -> Result<Stack<'static>, &'static str> {
    let (Some(name), Some(password)) = (
        option_env!("WIFI_TEST_SSID"),
        option_env!("WIFI_TEST_PASSWORD"),
    ) else {
        return Err("built without WIFI_TEST_SSID and WIFI_TEST_PASSWORD");
    };
    let controller = controller(wifi, name, password).map_err(|error| {
        defmt::warn!("Wi-Fi: {}", error);
        "the radio doesn't start"
    })?;

    static RESOURCES: StaticCell<StackResources<SOCKETS>> = StaticCell::new();
    let rng = Rng::new();
    let seed = (u64::from(rng.random()) << 32) | u64::from(rng.random());
    let (stack, runner) = embassy_net::new(
        Interface::station(),
        embassy_net::Config::dhcpv4(Default::default()),
        RESOURCES.init(StackResources::new()),
        seed,
    );
    spawner.spawn(run(runner).map_err(|_| "Wi-Fi was started twice")?);
    spawner.spawn(keep_joined(controller).map_err(|_| "Wi-Fi was started twice")?);
    Ok(stack)
}

fn controller(
    wifi: WIFI<'static>,
    name: &str,
    password: &str,
) -> Result<WifiController<'static>, WifiError> {
    let mut controller = WifiController::new(wifi, Default::default())?;
    let authentication = AuthenticationMethodConfig::WpaWpa2Personal(password.try_into()?);
    controller.set_config(&Config::Station(
        StationConfig::default()
            .with_ssid(name.try_into()?)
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

#[embassy_executor::task]
async fn run(mut runner: Runner<'static, Interface>) {
    runner.run().await;
}

#[embassy_executor::task]
async fn keep_joined(mut controller: WifiController<'static>) {
    loop {
        // What the errors say names the network, which logs should not.
        while controller.connect_async().await.is_err() {
            defmt::warn!("Wi-Fi: not joined");
            Timer::after_secs(2).await;
        }
        defmt::info!("Wi-Fi: joined");
        // Asked now and then as well, in case the news of a lost link is missed.
        while let Ok(signal) = controller.rssi() {
            SIGNAL.store(signal, Relaxed);
            let lost = controller.wait_for_disconnect_async();
            if with_timeout(Duration::from_secs(5), lost).await.is_ok() {
                break;
            }
        }
        SIGNAL.store(0, Relaxed);
        LINKS_LOST.add(1, Relaxed);
        defmt::warn!("Wi-Fi: link lost");
        Timer::after_secs(1).await;
    }
}
