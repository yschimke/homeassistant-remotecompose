//! Says what annoys on the screen, and saves pictures of it.
use std::collections::VecDeque;
use std::path::{Path, PathBuf};

use embedded_graphics::pixelcolor::Rgb565;
use terrazzo_wall_glitches::{Picture, Watch};
use terrazzo_wall_panel::WallPanel;

use crate::screen::Screen;
use crate::{Failure, WIDTH};

/// How many pictures are kept: what is wrong is said only once the screen has come to rest.
const KEPT: usize = 8;

pub(crate) struct Glitches {
    watch: Watch,
    out: PathBuf,
    /// The last pictures, and since when each was there.
    shown: VecDeque<(u64, Screen)>,
    /// How many there were.
    pub(crate) count: usize,
}

impl Glitches {
    pub(crate) fn new(out: &Path) -> Self {
        Self {
            watch: Watch::new(WIDTH as usize),
            out: out.into(),
            shown: VecDeque::new(),
            count: 0,
        }
    }

    pub(crate) fn touched(&mut self, now: u64, is_down: bool) {
        self.watch.touched(now, is_down);
    }

    /// What is touched is marked on the screen now, or no longer.
    pub(crate) fn marked(&mut self, now: u64) {
        self.watch.marked(now);
    }

    /// Looks at the screen, if it `is_new`, and says what has been wrong.
    pub(crate) fn look(
        &mut self,
        now: u64,
        panel: &WallPanel<Rgb565>,
        screen: &Screen,
        is_new: bool,
    ) -> Result<(), Failure> {
        if is_new {
            let client = panel.client();
            self.watch.frame(Picture {
                at_ms: now,
                page: client.screen().unwrap_or("nothing"),
                turn: client.turn_number(),
                is_marked: panel.is_drawn_marked(),
                pixels: &screen.raw(),
            });
            if self.shown.len() == KEPT {
                self.shown.pop_front();
            }
            self.shown.push_back((now, screen.clone()));
        }
        self.say(now)
    }

    /// Says what the screen hasn't come to rest after yet, as nothing follows.
    pub(crate) fn end(&mut self) -> Result<(), Failure> {
        self.say(u64::MAX)
    }

    fn say(&mut self, now: u64) -> Result<(), Failure> {
        for glitch in self.watch.take(now) {
            self.count += 1;
            println!("  glitch {}: {glitch}", self.count);
            let begun = self.shown.partition_point(|(at, _)| *at < glitch.at_ms);
            let pictures = self.shown.iter().skip(begun.saturating_sub(1)).take(3);
            for (n, (_, picture)) in pictures.enumerate() {
                let name = format!("glitch-{}-{n}.png", self.count);
                picture.save(&self.out.join(name))?;
            }
        }
        Ok(())
    }
}
