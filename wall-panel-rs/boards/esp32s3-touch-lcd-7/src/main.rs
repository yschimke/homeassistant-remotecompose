//! Terrazzo's wall panel on a Waveshare ESP32-S3-Touch-LCD-7.
//!
//! The first core runs the radio and makes the requests, and the second draws and follows the
//! finger, so a long frame holds up neither Wi-Fi nor an answer. A tap drops the poll Home
//! Assistant is holding, is posted, and the poll is asked again.
//!
//! While somebody watches the panel in Terrazzo's app, what is on its glass goes to Home Assistant as
//! it changes, between the other requests.
//!
//! After a restart it shows its last pages from flash until Home Assistant answers, in the card style
//! that was picked on it, and with the bar if that was to stay: see `keep.rs`.
//!
//! With the key, the panel can be looked at, restarted and updated over the network: see
//! `remote.rs`, and `life.rs` for how it stays that way when a build goes wrong.
//!
//! Everything it needs to know is in the build's environment:
//!
//! | Variable | |
//! |---|---|
//! | `WIFI_TEST_SSID`, `WIFI_TEST_PASSWORD` | The network. |
//! | `PANEL_KEY` | The key, 32 characters or more. Without it, there are no updates over the network. |
//! | `HA_URL` | Home Assistant, as `http[s]://<name or address>[:<port>]`. Without it, a made-up home. |
//! | `HA_TOKEN` | A long-lived access token |
//! | `HA_DASHBOARD` | A dashboard's `url_path`. Without it, the default one. |
//! | `PANEL_STYLE` | The card style until one is picked on the panel, such as `ev-dash`. Without it, `home-assistant`. The README says which suit a panel. |
//! | `PANEL_KEEPS_BAR` | Set, the bar stays below the cards until its pin is tapped on the panel. |
//! | `PANEL_SCALE` | How large to draw: `2` is twice the size, with half as much across and down, and `1.5` works too. Without it, 1. Home Assistant can set another. Build it with `--no-default-features --features fonts-any`, as `image.sh` does, or large text is in the plain font. |
//! | `PANEL_FONT_SCALE` | How much larger to draw text, on top of `PANEL_SCALE`: `1.33333` with a scale of `1.5` is twice its size. Without it, 1. Home Assistant can set another. |
//! | `HA_IS_MADE_UP` | Set, nothing in that Home Assistant is real, so the panel takes taps from the network. |
//! | `PANEL_DEMO` | Set, the panel shows the public demo, whatever the three before say. |
//! | `PANEL_VERSION` | What the build calls itself. |
//! | `PANEL_NAME` | What Home Assistant calls the panel until it gets a name there. Without it, `Wall panel`. |
//! | `PANEL_WAITS_FOR_WIFI` | Set, the made-up home waits for the network, or 10 seconds. |
//!
//! The firmware has the key, the token and the password in it in plain text. Don't share a build.
//!
//! What it doesn't do:
//!
//! - `https` for its own server, or for a Home Assistant whose certificate isn't Let's Encrypt's. So
//!   the key crosses the network as it is, and the token does with an `http` address: use those on a
//!   network you trust.
//! - Signing in with a name and a password, but for the demo's.
//! - Names that end in `.local`, or answers in chunks, which some proxies send.
//! - Answers over 512 KB. The screen says so.
//! - The time of day. Nothing sets the clock, so a design that shows it is wrong.
//! - Cameras, fonts of a design's own, and dimming.
#![no_std]
#![no_main]
#![feature(asm_experimental_arch)]
extern crate alloc;

mod ahead;
#[cfg(feature = "bench")]
mod bench;
#[cfg(feature = "bench-at-start")]
mod cases;
mod census;
#[cfg(feature = "code-in-psram")]
mod code;
mod fed;
mod glitches;
mod keep;
mod life;
mod memory;
mod net;
mod remote;
mod second_core;
mod stage;
mod tls;
mod touches;
mod ui;
mod wifi;

use alloc::boxed::Box;
use alloc::format;
use alloc::string::String;

use embassy_executor::Spawner;
use embassy_futures::join::join;
use esp_hal::clock::CpuClock;
use esp_hal::efuse;
use esp_hal::system::Stack;
use esp_hal::timer::timg::TimerGroup;
use esp_rtos::embassy::Executor;
use esp32s3_touch_lcd_7::panel::{HEIGHT, WIDTH, give_way};
use esp32s3_touch_lcd_7::panel_pins;
use static_cell::{ConstStaticCell, StaticCell};
use terrazzo_wall_client::{Config, Identity};
use terrazzo_wall_remote::Key;
use terrazzo_wall_slots::record::Mode;

use life::Life;
use net::{NEWS, News};
use stage::Stage;

/// The second core's stack. Drawing recurses into a design's layout.
const STACK_BYTES: usize = 64 * 1024;
/// How many pixels a dp is.
const SCALE: f32 = match option_env!("PANEL_SCALE") {
    Some(number) => scale(number),
    None => 1.0,
};

/// How much larger text is, on top of that.
const FONT_SCALE: f32 = match option_env!("PANEL_FONT_SCALE") {
    Some(number) => scale(number),
    None => 1.0,
};

/// Reads a scale such as `2` or `1.5`, so that one which is no number stops the build.
const fn scale(number: &str) -> f32 {
    let mut left = number.as_bytes();
    let (mut digits, mut divisor) = (0.0, 1.0);
    let mut is_fraction = false;
    while let [first, rest @ ..] = left {
        left = rest;
        if *first == b'.' && !is_fraction {
            is_fraction = true;
            continue;
        }
        assert!(first.is_ascii_digit(), "a scale is a number such as 1.5");
        digits = digits * 10.0 + first.wrapping_sub(b'0') as f32;
        if is_fraction {
            divisor *= 10.0;
        }
    }
    let scale = digits / divisor;
    assert!(scale >= 0.5 && scale <= 8.0, "a scale is from 0.5 to 8");
    scale
}

esp_bootloader_esp_idf::esp_app_desc!();

#[esp_rtos::main]
async fn main(spawner: Spawner) {
    rtt_target::rtt_init_defmt!();
    let config = esp_hal::Config::default().with_cpu_clock(CpuClock::max());
    let peripherals = esp_hal::init(config);
    let was_second_core_on = second_core::stop();
    // First, so that whatever goes wrong after this, a restart helps.
    let life = life::start(peripherals.FLASH, peripherals.RTC_TIMER, was_second_core_on);
    let mode = life.start.mode;
    Stage::Memory.begin();
    memory::init((mode == Mode::Normal).then_some(peripherals.PSRAM));
    Stage::Scheduler.begin();
    let timer = TimerGroup::new(peripherals.TIMG0).timer0;
    esp_rtos::start(timer);
    if let Ok(beat) = life::beat(mode, life.began) {
        spawner.spawn(beat);
    }

    static LIFE: StaticCell<Life> = StaticCell::new();
    let life: &'static Life = LIFE.init(life);
    if mode == Mode::Normal {
        let kept = keep::read(life).await;
        let picked = keep::read_choice(life).await;
        let parts = ui::Parts {
            i2c: peripherals.I2C0,
            sda: peripherals.GPIO8,
            scl: peripherals.GPIO9,
            lcd_cam: peripherals.LCD_CAM,
            dma: peripherals.DMA_CH0,
            copy_dma: peripherals.DMA_CH1,
            pins: panel_pins!(peripherals),
            interrupt: peripherals.GPIO4,
        };
        let config = Config {
            dashboard: option_env!("HA_DASHBOARD").unwrap_or("default").into(),
            style: picked
                .style
                .or(option_env!("PANEL_STYLE"))
                .unwrap_or("home-assistant")
                .into(),
            width: WIDTH as u32,
            height: HEIGHT as u32,
            scale: SCALE,
            font_scale: FONT_SCALE,
            keeps_bar: picked
                .keeps_bar
                .unwrap_or(option_env!("PANEL_KEEPS_BAR").is_some()),
            set_up: picked.set_up.unwrap_or_default(),
            identity: Some(identity()),
            ..Config::default()
        };
        let last_run = life.trouble();
        Stage::SecondCore.begin();
        static STACK: ConstStaticCell<Stack<STACK_BYTES>> = ConstStaticCell::new(Stack::new());
        esp_rtos::start_second_core(
            peripherals.CPU_CTRL,
            second_core::fill(STACK.take()),
            move || {
                second_core::started();
                static EXECUTOR: StaticCell<Executor> = StaticCell::new();
                EXECUTOR.init(Executor::new()).run(|spawner| {
                    if let Ok(panel) = ui::run(parts, config, last_run, kept) {
                        spawner.spawn(panel);
                    }
                })
            },
        );
    }

    if mode == Mode::Normal {
        touches::start(peripherals.FROM_CPU_INTR3);
        // The second core keeps the screen going, and needs PSRAM to itself when that falls behind.
        give_way(peripherals.FROM_CPU_INTR2);
    }
    if mode == Mode::Normal
        && let Ok(keep) = keep::write(life)
    {
        spawner.spawn(keep);
    }
    if mode == Mode::Normal
        && let Ok(keep) = keep::write_choice(life)
    {
        spawner.spawn(keep);
    }

    Stage::Join.begin();
    let stack = match wifi::start(spawner, peripherals.WIFI) {
        Ok(stack) => stack,
        // The sample still shows without a network, and `wifi` has the screen say why.
        Err(problem) if mode == Mode::Normal => {
            return memory::as_home(serve_screen(None, problem)).await;
        }
        Err(_) => return,
    };
    if let Ok(watch) = life::watch_network(stack, mode) {
        spawner.spawn(watch);
    }
    if let Some(key) = option_env!("PANEL_KEY").and_then(Key::new) {
        for _ in 0..remote::CALLERS {
            if let Ok(serve) = remote::serve(stack, key, life) {
                spawner.spawn(serve);
            }
        }
    }
    let online = async {
        stack.wait_config_up().await;
        Stage::Serve.begin();
    };
    match mode {
        Mode::Normal => {
            let screen = serve_screen(Some(stack), "joining Wi-Fi");
            join(online, memory::as_home(screen)).await;
        }
        Mode::Safe => online.await,
    }
}

/// Who this panel is to Home Assistant: by its chip's address, so that an update changes nothing.
fn identity() -> Identity {
    let mut id = String::from("esp32s3-");
    for byte in efuse::base_mac_address().as_bytes() {
        id.push_str(&format!("{byte:02x}"));
    }
    Identity {
        id,
        name: option_env!("PANEL_NAME").unwrap_or("Wall panel").into(),
        model: "ESP32-S3-Touch-LCD-7".into(),
        version: life::VERSION.into(),
    }
}

/// Gets the screen its answers. `waiting` is what to say while there is no network.
async fn serve_screen(stack: Option<embassy_net::Stack<'static>>, waiting: &str) {
    let home = match net::home() {
        None => net::run_sample(stack).await,
        Some(Err(why)) => return say(why).await,
        Some(Ok(home)) => home,
    };
    say(waiting).await;
    if let Some(stack) = stack {
        stack.wait_config_up().await;
        say("").await;
        let (mut incoming, mut outgoing) = ([0; net::INCOMING], [0; net::OUTGOING]);
        let main = net::run(net::Lane::Main, stack, home, &mut incoming, &mut outgoing);
        let beside = net::home().and_then(Result::ok);
        // It is 10 KB, so not in internal memory.
        let beside = Box::pin(net::run_reports(stack, beside));
        join(main, beside).await;
    }
}

async fn say(line: &str) {
    NEWS.send(News::Say(String::from(line))).await;
}
