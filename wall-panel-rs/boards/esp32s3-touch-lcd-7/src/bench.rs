//! Times how the screen is drawn, for `panel.py bench`.
//!
//! Each line is one way of drawing, with the player doing all of it again or leaving out what a
//! change does not reach. The parts are the medians of each, in ms, and `rest` is what none of them
//! has: expressions, and going through the document. Writing pixels is in all of them, so the screen
//! is also drawn on nothing: the difference is what writing takes.
//!
//! The lines with `cycles` say what the CPU did meanwhile, in thousands: all that passed, those that
//! went to this task and not to interrupts, the instructions it ran, and the cycles it waited for
//! data and for code.
use alloc::string::String;
use alloc::vec::Vec;
use core::convert::Infallible;
use core::fmt::Write as _;

use embassy_time::{Duration, Instant};
use embedded_graphics::Pixel;
use embedded_graphics::draw_target::DrawTarget;
use embedded_graphics::geometry::{OriginDimensions, Point, Size};
use embedded_graphics::pixelcolor::Rgb565;
use embedded_graphics::primitives::Rectangle;
use esp32s3_touch_lcd_7::board::Lcd7;
use esp32s3_touch_lcd_7::panel::{HEIGHT, WIDTH};
use rc_device::rc_player::timing::{self, Part};
use rc_device::rc_player::{NextFrame, ReadPixels};
use rc_device::{Board, MonoFonts};
use terrazzo_wall_panel::{Change, PanelFonts, WallPanel};

use crate::life;
use crate::log;

pub(crate) type Fonts = PanelFonts<MonoFonts>;

/// How often each is drawn, or changed.
const WHOLE: usize = 9;
const CHANGES: usize = 8;
/// A change is still by then, or never.
const FRAMES: usize = 60;

/// Of the CPU, which the main task sets to its fastest.
pub(crate) const MHZ: u32 = 240;
pub(crate) const PARTS: usize = Part::ALL.len();
pub(crate) const NAMES: [&str; PARTS] = [
    "layout", "clear", "survey", "round", "straight", "paths", "text", "bitmaps",
];

/// The CPU's two counters, of the many things they can count.
pub(crate) mod counters {
    #![expect(unsafe_code, reason = "they have no other way in")]
    use core::arch::asm;

    /// What to count, and which kinds of it.
    pub(crate) const CYCLES: u32 = 1 << 16;
    pub(crate) const INSTRUCTIONS: u32 = 0x8DFF << 16 | 2 << 8;
    pub(crate) const DATA_STALLS: u32 = 0x01FE << 16 | 3 << 8;
    pub(crate) const CODE_STALLS: u32 = 0x01FF << 16 | 4 << 8;

    const ENABLE: u32 = 0x10_1000;
    const COUNTS: [u32; 2] = [0x10_1080, 0x10_1084];
    const CONTROLS: [u32; 2] = [0x10_1100, 0x10_1104];

    fn write(register: u32, value: u32) {
        // SAFETY: these are the registers of the performance counters, which nothing else uses.
        unsafe { asm!("wer {}, {}", in(reg) value, in(reg) register) }
    }

    fn read(register: u32) -> u32 {
        let value;
        // SAFETY: as above, and reading them changes nothing.
        unsafe { asm!("rer {}, {}", out(reg) value, in(reg) register) }
        value
    }

    /// Counts two things from 0, outside interrupts.
    pub(crate) fn start(what: [u32; 2]) {
        write(ENABLE, 0);
        for (control, what) in CONTROLS.into_iter().zip(what) {
            write(control, what);
        }
        COUNTS.into_iter().for_each(|count| write(count, 0));
        write(ENABLE, 1);
    }

    /// Empties the cache for code.
    #[cfg(feature = "bench-at-start")]
    pub(crate) fn forget_code() {
        unsafe extern "C" {
            fn Cache_Invalidate_ICache_All();
        }
        // SAFETY: the cache only has copies.
        unsafe { Cache_Invalidate_ICache_All() }
    }

    pub(crate) fn stop() -> [u32; 2] {
        write(ENABLE, 0);
        COUNTS.map(read)
    }
}

/// Takes what is drawn, and does nothing with it.
struct Nothing;

impl OriginDimensions for Nothing {
    fn size(&self) -> Size {
        Size::new(WIDTH as u32, HEIGHT as u32)
    }
}

impl ReadPixels for Nothing {
    fn read_pixels(&self, _: Point, _: &mut [Rgb565]) {}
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

pub(crate) fn micros(time: Duration) -> u32 {
    u32::try_from(time.as_micros()).unwrap_or(u32::MAX)
}

/// The middle one. Sorts them.
pub(crate) fn median(samples: &mut [u32]) -> u32 {
    samples.sort_unstable();
    samples.get(samples.len() / 2).copied().unwrap_or(0)
}

/// Microseconds as milliseconds, to a tenth.
fn ms(micros: u32) -> impl core::fmt::Display {
    let tenths = micros.saturating_add(50) / 100;
    core::fmt::from_fn(move |f| write!(f, "{}.{}", tenths / 10, tenths % 10))
}

/// Shows the frame that was drawn.
pub(crate) fn show(panel: &mut WallPanel<Rgb565>, board: &mut Lcd7) {
    match board.flush() {
        Ok(()) => {
            let Ok(()) = panel.swapped(board.canvas().0);
        }
        Err(error) => log!("screen: {error}"),
    }
}

/// Draws a frame over one of this age and shows it. When the next one is wanted.
fn draw(
    panel: &mut WallPanel<Rgb565>,
    board: &mut Lcd7,
    fonts: &Fonts,
    age: u8,
    samples: &mut Samples,
) -> NextFrame {
    life::alive();
    let time = board.time();
    let target = board.canvas().0;
    let _ = timing::take();
    let begun = Instant::now();
    let Ok(frame) = panel.draw(time, target, fonts, age);
    let took = begun.elapsed();
    if frame.is_drawn {
        samples.take(took);
        let begun = Instant::now();
        show(panel, board);
        samples.shown.push(micros(begun.elapsed()));
    }
    frame.next
}

/// Prints what the CPU does in a frame, with this change before each or none.
fn count(
    panel: &mut WallPanel<Rgb565>,
    board: &mut Lcd7,
    fonts: &Fonts,
    what: Option<Change>,
    name: &str,
) {
    let mut counted: [Vec<u32>; 5] = Default::default();
    let pairs = [
        [counters::CYCLES, counters::INSTRUCTIONS],
        [counters::DATA_STALLS, counters::CODE_STALLS],
    ];
    for i in 0..CHANGES {
        // The first frame after a change, and then the ones until it is still.
        let is_there = match what {
            Some(what) => panel.change(what, i % 2 == 0).is_some(),
            None => {
                panel.redraw();
                true
            }
        };
        if !is_there {
            return;
        }
        life::alive();
        let age = if what.is_some() { board.frame_age() } else { 0 };
        let time = board.time();
        let target = board.canvas().0;
        let pair = i / 2 % 2;
        counters::start(pairs.get(pair).copied().unwrap_or_default());
        let begun = timing::now();
        let Ok(frame) = panel.draw(time, target, fonts, age);
        let took = timing::now().wrapping_sub(begun);
        let found = counters::stop();
        if frame.is_drawn {
            let [all, own, instructions, data, code] = &mut counted;
            all.push(took);
            let into = if pair == 0 {
                [own, instructions]
            } else {
                [data, code]
            };
            into.into_iter()
                .zip(found)
                .for_each(|(into, found)| into.push(found));
            show(panel, board);
        }
        let mut unused = Samples::default();
        for _ in 0..FRAMES {
            let age = board.frame_age();
            if draw(panel, board, fonts, age, &mut unused) != NextFrame::Now {
                break;
            }
        }
    }
    let [all, own, instructions, data, code] = counted.map(|mut c| median(&mut c) / 1000);
    log!(
        "bench: {name}: cycles {all} own {own} instructions {instructions} data waits {data} code waits {code}"
    );
}

/// Times the screen that is on the panel now, and leaves changed values on it.
pub(crate) fn run(panel: &mut WallPanel<Rgb565>, board: &mut Lcd7, fonts: &Fonts) {
    let screen = String::from(panel.client().screen().unwrap_or_default());
    log!("bench: begin {screen}, times in ms");
    for (how, does_all) in [("all again", true), ("parts left out", false)] {
        timing::do_all(does_all);

        let mut samples = Samples::default();
        for _ in 0..WHOLE {
            panel.redraw();
            draw(panel, board, fonts, 0, &mut samples);
        }
        samples.print(&alloc::format!("all of it, {how}"), "");

        let mut samples = Samples::default();
        for _ in 0..WHOLE {
            life::alive();
            panel.redraw();
            let time = board.time();
            let _ = timing::take();
            let begun = Instant::now();
            let Ok(_) = panel.draw(time, &mut Nothing, fonts, 0);
            samples.take(begun.elapsed());
        }
        samples.print(&alloc::format!("on nothing, {how}"), "");

        for (name, what) in [("number", Change::Number), ("light", Change::Light)] {
            // Both frames have all of the screen first.
            let mut unused = Samples::default();
            for _ in 0..2 {
                panel.redraw();
                draw(panel, board, fonts, 0, &mut unused);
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
                    if draw(panel, board, fonts, age, &mut samples) != NextFrame::Now {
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
                samples.print(&alloc::format!("a {name}, {how}"), &more);
            }
        }
        for (name, what) in [("all of it", None), ("a number", Some(Change::Number))] {
            count(panel, board, fonts, what, &alloc::format!("{name}, {how}"));
        }
    }
    panel.redraw();
    log!("bench: end");
}
