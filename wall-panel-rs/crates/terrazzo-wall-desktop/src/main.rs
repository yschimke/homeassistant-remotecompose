//! The wall panel without a panel: runs what the firmware runs, does as it is told, and writes a
//! picture of the screen after each step.
//!
//! ```text
//! terrazzo-wall-desktop [--out <directory>] [--demo | --server <url>]
//!                       [--dashboard <url_path>] [--scale <number>] [--font-scale <number>]
//!                       [--style <id>] [--layout rich] [--keep-bar] [--panel <id>]
//!                       [--glitches]
//!                       [step…]
//! ```
//!
//! | Step | |
//! |---|---|
//! | `swipe`, `swipe-back` | The next screen, or the one before |
//! | `tap:<x>,<y>` | A tap, in the picture's pixels |
//! | `hold:<x>,<y>` | A finger held there: the details of what is under it |
//! | `dashboard:<url_path>` | Another dashboard, or `terrazzo-details.<entity>` |
//! | `view:<number>` | Another view of this dashboard, from 0 |
//! | `all` | Every screen of every view of this dashboard, with a picture of each |
//! | `wait:<seconds>` | Nothing, for so long |
//!
//! On its own, it shows a made-up home, and time passes as fast as it can. With `--server`, it signs
//! in to that Home Assistant with `HA_TOKEN`, or `HA_USERNAME` and `HA_PASSWORD`, from the
//! environment. Taps then do what they say. With `--demo`, it shows the public demo, which needs no
//! account and refuses every tap.
//!
//! `--scale 2` draws everything twice as large, so that half as much fits across and down.
//! `--scale 1.5 --font-scale 1.3333334` draws text at twice its size, and the rest at 1.5 times.
//!
//! `--style ev-dash` starts in that card style. The made-up home has only the one it was recorded in.
//!
//! `--layout rich` fills the screens with large cards. The made-up home was recorded without it.
//!
//! `--keep-bar` starts with the bar below the cards, as after a tap on its pin. The made-up home was
//! recorded without it, so there cards come out narrower for it, or end below the bar.
//!
//! `--panel desk-1` makes it a panel Home Assistant knows, by that id: it gets a device there, and does
//! what it is told. What is on the screen goes to whoever watches the panel in Terrazzo's app. Without it,
//! it says nothing of itself.
//!
//! `--glitches` looks at every picture for what annoys, such as rows that jump or flicker: see
//! `terrazzo-wall-glitches`. It says so of each, and saves the screen before, during and after as
//! `glitch-<number>-<n>.png`. Drawing takes no time here, so what is slow shows only in the simulator.
//!
//! It fails if `--glitches` found one, or if the panel had anything to complain about at the end of a step, other than a tap the
//! demo refused.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    reason = "a tool for a developer, on numbers of its own"
)]
mod glitches;
mod home;
mod screen;

use std::path::PathBuf;
use std::process::ExitCode;

use embedded_graphics::pixelcolor::Rgb565;
use rc_device::MonoFonts;
use rc_player::{Time, TouchEvent, TouchPhase};
use terrazzo_wall_client::{Config, Identity, Method, Step};
use terrazzo_wall_frames::{Finger, Sender};
use terrazzo_wall_panel::{PanelFonts, WallPanel};

use glitches::Glitches;
use home::{Home, Server};
use screen::Screen;

const WIDTH: u32 = 800;
const HEIGHT: u32 = 480;
/// How often the board looks for a finger, at least.
const TICK_MS: u64 = 20;
/// How long a held finger stays down.
const HOLD_MS: u64 = 700;
/// How long to watch after a step: long enough for an answer, and for what moves to stop.
const SETTLE_MS: u64 = 3000;
/// All there is to see of the made-up home.
const TOUR: &[&str] = &[
    "tap:100,68",
    "swipe",
    "swipe",
    "tap:100,40",
    "wait:30",
    "dashboard:sample-workshop",
    "tap:300,68",
];

/// The HTTP status of a tap that isn't allowed.
const FORBIDDEN: u16 = 403;

type Failure = Box<dyn std::error::Error>;

fn main() -> ExitCode {
    match run() {
        Ok(true) => ExitCode::SUCCESS,
        Ok(false) => ExitCode::FAILURE,
        Err(failure) => {
            eprintln!("{failure}");
            ExitCode::from(2)
        }
    }
}

fn run() -> Result<bool, Failure> {
    let mut out = PathBuf::from("target/frames");
    let mut dashboard = None;
    let mut server = None;
    let mut is_demo = false;
    let mut scale = 1.0;
    let mut font_scale = 1.0;
    let mut style = None;
    let mut layout = None;
    let mut keeps_bar = false;
    let mut panel = None;
    let mut finds_glitches = false;
    let mut steps = Vec::new();
    let mut arguments = std::env::args().skip(1);
    while let Some(argument) = arguments.next() {
        let mut value = || arguments.next().ok_or(format!("{argument} needs a value"));
        match argument.as_str() {
            "--out" => out = value()?.into(),
            "--dashboard" => dashboard = Some(value()?),
            "--server" => server = Some(value()?),
            "--demo" => is_demo = true,
            "--glitches" => finds_glitches = true,
            "--keep-bar" => keeps_bar = true,
            "--panel" => panel = Some(value()?),
            "--scale" => scale = value()?.parse()?,
            "--style" => style = Some(value()?),
            "--layout" => layout = Some(value()?),
            "--font-scale" => font_scale = value()?.parse()?,
            _ => steps.push(argument),
        }
    }
    let home = match &server {
        Some(_) if is_demo => return Err("--demo and --server are two different homes".into()),
        Some(url) => Home::server(Server::sign_in(url)?),
        None if is_demo => Home::server(Server::demo()?),
        None => Home::sample(),
    };
    if steps.is_empty() && server.is_none() && !is_demo {
        steps = TOUR.iter().map(ToString::to_string).collect();
    }

    std::fs::create_dir_all(&out)?;
    let config = Config::default();
    let config = Config {
        dashboard: dashboard.unwrap_or(config.dashboard.clone()),
        style: style.unwrap_or(config.style.clone()),
        width: WIDTH,
        height: HEIGHT,
        scale,
        font_scale,
        layout: layout.unwrap_or(config.layout.clone()),
        keeps_bar,
        identity: panel.map(|id| Identity {
            id,
            name: "Desktop panel".into(),
            model: "terrazzo-wall-desktop".into(),
            version: env!("CARGO_PKG_VERSION").into(),
        }),
        ..config
    };
    let mut desk = Desk::new(home, config);
    desk.is_demo = is_demo;
    desk.glitches = finds_glitches.then(|| Glitches::new(&out));
    let mut is_fine = true;
    desk.pass(SETTLE_MS)?;
    for (n, step) in ["start"]
        .into_iter()
        .chain(steps.iter().map(String::as_str))
        .enumerate()
    {
        if step == "all" {
            is_fine &= desk.picture_all(&out)?;
            continue;
        }
        if n > 0 {
            desk.act(step)?;
        }
        let name = step.replace([':', ',', '/'], "-");
        let path = out.join(format!("{n:02}-{name}.png"));
        desk.screen.save(&path)?;
        is_fine &= desk.report(&path);
    }
    println!("slowest frame here: {} ms", desk.slowest_ms);
    if let Some(glitches) = &mut desk.glitches {
        glitches.end()?;
        println!("glitches: {}", glitches.count);
        is_fine &= glitches.count == 0;
    }
    Ok(is_fine)
}

/// A panel and its home.
struct Desk {
    panel: WallPanel<Rgb565>,
    scales: [f32; 2],
    screen: Screen,
    fonts: PanelFonts<MonoFonts>,
    home: Home,
    asking: Option<Method>,
    /// For somebody who watches from afar.
    sender: Sender,
    finger: Option<Finger>,
    ask_at: u64,
    slowest_ms: u128,
    is_demo: bool,
    glitches: Option<Glitches>,
    /// What the panel says of a tap the demo refused.
    refusal: String,
}

impl Desk {
    fn new(home: Home, config: Config) -> Self {
        let panel = WallPanel::new(config);
        let scales = panel.scales();
        Self {
            panel,
            scales,
            screen: Screen::new(WIDTH, HEIGHT),
            fonts: PanelFonts::for_scale(MonoFonts, scales[0], scales[1]),
            home,
            asking: None,
            sender: Sender::default(),
            finger: None,
            ask_at: 0,
            slowest_ms: 0,
            is_demo: false,
            glitches: None,
            refusal: String::new(),
        }
    }

    fn act(&mut self, step: &str) -> Result<(), Failure> {
        let (name, value) = step.split_once(':').unwrap_or((step, ""));
        let middle = HEIGHT as f32 / 2.0;
        let edge = WIDTH as f32 - 5.0;
        let far = 100.0 * self.scales[0];
        match name {
            "swipe" => self.drag(&[(edge, middle), (edge - far, middle)])?,
            "swipe-back" => self.drag(&[(5.0, middle), (5.0 + far, middle)])?,
            "tap" => {
                let (x, y) = value.split_once(',').ok_or("a tap is tap:<x>,<y>")?;
                self.drag(&[(x.parse()?, y.parse()?)])?;
            }
            "hold" => {
                let (x, y) = value.split_once(',').ok_or("a hold is hold:<x>,<y>")?;
                let (x, y) = (x.parse()?, y.parse()?);
                self.touch(TouchPhase::Down, x, y);
                self.pass(HOLD_MS)?;
                self.touch(TouchPhase::Up, x, y);
            }
            "dashboard" => {
                if !self.panel.switch_dashboard(value) {
                    return Err(format!("there is no dashboard {value}").into());
                }
            }
            "view" => {
                if !self.panel.switch_view(value.parse()?) {
                    return Err(format!("there is no view {value}").into());
                }
            }
            "wait" => {
                let seconds: u64 = value.parse()?;
                return self.pass(seconds * 1000);
            }
            _ => return Err(format!("no such step: {step}").into()),
        }
        self.pass(SETTLE_MS)
    }

    /// Goes through the dashboard, and saves each of its screens as `v<view>-<screen>.png`.
    fn picture_all(&mut self, out: &std::path::Path) -> Result<bool, Failure> {
        let mut is_fine = true;
        let mut seen: Vec<(usize, Option<String>)> = Vec::new();
        for view in 0..self.panel.client().place().1.len() {
            if seen.iter().any(|(shown, _)| *shown == view) {
                continue;
            }
            if view != self.panel.client().place().2 {
                self.act(&format!("view:{view}"))?;
            }
            // Paging goes on to the next views, and comes round.
            loop {
                let client = self.panel.client();
                let now = (client.place().2, client.screen().map(ToString::to_string));
                if seen.contains(&now) {
                    break;
                }
                let count = seen.iter().filter(|(shown, _)| *shown == now.0).count();
                let path = out.join(format!("v{}-{count:02}.png", now.0));
                self.screen.save(&path)?;
                is_fine &= self.report(&path);
                seen.push(now);
                self.act("swipe")?;
            }
        }
        Ok(is_fine)
    }

    fn drag(&mut self, way: &[(f32, f32)]) -> Result<(), Failure> {
        let mut phase = TouchPhase::Down;
        for &(x, y) in way {
            self.touch(phase, x, y);
            self.pass(3 * TICK_MS)?;
            phase = TouchPhase::Drag;
        }
        if let Some(&(x, y)) = way.last() {
            self.touch(TouchPhase::Up, x, y);
        }
        Ok(())
    }

    fn touch(&mut self, phase: TouchPhase, x: f32, y: f32) {
        self.finger = (phase != TouchPhase::Up).then_some((x as u16, y as u16));
        if let Some(glitches) = &mut self.glitches {
            glitches.touched(self.home.now_ms(), phase != TouchPhase::Up);
        }
        self.panel.touch(TouchEvent { phase, x, y });
    }

    /// Posts what is new on the screen, if somebody watches it from afar.
    fn send_screen(&mut self) {
        let client = self.panel.client();
        if !client.is_watched() {
            self.sender = Sender::default();
            return;
        }
        let Some(path) = client.frames_path() else {
            return;
        };
        let pixels = self.screen.raw();
        if let Some(frame) = self.sender.take(&pixels, WIDTH as u16, self.finger) {
            let (status, body) = self.home.post(&path, &frame.body());
            self.sender.sent(self.panel.posted(status, &body));
        }
    }

    /// Lets the panel run for so long, as the firmware's loop does.
    fn pass(&mut self, ms: u64) -> Result<(), Failure> {
        let until = self.home.now_ms() + ms;
        while self.home.now_ms() < until {
            let now = self.home.now_ms();
            if self.scales != self.panel.scales() {
                self.scales = self.panel.scales();
                let [scale, font_scale] = self.scales;
                self.fonts = PanelFonts::for_scale(MonoFonts, scale, font_scale);
            }
            let begun = std::time::Instant::now();
            let Ok(frame) = self
                .panel
                .draw(Time::at(now), &mut self.screen, &self.fonts, 1);
            let Ok(is_marked) = self.panel.mark_drawn(Time::at(now), &mut self.screen);
            self.slowest_ms = self.slowest_ms.max(begun.elapsed().as_millis());
            if let Some(glitches) = &mut self.glitches {
                // What is drawn has its marks by then, and isn't marked anew.
                if is_marked || self.panel.is_drawn_marked() {
                    glitches.marked(now);
                }
                glitches.look(now, self.panel.client(), &self.screen, frame.is_drawn)?;
            }

            self.send_screen();
            // Its answer isn't lost: the next poll asks from the same place.
            if self.asking == Some(Method::Get) && self.panel.is_waiting() {
                self.home.give_up();
                self.asking = None;
            }
            if self.asking.is_none() && (now >= self.ask_at || self.panel.is_waiting()) {
                match self.panel.step() {
                    Step::Request(request) => {
                        self.asking = Some(request.method);
                        // A wait was for what the panel has left since: ask on after this answer.
                        self.ask_at = now;
                        self.home.ask(request);
                    }
                    Step::WaitMs(ms) => self.ask_at = now + u64::from(ms),
                }
            }
            match self.home.answer() {
                Some((request, status, body)) => {
                    self.asking = None;
                    self.panel.handle(&request, status, &body);
                    if self.is_demo && request.method == Method::Post && status == FORBIDDEN {
                        self.refusal = self.panel.status().into();
                        println!("  {} (the demo refuses every tap)", self.refusal);
                    }
                }
                None => self.home.wait(TICK_MS),
            }
        }
        Ok(())
    }

    /// Says where the panel is, and returns whether all is well.
    fn report(&self, path: &std::path::Path) -> bool {
        let client = self.panel.client();
        let (at, count) = client.position();
        println!(
            "{}: {} {} ({} of {count})",
            path.display(),
            client.place().0,
            client.screen().unwrap_or("nothing"),
            (at + 1).min(count),
        );
        for (screen, error) in self.panel.errors() {
            println!("  {screen}: {error}");
        }
        for (card, kind) in client.left_out() {
            println!("  {card} is left out: there is no design for this {kind} card");
        }
        let status = self.panel.status();
        let is_refusal = !status.is_empty() && status == self.refusal;
        if !status.is_empty() && !is_refusal {
            println!("  {status}");
        }
        (status.is_empty() || is_refusal)
            && self.panel.errors().next().is_none()
            && client.screen().is_some()
    }
}
