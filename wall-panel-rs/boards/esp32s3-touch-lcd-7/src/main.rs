//! Terrazzo's wall panel on a Waveshare ESP32-S3-Touch-LCD-7.
//!
//! The first core runs the radio and makes the requests, and the second draws and follows the
//! finger, so a long frame holds up neither Wi-Fi nor an answer. A tap drops the poll Home
//! Assistant is holding, is posted, and the poll is asked again.
//!
//! Everything it needs to know is in the build's environment:
//!
//! | Variable | |
//! |---|---|
//! | `WIFI_TEST_SSID`, `WIFI_TEST_PASSWORD` | The network. The board's crate picks the names. |
//! | `HA_URL` | Home Assistant, as `http://<name or address>[:<port>]` |
//! | `HA_TOKEN` | A long-lived access token |
//! | `HA_DASHBOARD` | A dashboard's `url_path`. Without it, the default one. |
//!
//! The firmware has the token and the password in it in plain text. Don't share a build.
//!
//! What it doesn't do:
//!
//! - `https`. The board's TLS client only gets public pages, with no token. So the token crosses
//!   the network as it is: use it on one you trust.
//! - Names that end in `.local`, or answers in chunks, which some proxies send.
//! - Answers over 256 KB. The screen says so.
//! - The time of day. Nothing sets the clock, so a design that shows it is wrong.
//! - Settings, cameras, fonts of a design's own, dimming, and updates over the air.
//!
//! On a board it has started and joined Wi-Fi. The rest hasn't been seen there yet.
#![no_std]
#![no_main]
extern crate alloc;

mod http;
mod memory;
mod net;
mod second_core;
mod stage;
#[cfg(feature = "trial-boot")]
mod trial;
mod ui;

use alloc::string::{String, ToString};

use embassy_executor::Spawner;
use embassy_time::Timer;
#[cfg(feature = "trial-boot")]
use embassy_time::with_timeout;
use esp_hal::clock::CpuClock;
use esp_hal::system::{Stack, software_reset};
use esp_hal::timer::timg::TimerGroup;
use esp_rtos::embassy::Executor;
use esp32s3_touch_lcd_7::panel::{HEIGHT, WIDTH};
use esp32s3_touch_lcd_7::{panel_pins, wifi};
#[cfg(not(feature = "trial-boot"))]
use panic_rtt_target as _;
use static_cell::{ConstStaticCell, StaticCell};
use terrazzo_wall_client::Config;

use http::Server;
use net::{NEWS, News};
use stage::Stage;

/// The second core's stack. Drawing recurses into a design's layout.
const STACK_BYTES: usize = 64 * 1024;

esp_bootloader_esp_idf::esp_app_desc!();

#[esp_rtos::main]
async fn main(spawner: Spawner) {
    rtt_target::rtt_init_defmt!();
    let config = esp_hal::Config::default().with_cpu_clock(CpuClock::max());
    let peripherals = esp_hal::init(config);
    let was_second_core_on = second_core::stop();
    if was_second_core_on {
        defmt::info!("the second core was left on");
    }
    // First, so that whatever goes wrong after this, a restart helps.
    #[cfg(feature = "trial-boot")]
    let trial = trial::start(peripherals.FLASH, peripherals.RTC_TIMER, was_second_core_on);
    Stage::Memory.begin();
    memory::init(peripherals.PSRAM);
    Stage::Scheduler.begin();
    let timer = TimerGroup::new(peripherals.TIMG0).timer0;
    esp_rtos::start(timer, peripherals.FROM_CPU_INTR0);

    let parts = ui::Parts {
        i2c: peripherals.I2C0,
        sda: peripherals.GPIO8,
        scl: peripherals.GPIO9,
        lcd_cam: peripherals.LCD_CAM,
        dma: peripherals.DMA_CH0,
        pins: panel_pins!(peripherals),
        interrupt: peripherals.GPIO4,
    };
    let config = Config {
        dashboard: option_env!("HA_DASHBOARD").unwrap_or("default").into(),
        width_dp: WIDTH as u32,
        height_dp: HEIGHT as u32,
        ..Config::default()
    };
    Stage::SecondCore.begin();
    static STACK: ConstStaticCell<Stack<STACK_BYTES>> = ConstStaticCell::new(Stack::new());
    esp_rtos::start_second_core(
        peripherals.CPU_CTRL,
        peripherals.FROM_CPU_INTR1,
        STACK.take(),
        move || {
            static EXECUTOR: StaticCell<Executor> = StaticCell::new();
            EXECUTOR.init(Executor::new()).run(|spawner| {
                if let Ok(panel) = ui::run(parts, config) {
                    spawner.spawn(panel);
                }
            })
        },
    );

    #[cfg(feature = "trial-boot")]
    {
        if let Ok(beat) = trial::beat() {
            spawner.spawn(beat);
        }
        for line in trial.lines() {
            say(&line).await;
            Timer::after_secs(10).await;
        }
    }

    let server = option_env!("HA_URL").and_then(Server::parse);
    let (Some(server), Some(token)) = (server, option_env!("HA_TOKEN")) else {
        return say("built without an http:// HA_URL and an HA_TOKEN").await;
    };
    say("joining Wi-Fi").await;
    Stage::Join.begin();
    let joined = wifi::join(spawner, peripherals.WIFI);
    // It waits for an address for as long as it takes. A trial doesn't.
    #[cfg(feature = "trial-boot")]
    let joined = async {
        match with_timeout(trial::JOIN, joined).await {
            Ok(Err(error)) => trial::stop(format_args!("Wi-Fi: {error:?}")),
            Ok(joined) => joined,
            Err(_) => trial::stop(format_args!("no address from Wi-Fi in {:?}", trial::JOIN)),
        }
    };
    match joined.await {
        Ok(stack) => {
            Stage::Serve.begin();
            say("").await;
            net::run(stack, server, token).await
        }
        Err(wifi::Error::NoCredentials) => say(&wifi::Error::NoCredentials.to_string()).await,
        Err(error) => {
            // The access point may be starting too, after a power cut.
            defmt::warn!("Wi-Fi: {}", error);
            say(&alloc::format!("Wi-Fi: {error}")).await;
            Timer::after_secs(10).await;
            software_reset()
        }
    }
}

async fn say(line: &str) {
    NEWS.send(News::Say(String::from(line))).await;
}
