//! The panel task: touches, live values and drawing. It has the second core to itself.
use embassy_time::{Duration, Instant, with_timeout};
use embedded_graphics::pixelcolor::Rgb565;
use esp_hal::peripherals::{DMA_CH0, GPIO4, GPIO8, GPIO9, I2C0, LCD_CAM};
use esp32s3_touch_lcd_7::board::Lcd7;
use esp32s3_touch_lcd_7::panel::Pins;
use esp32s3_touch_lcd_7::screen::Screen;
use esp32s3_touch_lcd_7::touch::Touch;
use rc_device::Board;
use rc_device::rc_player::NextFrame;
use terrazzo_wall_client::{Config, Method, Step};
use terrazzo_wall_panel::WallPanel;

use crate::net::{GIVE_UP, NEWS, News, REQUESTS};
use crate::stage::Stage;

/// How often to look for a finger, which is as often as the controller does.
const TOUCH: Duration = Duration::from_millis(10);

/// What the panel is wired to.
pub(crate) struct Parts {
    pub(crate) i2c: I2C0<'static>,
    pub(crate) sda: GPIO8<'static>,
    pub(crate) scl: GPIO9<'static>,
    pub(crate) lcd_cam: LCD_CAM<'static>,
    pub(crate) dma: DMA_CH0<'static>,
    pub(crate) pins: Pins,
    pub(crate) interrupt: GPIO4<'static>,
}

/// Turns the screen on. Its interrupts are then this core's.
#[expect(
    clippy::expect_used,
    reason = "a panel without its screen or touch can't say so, and can't go on"
)]
async fn board(parts: Parts) -> Lcd7 {
    let Parts {
        i2c,
        sda,
        scl,
        lcd_cam,
        dma,
        pins,
        interrupt,
    } = parts;
    Stage::Screen.begin();
    let mut screen = Screen::new(i2c, sda, scl, lcd_cam, dma, pins)
        .await
        .expect("the screen turns on");
    Stage::Touch.begin();
    let touch = Touch::new(&mut screen.i2c, &mut screen.expander, interrupt)
        .await
        .expect("the touch controller starts");
    Stage::Frames.begin();
    Lcd7::new(screen, touch).expect("PSRAM holds two frames")
}

/// Runs the panel.
#[embassy_executor::task]
pub(crate) async fn run(parts: Parts, config: Config) {
    let mut board = board(parts).await;
    let mut panel = WallPanel::<Rgb565>::new(config);
    // Whether a request is being made, and can be given up for a tap.
    let mut asking: Option<Method> = None;
    let mut ask_at = Instant::now();
    let mut is_unshown = false;
    Stage::Draw.begin();
    loop {
        #[cfg(feature = "trial-boot")]
        crate::trial::alive();
        while let Some(touch) = board.touch() {
            panel.touch(touch);
        }

        let time = board.time();
        let age = if is_unshown { 0 } else { board.frame_age() };
        let (target, fonts) = board.canvas();
        let Ok(frame) = panel.draw(time, target, fonts, age);
        is_unshown |= frame.is_drawn;
        if is_unshown {
            match board.flush() {
                Ok(()) => is_unshown = false,
                Err(error) => defmt::warn!("{}", error),
            }
        }

        match asking {
            // Its answer isn't lost: the next poll asks from the same place.
            Some(Method::Get) if panel.is_post_waiting() => GIVE_UP.signal(()),
            Some(_) => {}
            None if panel.is_post_waiting() || Instant::now() >= ask_at => match panel.step() {
                Step::Request(request) => {
                    asking = Some(request.method);
                    REQUESTS.send(request).await;
                }
                Step::WaitMs(ms) => {
                    ask_at = Instant::now().saturating_add(Duration::from_millis(ms.into()));
                }
            },
            None => {}
        }

        let wait = match frame.next {
            NextFrame::Now => Duration::MIN,
            NextFrame::In(ms) => TOUCH.min(Duration::from_millis(ms.into())),
            NextFrame::Idle => TOUCH,
        };
        match with_timeout(wait, NEWS.receive()).await {
            Ok(News::Say(line)) => panel.say(&line),
            Ok(News::Answer(request, answer)) => {
                asking = None;
                match answer {
                    Ok((status, body)) => {
                        panel.say("");
                        panel.handle(&request, status, &body);
                    }
                    Err(error) => {
                        panel.say(&alloc::format!("{error}"));
                        panel.handle(&request, 0, &[]);
                    }
                }
            }
            Ok(News::GivenUp) => asking = None,
            Err(_) => {}
        }
    }
}
