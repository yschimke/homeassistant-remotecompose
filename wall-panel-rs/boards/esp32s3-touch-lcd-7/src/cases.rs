//! Times what a wall panel draws, case by case, for `simulator/bench.py`.
//!
//! Each case has a line for its first frame, with the document and the code new to the caches, one
//! for a frame like the others but with no code in the cache, and one for the median of the others. All
//! times are in microseconds: the frame, what it waited for code and for data, and its parts.
use alloc::string::String;
use alloc::vec::Vec;
use core::fmt::Write as _;

use embassy_time::Instant;
use embedded_graphics::geometry::Size;
use embedded_graphics::pixelcolor::Rgb565;
use esp32s3_touch_lcd_7::board::Lcd7;
use esp32s3_touch_lcd_7::panel::{HEIGHT, WIDTH};
use rc_device::Board;
use rc_device::rc_player::timing;
use rc_device::rc_player::{LiveDocument, LoadOptions, NextFrame, Time, TouchEvent, TouchPhase};
use terrazzo_wall_cases::{CASES, Case, Moves, finger};
use terrazzo_wall_panel::{Change, WallPanel};

use crate::ahead::Spares;
use crate::bench::{Fonts, MHZ, NAMES, PARTS, counters, median, micros, show};
use crate::{life, log};

/// How many frames of each kind there are after the first.
const WHOLE: usize = 6;
const CHANGES: usize = 10;
const MOVING: u32 = 26;
/// Which one has no code in the cache. Both of the screen's frames, and what the player notes of them,
/// are as in the others by then.
const COLD: usize = 6;
/// A change is still by then, or never.
const STILL: usize = 60;
/// Those that `BENCH_ONLY` begins, to trace. All without it.
const ONLY: Option<&str> = option_env!("BENCH_ONLY");

/// What of a frame there is to know, in microseconds apart from the pixels.
const COLUMNS: usize = 4 + PARTS;

/// The frames of a case.
struct Frames {
    name: String,
    /// The pixels on the glass after each of them.
    sum: u32,
    /// How often the counters were on before, which is what `code.py` calls a frame by.
    first: u32,
    taken: Vec<[u32; COLUMNS]>,
    /// The last one was shown.
    is_flushed: bool,
}

/// Counts the frames of all cases.
struct Counted(u32);

fn is_wanted(name: &str) -> bool {
    ONLY.is_none_or(|only| name.starts_with(only))
}

impl Frames {
    fn new(name: String, counted: &Counted) -> Self {
        Self {
            name,
            sum: 0x811c_9dc5,
            first: counted.0,
            taken: Vec::new(),
            is_flushed: false,
        }
    }

    /// Tells the panel, if it was what drew last, that the frames have changed places.
    fn tell(&self, panel: &mut WallPanel<Rgb565>, board: &mut Lcd7) {
        if self.is_flushed {
            let Ok(()) = panel.swapped(board.canvas().0);
        }
    }

    /// Times what `draw` does to the canvas, and shows it if it drew on it, or says that it is new.
    fn take<T>(
        &mut self,
        counted: &mut Counted,
        board: &mut Lcd7,
        draw: impl FnOnce(&mut Lcd7) -> (bool, T),
    ) -> T {
        life::alive();
        if self.taken.len() == COLD {
            counters::forget_code();
        }
        let _ = timing::take();
        counters::start([counters::CODE_STALLS, counters::DATA_STALLS]);
        let begun = Instant::now();
        let (is_new, drawn) = draw(board);
        let took = begun.elapsed();
        let [code, data] = counters::stop().map(|cycles| cycles / MHZ);
        counted.0 = counted.0.wrapping_add(1);
        let (parts, pixels) = timing::take();
        let mut row = [0; COLUMNS];
        let all = [micros(took), code, data, pixels];
        let parts = parts.into_iter().map(|cycles| cycles / MHZ);
        for (column, value) in row.iter_mut().zip(all.into_iter().chain(parts)) {
            *column = value;
        }
        self.taken.push(row);
        // The player counts no frame that it left as it was.
        self.is_flushed = pixels > 0 || is_new;
        if self.is_flushed
            && let Err(error) = board.flush()
        {
            log!("screen: {error}");
            self.is_flushed = false;
        }
        for &mut pixel in board.shown().pixels() {
            self.sum = (self.sum ^ u32::from(pixel)).wrapping_mul(0x0100_0193);
        }
        drawn
    }

    fn print(self) {
        let Self {
            name,
            sum,
            first,
            taken,
            is_flushed: _,
        } = self;
        let others = taken.iter().enumerate();
        let others = others.filter(|(i, _)| *i > 0 && *i != COLD);
        let others: Vec<_> = others.map(|(_, row)| *row).collect();
        let kinds = [
            ("first", taken.first().map(core::slice::from_ref)),
            ("cold", taken.get(COLD).map(core::slice::from_ref)),
            ("again", (!others.is_empty()).then_some(&others[..])),
        ];
        for (kind, rows) in kinds {
            let Some(rows) = rows else { continue };
            let mut line = String::new();
            let names = ["us", "code", "data", "pixels"].iter().chain(&NAMES);
            for (i, column) in names.enumerate() {
                let mut values: Vec<_> =
                    rows.iter().filter_map(|row| row.get(i).copied()).collect();
                let _ = write!(line, " {column}={}", median(&mut values));
            }
            let count = rows.len();
            // Counted from 1.
            let from = first.wrapping_add(match kind {
                "first" => 1,
                "cold" => u32::try_from(COLD).unwrap_or(0).saturating_add(1),
                _ => u32::try_from(taken.len()).unwrap_or(0),
            });
            log!("case {name} {kind}{line} n={count} stretch={from} sum={sum:08x}");
        }
    }
}

/// Draws until nothing moves, without taking the time.
fn settle(panel: &mut WallPanel<Rgb565>, board: &mut Lcd7, fonts: &Fonts) {
    for _ in 0..STILL {
        life::alive();
        let (time, age) = (board.time(), board.frame_age());
        let Ok(frame) = panel.draw(time, board.canvas().0, fonts, age);
        if frame.is_drawn {
            show(panel, board);
        }
        if frame.next != NextFrame::Now {
            return;
        }
    }
}

/// Times all cases: those of each screen of the home, and then the documents that move.
pub(crate) fn run(
    panel: &mut WallPanel<Rgb565>,
    board: &mut Lcd7,
    fonts: &Fonts,
    spares: &mut Spares,
    scale: f32,
) {
    let free = crate::memory::free();
    log!("cases: scale {scale}, {free} bytes of internal memory left");
    timing::do_all(false);
    let counted = &mut Counted(0);
    let count = panel.client().position().1;
    for number in 1..=count {
        screen(panel, board, fonts, counted, number);
        panel.page(true);
        settle(panel, board, fonts);
    }
    turns(panel, board, fonts, spares, counted, count);
    for case in CASES {
        if is_wanted(case.name) {
            moving(case, board, fonts, counted, scale);
        }
    }
    log!("cases: end");
}

/// All of a screen again, and one value changed on it.
fn screen(
    panel: &mut WallPanel<Rgb565>,
    board: &mut Lcd7,
    fonts: &Fonts,
    counted: &mut Counted,
    number: usize,
) {
    let name = alloc::format!("whole/{number}");
    if is_wanted(&name) {
        let mut frames = Frames::new(name, counted);
        for _ in 0..=WHOLE {
            panel.redraw();
            frames.take(counted, board, |board| {
                let time = board.time();
                let Ok(_) = panel.draw(time, board.canvas().0, fonts, 0);
                (false, ())
            });
            frames.tell(panel, board);
        }
        frames.print();
        settle(panel, board, fonts);
    }
    for (kind, change) in [("reading", Change::Number), ("light", Change::Light)] {
        let name = alloc::format!("{kind}/{number}");
        if !is_wanted(&name) {
            continue;
        }
        let mut frames = Frames::new(name.clone(), counted);
        // What moves after a change, such as a dial's needle on its way.
        let mut rest = Vec::new();
        for i in 0..=CHANGES {
            // As the panel does while nothing happens.
            board.even_out();
            if panel.change(change, i % 2 == 0).is_none() {
                break;
            }
            let next = frames.take(counted, board, |board| {
                let (time, age) = (board.time(), board.frame_age());
                let Ok(frame) = panel.draw(time, board.canvas().0, fonts, age);
                (false, frame.next)
            });
            frames.tell(panel, board);
            let begun = Instant::now();
            if next == NextFrame::Now {
                settle(panel, board, fonts);
                rest.push(micros(begun.elapsed()));
            }
        }
        if !frames.taken.is_empty() {
            frames.print();
        }
        if !rest.is_empty() {
            log!("case {name} then us={} n={}", median(&mut rest), rest.len());
        }
    }
}

/// Turning to each screen, with loading it, twice round.
fn turns(
    panel: &mut WallPanel<Rgb565>,
    board: &mut Lcd7,
    fonts: &Fonts,
    spares: &mut Spares,
    counted: &mut Counted,
    count: usize,
) {
    // A case that begins so, or all of them.
    if ONLY.is_some_and(|only| !only.starts_with("turn/") && !"turn/".starts_with(only)) {
        return;
    }
    for round in 1..=2 {
        for from in 1..=count {
            let number = if from == count {
                1
            } else {
                from.saturating_add(1)
            };
            let name = alloc::format!("turn/{number}/round-{round}");
            // The others are turned to all the same, to get to the ones after them.
            let is_shown = is_wanted(&name);
            let mut frames = Frames::new(name, counted);
            idle(panel, board, fonts, spares);
            frames.take(counted, board, |board| {
                (true, turn(panel, board, fonts, spares))
            });
            frames.tell(panel, board);
            spares.keep_gone(panel, board);
            if is_shown {
                frames.print();
            }
            settle(panel, board, fonts);
        }
    }
}

/// What the panel does before a turn while nobody touches it.
fn idle(panel: &mut WallPanel<Rgb565>, board: &mut Lcd7, fonts: &Fonts, spares: &mut Spares) {
    settle(panel, board, fonts);
    while spares.prepare(panel, board, fonts) {
        life::alive();
    }
}

fn turn(panel: &mut WallPanel<Rgb565>, board: &mut Lcd7, fonts: &Fonts, spares: &mut Spares) {
    panel.page(true);
    let is_turned = spares.turned(panel, board);
    let time = board.time();
    let Ok(_) = panel.draw(time, board.canvas().0, fonts, u8::from(is_turned));
}

/// A document that is different in each frame. Its first frame has loading it.
fn moving(case: &Case, board: &mut Lcd7, fonts: &Fonts, counted: &mut Counted, scale: f32) {
    let mut frames = Frames::new(case.name.into(), counted);
    let size = Size::new(WIDTH as u32, HEIGHT as u32);
    let first = frames.take(counted, board, |board| {
        let options = LoadOptions::default();
        let live = LiveDocument::<Rgb565>::load(case.document.to_vec(), size, options);
        let live = live.ok().map(|mut live| {
            live.set_scale(scale);
            let _ = live.step_blending(at(0), board.canvas().0, fonts, 0);
            live
        });
        (false, live)
    });
    let Some(mut live) = first else {
        log!("case {} doesn't load", case.name);
        return;
    };
    for i in 1..=MOVING {
        let time = match case.moves {
            Moves::Time(step) => i.saturating_mul(step),
            Moves::Finger => {
                let [x, y] = finger(i);
                let phase = if i == 1 {
                    TouchPhase::Down
                } else {
                    TouchPhase::Drag
                };
                live.touch(TouchEvent { phase, x, y });
                i.saturating_mul(16)
            }
        };
        frames.take(counted, board, |board| {
            let age = board.frame_age();
            let _ = live.step_blending(at(time), board.canvas().0, fonts, age);
            (false, ())
        });
    }
    frames.print();
}

/// A time in the document, so that each run draws the same.
fn at(ms: u32) -> Time {
    // A Friday, at noon.
    Time::at(ms.into()).with_epoch(1_767_355_200_000_i64.saturating_add(ms.into()))
}
