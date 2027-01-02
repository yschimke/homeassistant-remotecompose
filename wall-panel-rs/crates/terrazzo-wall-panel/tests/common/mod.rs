//! A frame buffer that knows what was painted, and a Home Assistant with one card or two.
#![allow(
    dead_code,
    unreachable_pub,
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::panic,
    clippy::unwrap_used,
    reason = "each test and the example uses some of it, and stops at the first surprise"
)]
use std::convert::Infallible;
use std::path::PathBuf;

use embedded_graphics::Pixel;
use embedded_graphics::draw_target::DrawTarget;
use embedded_graphics::geometry::{Dimensions, OriginDimensions, Point, Size};
use embedded_graphics::pixelcolor::Rgb565;
use rc_device::MonoFonts;
use rc_player::{ReadPixels, Time, TouchEvent, TouchPhase};
use terrazzo_wall_client::{Config, Method, Step};
use terrazzo_wall_panel::{Frame, PanelFonts, WallPanel};

/// Each fixture, and the size it was captured at.
pub const FIXTURES: [(&str, u32, u32); 6] = [
    ("tile", 400, 56),
    ("heading", 400, 56),
    ("gauge", 300, 200),
    ("thermostat", 400, 400),
    ("entities", 400, 300),
    ("columns", 800, 480),
];

fn fixture(file: &str) -> Vec<u8> {
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("tests/fixtures")
        .join(file);
    std::fs::read(path).unwrap()
}

pub fn design(name: &str) -> Vec<u8> {
    fixture(&format!("{name}.rc"))
}

pub fn values(name: &str) -> String {
    String::from_utf8(fixture(&format!("{name}.json"))).unwrap()
}

#[derive(Clone, Debug, PartialEq)]
pub struct Screen {
    pub size: Size,
    pub pixels: Vec<Rgb565>,
    /// Which were painted since this was last cleared.
    pub painted: Vec<bool>,
    /// Which of them more than once, since this was.
    pub painted_again: Vec<bool>,
}

impl Screen {
    pub fn new(width: u32, height: u32) -> Self {
        let count = (width * height) as usize;
        Self {
            size: Size::new(width, height),
            pixels: vec![Rgb565::new(31, 0, 31); count],
            painted: vec![false; count],
            painted_again: vec![false; count],
        }
    }

    pub fn painted(&self) -> usize {
        self.painted.iter().filter(|&&painted| painted).count()
    }
}

impl OriginDimensions for Screen {
    fn size(&self) -> Size {
        self.size
    }
}

impl ReadPixels for Screen {
    fn read_pixels(&self, at: Point, into: &mut [Rgb565]) {
        for (x, pixel) in (at.x..).zip(into) {
            if self.bounding_box().contains(Point::new(x, at.y)) {
                *pixel = self.pixels[(at.y as u32 * self.size.width + x as u32) as usize];
            }
        }
    }
}

impl DrawTarget for Screen {
    type Color = Rgb565;
    type Error = Infallible;

    fn draw_iter<I>(&mut self, pixels: I) -> Result<(), Infallible>
    where
        I: IntoIterator<Item = Pixel<Rgb565>>,
    {
        for Pixel(at, color) in pixels {
            if let (Ok(x), Ok(y)) = (u32::try_from(at.x), u32::try_from(at.y)) {
                if x < self.size.width && y < self.size.height {
                    let at = (y * self.size.width + x) as usize;
                    self.pixels[at] = color;
                    self.painted_again[at] |= self.painted[at];
                    self.painted[at] = true;
                }
            }
        }
        Ok(())
    }
}

/// Draws a frame over the last one.
pub fn draw(panel: &mut WallPanel<Rgb565>, screen: &mut Screen, ms: u64) -> Frame {
    screen.painted.fill(false);
    let Ok(frame) = panel.draw(Time::at(ms), screen, &PanelFonts::new(MonoFonts), 1);
    frame
}

/// Answers the panel's next request, and returns its path.
#[track_caller]
pub fn answer(panel: &mut WallPanel<Rgb565>, status: u16, body: &[u8]) -> String {
    match panel.step() {
        Step::Request(request) => {
            panel.handle(&request, status, body);
            request.path
        }
        Step::WaitMs(ms) => panic!("waits {ms} ms"),
    }
}

/// For a screen of this many pixels.
pub fn config(size: Size) -> Config {
    Config {
        width: size.width,
        height: size.height,
        ..Config::default()
    }
}

/// A panel that has fetched these cards: a design and its values' JSON each.
pub fn panel(size: Size, cards: &[(&[u8], &str)]) -> WallPanel<Rgb565> {
    scaled(1.0, size, cards)
}

/// The same, drawn this many times as large on a screen of `size` pixels.
pub fn scaled(scale: f32, size: Size, cards: &[(&[u8], &str)]) -> WallPanel<Rgb565> {
    let config = Config {
        scale,
        ..config(size)
    };
    scaled_by(config, cards)
}

/// The same, for a panel with any configuration.
pub fn scaled_by(config: Config, cards: &[(&[u8], &str)]) -> WallPanel<Rgb565> {
    let mut panel = WallPanel::new(config);
    fetch(&mut panel, cards);
    panel
}

/// Has the panel fetch these cards, from its list of dashboards on.
pub fn fetch(panel: &mut WallPanel<Rgb565>, cards: &[(&[u8], &str)]) {
    answer(
        panel,
        200,
        br#"{"dashboards": [{"url_path": "d", "title": "D", "default": true},
            {"url_path": "d2", "title": "D2"}]}"#,
    );
    answer(
        panel,
        200,
        br#"{"dashboard": "d", "etag": "e", "views": [{"index": 0, "path": "v", "title": "V"}]}"#,
    );
    let screens: Vec<_> = (0..cards.len()).map(|n| format!(r#""s{n}""#)).collect();
    let entries: Vec<_> = cards
        .iter()
        .enumerate()
        .map(|(n, (_, values))| {
            format!(r#""s{n}": {{"design": "design-{n}", "rc": "/rc/{n}", "values": {values}}}"#)
        })
        .collect();
    let first = format!(
        r#"{{"cursor": "1", "etag": "e", "screens": [{}], "cards": {{{}}}}}"#,
        screens.join(","),
        entries.join(",")
    );
    answer(panel, 200, first.as_bytes());
    for (n, (design, _)) in cards.iter().enumerate() {
        assert_eq!(answer(panel, 200, design), format!("/rc/{n}"));
    }
}

/// Answers a poll with changed values of the first card.
pub fn change(panel: &mut WallPanel<Rgb565>, values: &str) {
    let body =
        format!(r#"{{"cursor": "2", "etag": "e", "cards": {{"s0": {{"values": {values}}}}}}}"#);
    answer(panel, 200, body.as_bytes());
}

pub fn touch(panel: &mut WallPanel<Rgb565>, phase: TouchPhase, x: f32, y: f32) {
    panel.touch(TouchEvent { phase, x, y });
}

pub fn tap(panel: &mut WallPanel<Rgb565>, x: f32, y: f32) {
    touch(panel, TouchPhase::Down, x, y);
    touch(panel, TouchPhase::Up, x, y);
}

/// What the panel posts next. It polls after that, as it does at once on a board.
#[track_caller]
pub fn posted(panel: &mut WallPanel<Rgb565>) -> (String, String) {
    assert!(panel.is_waiting());
    let Step::Request(request) = panel.step() else {
        panic!("waits")
    };
    assert_eq!(request.method, Method::Post);
    panel.handle(&request, 200, b"{}");
    assert!(answer(panel, 200, br#"{"cursor": "2", "etag": "e"}"#).contains("/values/"));
    (request.path, request.body)
}
