//! Times how the screen is drawn, for `panel.py bench`.
//!
//! Each line is one way of drawing, with the player's arcs as they were or as they are. The parts
//! are the medians of each, in ms, and `rest` is what none of them has: layout, expressions, and
//! going through the document. Writing pixels is in all of them, so the screen is also drawn on
//! nothing: the difference is what writing takes.
use alloc::string::String;
use alloc::vec::Vec;
use core::convert::Infallible;
use core::fmt::Write as _;

use embassy_time::{Duration, Instant};
use embedded_graphics::Pixel;
use embedded_graphics::draw_target::DrawTarget;
use embedded_graphics::geometry::{OriginDimensions, Size};
use embedded_graphics::pixelcolor::Rgb565;
use embedded_graphics::primitives::Rectangle;
use esp32s3_touch_lcd_7::board::Lcd7;
use esp32s3_touch_lcd_7::panel::{HEIGHT, WIDTH};
use rc_device::Board;
use rc_device::rc_player::NextFrame;
use rc_device::rc_player::timing::{self, Part};
use terrazzo_wall_panel::{Change, WallPanel};

use crate::life;
use crate::log;

/// How often each is drawn, or changed.
const WHOLE: usize = 9;
const CHANGES: usize = 8;
/// A change is still by then, or never.
const FRAMES: usize = 60;

/// Of the CPU, which the main task sets to its fastest.
const MHZ: u32 = 240;
const PARTS: usize = Part::ALL.len();
const NAMES: [&str; PARTS] = [
    "clear", "survey", "round", "straight", "paths", "text", "bitmaps",
];

/// Takes what is drawn, and does nothing with it.
struct Nothing;

impl OriginDimensions for Nothing {
    fn size(&self) -> Size {
        Size::new(WIDTH as u32, HEIGHT as u32)
    }
}

impl DrawTarget for Nothing {
    type Color = Rgb565;
    type Error = Infallible;

    fn draw_iter<I>(&mut self, pixels: I) -> Result<(), Infallible>
    where
        I: IntoIterator<Item = Pixel<Rgb565>>,
    {
        pixels.into_iter().for_each(|pixel| {
            core::hint::black_box(pixel);
        });
        Ok(())
    }

    fn fill_solid(&mut self, area: &Rectangle, _: Rgb565) -> Result<(), Infallible> {
        core::hint::black_box(area);
        Ok(())
    }
}

/// One frame's: all of it, its parts, and what is left, in microseconds, and the pixels that were
/// drawn again.
#[derive(Default)]
struct Samples {
    all: Vec<u32>,
    parts: [Vec<u32>; PARTS],
    rest: Vec<u32>,
    pixels: Vec<u32>,
    shown: Vec<u32>,
}

impl Samples {
    fn take(&mut self, took: Duration) {
        let (cycles, pixels) = timing::take();
        let all = micros(took);
        let mut rest = all;
        for (samples, cycles) in self.parts.iter_mut().zip(cycles) {
            let part = cycles.checked_div(MHZ).unwrap_or(0);
            rest = rest.saturating_sub(part);
            samples.push(part);
        }
        self.all.push(all);
        self.rest.push(rest);
        self.pixels.push(pixels);
    }

    fn print(&mut self, what: &str, more: &str) {
        let count = self.all.len();
        let mut line = String::new();
        let mut add = |name: &str, samples: &mut Vec<u32>| {
            let _ = write!(line, " {name} {}", ms(median(samples)));
        };
        add("median", &mut self.all);
        let slowest = self.all.last().copied().unwrap_or(0);
        for (name, samples) in NAMES.iter().zip(&mut self.parts) {
            add(name, samples);
        }
        add("rest", &mut self.rest);
        add("swap", &mut self.shown);
        let share = median(&mut self.pixels)
            .saturating_mul(100)
            .div_ceil(WIDTH.saturating_mul(HEIGHT) as u32);
        log!(
            "bench: {what}: n {count} slowest {}{line} area {share}%{more}",
            ms(slowest)
        );
    }
}

fn micros(time: Duration) -> u32 {
    u32::try_from(time.as_micros()).unwrap_or(u32::MAX)
}

/// The middle one. Sorts them.
fn median(samples: &mut [u32]) -> u32 {
    samples.sort_unstable();
    samples.get(samples.len() / 2).copied().unwrap_or(0)
}

/// Microseconds as milliseconds, to a tenth.
fn ms(micros: u32) -> impl core::fmt::Display {
    let tenths = micros.saturating_add(50) / 100;
    core::fmt::from_fn(move |f| write!(f, "{}.{}", tenths / 10, tenths % 10))
}

/// Draws a frame over one of this age and shows it. When the next one is wanted.
fn draw(
    panel: &mut WallPanel<Rgb565>,
    board: &mut Lcd7,
    age: u8,
    samples: &mut Samples,
) -> NextFrame {
    life::alive();
    let time = board.time();
    let (target, fonts) = board.canvas();
    let _ = timing::take();
    let begun = Instant::now();
    let Ok(frame) = panel.draw(time, target, fonts, age);
    let took = begun.elapsed();
    if frame.is_drawn {
        samples.take(took);
        let begun = Instant::now();
        if let Err(error) = board.flush() {
            log!("screen: {error}");
        }
        samples.shown.push(micros(begun.elapsed()));
    }
    frame.next
}

/// Times the screen that is on the panel now, and leaves changed values on it.
pub(crate) fn run(panel: &mut WallPanel<Rgb565>, board: &mut Lcd7) {
    let screen = String::from(panel.client().screen().unwrap_or_default());
    log!("bench: begin {screen}, times in ms");
    for (arcs, is_old) in [("old", true), ("new", false)] {
        timing::use_old_arcs(is_old);

        let mut samples = Samples::default();
        for _ in 0..WHOLE {
            panel.redraw();
            draw(panel, board, 0, &mut samples);
        }
        samples.print(&alloc::format!("all of it, {arcs} arcs"), "");

        let mut samples = Samples::default();
        for _ in 0..WHOLE {
            life::alive();
            panel.redraw();
            let time = board.time();
            let fonts = board.canvas().1;
            let _ = timing::take();
            let begun = Instant::now();
            let Ok(_) = panel.draw(time, &mut Nothing, fonts, 0);
            samples.take(begun.elapsed());
        }
        samples.print(&alloc::format!("on nothing, {arcs} arcs"), "");

        for (name, what) in [("number", Change::Number), ("light", Change::Light)] {
            // Both frames have all of the screen first.
            let mut unused = Samples::default();
            for _ in 0..2 {
                panel.redraw();
                draw(panel, board, 0, &mut unused);
            }
            let mut samples = Samples::default();
            let mut until_still = Vec::new();
            let mut entity = None;
            for i in 0..CHANGES {
                entity = panel.change(what, i % 2 == 0);
                if entity.is_none() {
                    break;
                }
                let begun = Instant::now();
                for _ in 0..FRAMES {
                    let age = board.frame_age();
                    if draw(panel, board, age, &mut samples) != NextFrame::Now {
                        break;
                    }
                }
                until_still.push(micros(begun.elapsed()));
            }
            if let Some(entity) = entity {
                let more = alloc::format!(
                    ", {CHANGES} changes of {entity}, each still after {}",
                    ms(median(&mut until_still)),
                );
                samples.print(&alloc::format!("a {name}, {arcs} arcs"), &more);
            }
        }
    }
    panel.redraw();
    log!("bench: end");
}
