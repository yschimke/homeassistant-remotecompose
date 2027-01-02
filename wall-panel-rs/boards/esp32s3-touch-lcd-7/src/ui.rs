//! The panel task: touches, live values and drawing. It has the second core to itself.
use alloc::string::String;
use allocator_api2::vec::Vec;
use embassy_futures::select::{Either, select};
use embassy_time::{Duration, Instant, Timer, with_timeout};
use embedded_graphics::draw_target::DrawTarget as _;
use embedded_graphics::geometry::Size;
use embedded_graphics::pixelcolor::{Rgb565, RgbColor as _};
use esp_alloc::ExternalMemory;
use esp_hal::peripherals::{DMA_CH0, DMA_CH1, GPIO4, GPIO8, GPIO9, I2C0, LCD_CAM};
use esp32s3_touch_lcd_7::board::Lcd7;
use esp32s3_touch_lcd_7::panel::{Pins, WIDTH};
use esp32s3_touch_lcd_7::screen::Screen;
use esp32s3_touch_lcd_7::touch::Touch;
use portable_atomic::Ordering::Relaxed;
use rc_device::rc_player::{NextFrame, TouchEvent, TouchPhase};
use rc_device::{Board, MonoFonts};
use terrazzo_wall_client::{Config, Method, Request, Saver, Step};
use terrazzo_wall_frames::{Finger, Sender};
use terrazzo_wall_panel::{PanelFonts, WallPanel};
use terrazzo_wall_remote::{CardError, Display, LeftOut, Slip, Trouble};
use terrazzo_wall_slots::screen::{Screen as Watched, Seen};

use crate::ahead::Spares;
use crate::fed;
use crate::glitches::Glitches;
use crate::keep::{self, Pages};
use crate::life::{self, STEADY};
use crate::log;
use crate::memory;
use crate::net::{self, GIVE_UP, NEWS, News, REPORTS, REQUESTS, WHERE};
use crate::remote::{self, ASKS, Ask, DONE, Done, Shown};
use crate::second_core;
use crate::stage::Stage;
use crate::touches;
use crate::wifi;

/// How often to look whether a finger did something.
const TOUCH: Duration = Duration::from_millis(10);
/// How often to tell the panel's own server what is on.
const TELL: Duration = Duration::from_millis(500);
/// When the made-up home has given all it has.
#[cfg(feature = "bench-at-start")]
const FETCHED: Duration = Duration::from_secs(2);
/// Nothing has moved for this long before the screens beside this one are drawn ahead.
const STILL: Duration = Duration::from_millis(300);
/// How many rows of the frame on the glass are copied to the other one at a time, and how long the
/// PSRAM is left to the screen after that. Each has less than 1 ms of its rows ready, and a copy of all
/// at once took the PSRAM for 35. In all, it is done in about a tenth of a second.
const ROWS: usize = 8;
const PAUSE: Duration = Duration::from_millis(1);
/// How long joining Wi-Fi takes when all is well, at most.
const JOIN: Duration = Duration::from_secs(10);

/// How often what is on the glass is looked at for somebody who watches from afar, at most.
const WATCH: Duration = Duration::from_millis(100);
/// How much PSRAM there has to be for that. A few hundred KB of it are taken for a moment.
const WATCH_BYTES: usize = 1024 * 1024;

/// What the panel is wired to.
pub(crate) struct Parts {
    pub(crate) i2c: I2C0<'static>,
    pub(crate) sda: GPIO8<'static>,
    pub(crate) scl: GPIO9<'static>,
    pub(crate) lcd_cam: LCD_CAM<'static>,
    pub(crate) dma: DMA_CH0<'static>,
    pub(crate) copy_dma: DMA_CH1<'static>,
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
        copy_dma,
        pins,
        interrupt,
    } = parts;
    Stage::Screen.begin();
    let mut screen = Screen::new(i2c, sda, scl, lcd_cam, dma, copy_dma, pins)
        .await
        .expect("the screen turns on");
    Stage::Touch.begin();
    let touch = Touch::new(&mut screen.i2c, &mut screen.expander, interrupt)
        .await
        .expect("the touch controller starts");
    Stage::Frames.begin();
    Lcd7::new(screen, touch).expect("PSRAM holds two frames")
}

/// Runs the panel. `last_run` is what went wrong with the last one, if anything did, and `kept` the
/// pages it saved.
#[embassy_executor::task]
pub(crate) async fn run(parts: Parts, config: Config, last_run: String, kept: Option<Pages>) {
    let mut board = board(parts).await;
    if let Some(reader) = board.take_touch() {
        touches::READER.signal(reader);
    }
    {
        // What of a draw is only writing pixels: each one starts with this.
        let begun = Instant::now();
        let Ok(()) = board.canvas().0.clear(Rgb565::BLACK);
        log!(
            "screen: filling it takes {} ms",
            begun.elapsed().as_millis()
        );
    }
    let mut panel = WallPanel::<Rgb565>::new(config);
    let mut scales = panel.scales();
    let mut fonts = PanelFonts::for_scale(MonoFonts, scales[0], scales[1]);
    panel.set_clock(|| Instant::now().as_millis());
    panel.set_free(memory::free_psram);
    panel.set_slides(true);
    let mut saver = Saver::new(WHERE);
    if let Some(Pages { text, designs }) = kept {
        let is_shown = memory::home(|| panel.restore(&mut saver, &text, &designs));
        log!("saved pages: shown: {is_shown}");
    }
    // Whether a request is being made, and can be given up for a tap.
    let mut asking: Option<Method> = None;
    // And a report beside that. There is one report at a time, here or there.
    let mut is_reporting = false;
    let mut ask_at = Instant::now();
    let mut is_unshown = false;
    let mut spares = Spares::default();
    let mut slid = None;
    // Since when, and how many places there were.
    let mut slide_began = Instant::now();
    let mut places = 0_u32;
    let mut still_since = Instant::now();
    let mut is_down = false;
    let mut pressed_at = None;
    #[cfg(feature = "bench-at-start")]
    let mut is_timed = false;
    let mut tapped = Tapped::default();
    let mut told_at = None;
    let mut told = Told::default();
    let mut times = Times::default();
    let began = Instant::now();
    let mut trouble = Trouble {
        last_run,
        ..Trouble::default()
    };
    let mut glass = Glass::new();
    let mut watcher = Watcher::default();
    let mut glitches = Glitches::new();
    // What the host says. Trouble goes before it.
    let mut host = String::new();
    Stage::Draw.begin();
    loop {
        life::alive();
        glitches.worked();
        while let Some(seen) = touches::take() {
            is_down = !matches!(seen.touch.phase, TouchPhase::Up | TouchPhase::Cancel);
            keep::touched(is_down);
            still_since = Instant::now();
            watcher.touched(is_down, seen.touch.x, seen.touch.y);
            glitches.touched(seen.at, is_down);
            panel.touch_at(seen.touch, seen.at);
            if seen.touch.phase == TouchPhase::Down {
                pressed_at = seen.at;
            }
        }
        // It takes up to a refresh for it to reach the glass from there.
        let time = board.time();
        let Ok(is_marked) = memory::home(|| panel.mark(time, board.shown(), &fonts));
        if is_marked {
            watcher.is_new = true;
            glitches.marked();
            if let Some(at) = pressed_at.take() {
                let ms = time.monotonic_ms.saturating_sub(at);
                log!("touch: marked {ms} ms after it began");
            }
        }
        if let Some(style) = panel.picked_style() {
            log!("card style: {style} from now on");
            keep::STYLE.signal(style);
            // The pages in flash are in the last one, and aren't shown in this one.
            saver.hurry();
        }
        if let Some(stays) = panel.picked_bar() {
            log!("bar: stays: {stays}");
            keep::BAR.signal(stays);
            // The pages in flash are of another height.
            saver.hurry();
        }

        if let Some(set_up) = panel.set_up() {
            log!("set in Home Assistant: {set_up:?}");
            keep::SET_UP.signal(set_up);
            saver.hurry();
        }
        if scales != panel.scales() {
            scales = panel.scales();
            fonts = PanelFonts::for_scale(MonoFonts, scales[0], scales[1]);
        }

        // While two screens are side by side, both frames stay as they are, and so does all else.
        let slide = panel.slide(board.time());
        if let Some(slide) = slide {
            if slid != Some(slide) {
                // Until the next refresh.
                spares.slide(slide, &mut board);
                if slid.replace(slide).is_none() {
                    slide_began = Instant::now();
                    places = 0;
                }
                places = places.saturating_add(1);
            }
            still_since = Instant::now();
            glitches.worked();
            Timer::after(PAUSE).await;
            glitches.rested();
            continue;
        }
        if slid.take().is_some() {
            let ms = slide_began.elapsed().as_millis();
            log!("swipe: {places} places in {ms} ms");
        }

        let is_turned = spares.turned(&mut panel, &mut board);
        let time = board.time();
        let age = match () {
            () if is_turned => 1,
            () if is_unshown => 0,
            () => board.frame_age(),
        };
        // A frame that is still to be shown is drawn to its end.
        panel.set_touched(if is_unshown {
            || false
        } else {
            touches::is_pressed
        });
        let target = board.canvas().0;
        let begun = Instant::now();
        let Ok(frame) = panel.draw(time, target, &fonts, age);
        if frame.is_drawn {
            times.take(begun.elapsed());
        } else if is_turned {
            // It was drawn before, and is new on the screen all the same.
            times.frames = times.frames.wrapping_add(1);
        }
        if let Some(problem) = panel.picture_problem() {
            log!("{problem}");
        }
        if let Some(picture) = panel.decoded_picture() {
            let (Size { width, height }, ms) = (picture.size, picture.ms);
            let used = second_core::stack().map_or(0, |stack| stack.most_used);
            log!(
                "picture {}: {width}x{height} in {ms} ms, stack used: {used}",
                picture.id
            );
        }
        is_unshown |= frame.is_drawn || is_turned;
        if is_unshown {
            match board.flush() {
                Ok(()) => {
                    is_unshown = false;
                    let Ok(()) = panel.swapped(board.canvas().0);
                    if !cfg!(feature = "draw-on-demand") {
                        spares.keep_gone(&mut panel, &mut board);
                    }
                    glass.taken();
                    watcher.is_new = true;
                    tapped.shown();
                    glitches.shown(&panel, &mut board);
                }
                Err(error) => glass.missed(&error),
            }
        }
        if !is_unshown {
            panel.shown(Instant::now().as_millis());
        }
        // Later than the first frame, so that all of the screens are here.
        #[cfg(feature = "bench-at-start")]
        if !is_timed && !is_unshown && panel.is_playing() && began.elapsed() > FETCHED {
            is_timed = true;
            // As with a network, when drawing has internal memory too.
            memory::share();
            memory::crowd();
            crate::cases::run(&mut panel, &mut board, &fonts, &mut spares, scales[0]);
        }

        if !is_unshown {
            watcher.look(&mut panel, &mut board);
        }
        if told_at.is_none_or(|at: Instant| at.elapsed() >= TELL) {
            told_at = Some(Instant::now());
            let age = began.elapsed();
            trouble.network = if age > JOIN {
                wifi::problem()
            } else {
                wifi::lasting_problem()
            };
            if age > STEADY {
                trouble.last_run.clear();
            }
            let line = trouble.line(age.as_millis());
            panel.say(if line.is_empty() { &host } else { &line });
            let shown = Shown {
                display: Some(glass.look(&mut board)),
                ..shown(&panel, &times)
            };
            told.tell(&shown);
            glitches.tell(shown.display.as_ref());
            remote::show(shown);
            save(&mut saver, &panel);
        }

        // The poll stays, as this goes beside it.
        if asking == Some(Method::Get)
            && net::takes_reports()
            && let Some(report) = panel.report_beside()
        {
            is_reporting = true;
            REPORTS.send(report).await;
        }
        tapped.waits(panel.is_waiting());
        match asking {
            // Its answer isn't lost: the next poll asks from the same place.
            // None is held while somebody watches, and then there is a frame on the same connection.
            Some(Method::Get) if panel.is_waiting() && !panel.client().is_watched() => {
                GIVE_UP.signal(());
            }
            Some(_) => {}
            None if panel.is_waiting() || Instant::now() >= ask_at => match panel.step() {
                Step::Request(request) => {
                    asking = Some(request.method);
                    // A wait was for what the panel has left since: ask on after this answer.
                    ask_at = Instant::now();
                    if !request.is_report() {
                        tapped.asks(request.method);
                    }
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
        // A step takes about as long as a frame, so not while a finger may want one.
        if frame.is_drawn {
            still_since = Instant::now();
        }
        let may_prepare = !cfg!(feature = "draw-on-demand")
            && !is_down
            && !panel.is_marked()
            && still_since.elapsed() > STILL;
        let mut is_evening = false;
        if may_prepare {
            is_evening = board.even_out_rows(ROWS);
        }
        if is_down || is_evening {
            panel.screen_busy();
        }
        if may_prepare && !is_evening {
            let is_ready = !spares.prepare(&mut panel, &mut board, &fonts);
            if is_ready {
                // In PSRAM, as it is let go at once.
                memory::home(|| panel.check());
            }
        }
        let wait = if is_evening { wait.min(PAUSE) } else { wait };
        glitches.worked();
        let news = with_timeout(wait, select(NEWS.receive(), ASKS.receive())).await;
        glitches.rested();
        let Ok(news) = news else {
            continue;
        };
        match news {
            Either::First(News::Say(line)) => host = line,
            Either::First(News::Answer(request, answer)) => {
                // The answer to a report beside it says nothing of what is asked here: by now that may be
                // a tap, which mustn't be given up as a poll may.
                if request.is_report() && is_reporting {
                    is_reporting = false;
                } else {
                    asking = None;
                }
                match answer {
                    Ok(answer) => {
                        host.clear();
                        tapped.answered(&request, answer.status);
                        panel.handle_in(&request, answer.status, &answer.body, |keep| {
                            memory::home(keep);
                        });
                    }
                    Err(error) => {
                        host = error;
                        panel.handle_in(&request, 0, &[], |keep| memory::home(keep));
                    }
                }
            }
            Either::First(News::GivenUp) => asking = None,
            Either::Second((number, ask)) => {
                let is_rest = matches!(ask, Ask::Rest);
                let is_send = matches!(ask, Ask::Send);
                if matches!(ask, Ask::Tap { .. }) {
                    glitches.touched(None, true);
                    glitches.touched(None, false);
                }
                #[cfg(feature = "bench")]
                let is_bench = matches!(ask, Ask::Bench);
                let done = obey(ask, &mut panel, &mut board);
                // Nobody waits for the last one any more, if it's still there.
                let _ = DONE.try_receive();
                let _ = DONE.try_send((number, done));
                if is_rest {
                    remote::rest();
                }
                if is_send {
                    fed::send();
                }
                #[cfg(feature = "bench")]
                if is_bench {
                    crate::bench::run(&mut panel, &mut board, &fonts);
                }
            }
        }
    }
}

/// Has the first view written to flash, if it's time to.
fn save(saver: &mut Saver, panel: &WallPanel<Rgb565>) {
    // A build that may not stay leaves what the one before it saved.
    if life::is_on_trial() {
        return;
    }
    if keep::HAS_FAILED.swap(false, Relaxed) {
        saver.failed();
    }
    let now = Instant::now().as_millis();
    if let Some(save) = memory::home(|| saver.next(panel.client(), now))
        && keep::SAVES.try_send(save).is_err()
    {
        saver.failed();
    }
}

/// Does what came over the network, as a finger would.
fn obey(ask: Ask, panel: &mut WallPanel<Rgb565>, board: &mut Lcd7) -> Done {
    match ask {
        Ask::Rest | Ask::Send => {}
        #[cfg(feature = "bench")]
        Ask::Bench => {}
        Ask::Page { forward } => panel.page(forward),
        Ask::Dashboard(path) => {
            if !panel.switch_dashboard(&path) {
                return Done::No;
            }
        }
        Ask::Tap { x, y } => {
            for phase in [TouchPhase::Down, TouchPhase::Up] {
                let (x, y) = (x.into(), y.into());
                panel.touch(TouchEvent { phase, x, y });
            }
        }
        Ask::Frame => {
            let mut frame = Vec::new_in(ExternalMemory);
            let pixels = board.shown().pixels();
            if frame.try_reserve_exact(pixels.len()).is_err() {
                return Done::No;
            }
            frame.extend_from_slice(pixels);
            return Done::Frame(frame);
        }
    }
    Done::Yes
}

/// Sends what is on the glass to somebody who watches it from afar.
#[derive(Default)]
struct Watcher {
    sender: Sender,
    is_sending: bool,
    /// The glass has another picture than was looked at last.
    is_new: bool,
    finger: Option<Finger>,
    /// It is up again, which is told after where it was: a tap can be shorter than a look.
    is_up: bool,
    looked_at: Option<Instant>,
}

impl Watcher {
    fn touched(&mut self, is_down: bool, x: f32, y: f32) {
        self.is_up = !is_down;
        if is_down {
            self.finger = Some((x as u16, y as u16));
        }
        self.is_new = true;
    }

    fn look(&mut self, panel: &mut WallPanel<Rgb565>, board: &mut Lcd7) {
        if let Some((status, body)) = net::POSTED.try_take() {
            self.is_sending = false;
            self.sender.sent(panel.posted(status, &body));
            // There may be more rows than went with it.
            self.is_new = true;
        }
        if self.is_sending {
            return;
        }
        if !panel.client().is_watched() {
            if self.looked_at.take().is_some() {
                self.sender = Sender::default();
            }
            return;
        }
        let is_first = self.looked_at.is_none();
        if !(is_first || self.is_new)
            || self.looked_at.is_some_and(|at| at.elapsed() < WATCH)
            || !memory::has_psram(WATCH_BYTES)
        {
            return;
        }
        self.looked_at = Some(Instant::now());
        self.is_new = false;
        let Some(path) = panel.client().frames_path() else {
            return;
        };
        let pixels = board.shown().pixels();
        let frame = memory::home(|| self.sender.take(pixels, WIDTH as u16, self.finger));
        if self.is_up && self.finger.take().is_some() {
            self.is_new = true;
        }
        if let Some(frame) = frame {
            // There is room: the last one has been posted.
            self.is_sending = net::FRAMES.try_send((path, frame)).is_ok();
            if !self.is_sending {
                self.sender.sent(false);
            }
        }
    }
}

/// How long a tap takes to show, for the log.
#[derive(Default)]
struct Tapped {
    at: Option<Instant>,
    /// Home Assistant has done what it asks.
    is_done: bool,
    /// What has changed since is about to be drawn.
    is_known: bool,
}

impl Tapped {
    /// Whether there is something to ask at once, as after a tap.
    fn waits(&mut self, is_waiting: bool) {
        if is_waiting && self.at.is_none() {
            self.at = Some(Instant::now());
        }
    }

    fn asks(&mut self, method: Method) {
        // It was another dashboard that couldn't wait, not a tap.
        if method == Method::Get && !self.is_done {
            self.at = None;
        }
    }

    fn answered(&mut self, request: &Request, status: u16) {
        let Some(at) = self.at else {
            return;
        };
        if request.is_report() {
            return;
        }
        if request.method == Method::Post {
            log!("tap: status {status} after {} ms", at.elapsed().as_millis());
            self.is_done = status == 200;
            if !self.is_done {
                self.at = None;
            }
        } else if request.is_poll() && self.is_done {
            self.is_known = true;
        }
    }

    /// A frame is on the screen.
    fn shown(&mut self) {
        if let Some(at) = self.at.filter(|_| self.is_known) {
            log!("tap: on the screen after {} ms", at.elapsed().as_millis());
            *self = Self::default();
        }
    }
}

/// Whether the glass gets its picture.
struct Glass {
    screen: Watched,
    display: Display,
    /// Drawn pictures in a row that it didn't take.
    missed: u32,
}

impl Glass {
    fn new() -> Self {
        Self {
            screen: Watched::new(Instant::now().as_millis()),
            display: Display::default(),
            missed: 0,
        }
    }

    /// Prints only the first in a row: the log has room for little, and what came before it matters.
    fn missed(&mut self, error: &impl core::fmt::Display) {
        if self.missed == 0 {
            log!("screen: {error}");
        }
        self.missed = self.missed.saturating_add(1);
        self.display.missed = self.display.missed.saturating_add(1);
    }

    fn taken(&mut self) {
        if self.missed > 0 {
            log!(
                "screen: it takes pictures again, after {} tries",
                self.missed
            );
            self.missed = 0;
        }
    }

    /// To be called every [`TELL`]. Ends the run if the glass has had no picture for long, as only a
    /// restart is left then, and a build on trial shouldn't stay.
    fn look(&mut self, board: &mut Lcd7) -> Display {
        let now = Instant::now().as_millis();
        let stats = board.take_stats();
        match self.screen.look(stats.refreshes, now) {
            Seen::Same => {}
            Seen::Stopped => log!("screen: no picture reaches the glass"),
            Seen::Back(ms) => log!("screen: it is back after {ms} ms"),
            Seen::Gone => life::stop(format_args!("the screen got no picture for 10 s")),
        }
        if stats.resyncs > 0 {
            if self.display.resyncs == 0 {
                log!("screen: the rows were out of step, and are put right");
            }
            self.display.resyncs = self.display.resyncs.saturating_add(stats.resyncs);
            self.display.resync_at_ms = now;
            if let Some(slip) = stats.slip {
                // The clock has 240 cycles a microsecond.
                let slip = Slip {
                    at_ms: now,
                    wait_us: slip.wait_cycles / 240,
                    at: slip.at,
                    from: slip.from,
                    copy_us: slip.refill_cycles / 240,
                };
                self.display.slips.rotate_right(1);
                if let Some(newest) = self.display.slips.first_mut() {
                    *newest = Some(slip);
                }
            }
        }
        let is_steady = self.screen.is_steady(now);
        life::screen(is_steady);
        self.display = Display {
            is_on: self.screen.is_on(),
            is_steady,
            stops: self.screen.stops,
            ..self.display
        };
        self.display
    }
}

#[derive(Default)]
struct Times {
    frames: u32,
    last: u32,
    slowest: u32,
}

/// What the log has about cards that aren't there.
#[derive(Default)]
struct Told {
    errors: alloc::vec::Vec<CardError>,
    left_out: alloc::vec::Vec<LeftOut>,
}

impl Told {
    /// Prints what is new.
    fn tell(&mut self, shown: &Shown) {
        if self.errors != shown.errors {
            for CardError { screen, error } in &shown.errors {
                log!("screen {screen} can't be shown: {error}");
            }
            self.errors.clone_from(&shown.errors);
        }
        if self.left_out != shown.left_out {
            for LeftOut { card, kind } in &shown.left_out {
                log!("card {card} is left out: there is no design for this {kind} card");
            }
            self.left_out.clone_from(&shown.left_out);
        }
    }
}

impl Times {
    fn take(&mut self, time: Duration) {
        self.frames = self.frames.wrapping_add(1);
        self.last = u32::try_from(time.as_millis()).unwrap_or(u32::MAX);
        self.slowest = self.slowest.max(self.last);
    }
}

fn shown(panel: &WallPanel<Rgb565>, times: &Times) -> Shown {
    let client = panel.client();
    let (at, count) = client.position();
    let errors = panel.errors().map(|(screen, error)| CardError {
        screen: screen.into(),
        error: error.into(),
    });
    let left_out = client.left_out().iter().map(|(card, kind)| LeftOut {
        card: card.clone(),
        kind: kind.clone(),
    });
    Shown {
        is_saved: client.is_saved(),
        dashboard: client.place().0.into(),
        screen: client.screen().unwrap_or_default().into(),
        position: [at, count],
        errors: errors.collect(),
        left_out: left_out.collect(),
        line: panel.status().into(),
        frames: times.frames,
        last_draw_ms: times.last,
        slowest_draw_ms: times.slowest,
        display: None,
    }
}
