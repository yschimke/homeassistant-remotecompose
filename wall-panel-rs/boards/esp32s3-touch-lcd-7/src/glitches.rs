//! Logs what annoys on the screen, in a build with the feature of that name. In any other, this does
//! nothing.
//!
//! Each new picture is read whole from PSRAM for it, so what follows comes later than without. That
//! time isn't held against the panel.
#[cfg(not(feature = "glitches"))]
pub(crate) use off::Glitches;
#[cfg(feature = "glitches")]
pub(crate) use on::Glitches;

#[cfg(feature = "glitches")]
mod on {
    use embassy_time::Instant;
    use embedded_graphics::pixelcolor::Rgb565;
    use esp32s3_touch_lcd_7::board::Lcd7;
    use esp32s3_touch_lcd_7::panel::WIDTH;
    use terrazzo_wall_glitches::{Picture, Watch};
    use terrazzo_wall_panel::WallPanel;
    use terrazzo_wall_remote::Display;

    use crate::{log, memory};

    pub(crate) struct Glitches {
        watch: Watch,
        /// Since when the panel has looked for no finger.
        busy_since: Instant,
        /// How much of that was for this.
        own_ms: u64,
        slowest_ms: u64,
        resyncs: u32,
    }

    impl Glitches {
        pub(crate) fn new() -> Self {
            log!("glitches: looking for them");
            Self {
                watch: memory::home(|| Watch::new(WIDTH)),
                busy_since: Instant::now(),
                own_ms: 0,
                slowest_ms: 0,
                resyncs: 0,
            }
        }

        /// What the panel was busy with is done. To be called before it waits for more, and before it
        /// takes what the finger did meanwhile.
        pub(crate) fn worked(&mut self) {
            let ms = self.busy_since.elapsed().as_millis();
            let ms = ms.saturating_sub(core::mem::take(&mut self.own_ms));
            self.watch.busy(self.busy_since.as_millis(), ms);
            self.busy_since = Instant::now();
        }

        /// It waited for something to do until now.
        pub(crate) fn rested(&mut self) {
            self.busy_since = Instant::now();
            self.own_ms = 0;
        }

        pub(crate) fn touched(&mut self, at_ms: Option<u64>, is_down: bool) {
            let at_ms = at_ms.unwrap_or_else(|| Instant::now().as_millis());
            memory::home(|| self.watch.touched(at_ms, is_down));
        }

        /// What is touched is marked on the glass now, or no longer.
        pub(crate) fn marked(&mut self) {
            memory::home(|| self.watch.marked(Instant::now().as_millis()));
        }

        /// Takes what is on the glass since just now.
        pub(crate) fn shown(&mut self, panel: &WallPanel<Rgb565>, board: &mut Lcd7) {
            let begun = Instant::now();
            if panel.is_marked() {
                self.marked();
            }
            let client = panel.client();
            let picture = Picture {
                at_ms: begun.as_millis(),
                page: client.screen().unwrap_or("nothing"),
                turn: client.turn_number(),
                pixels: board.shown().pixels(),
            };
            memory::home(|| self.watch.frame(picture));
            let ms = begun.elapsed().as_millis();
            self.own_ms = self.own_ms.saturating_add(ms);
            if ms > self.slowest_ms {
                self.slowest_ms = ms;
                log!("glitches: looking at a picture takes {ms} ms");
            }
        }

        /// Logs what was wrong. `display` is what the glass says of itself.
        pub(crate) fn tell(&mut self, display: Option<&Display>) {
            if let Some(display) = display
                && display.resyncs > self.resyncs
            {
                self.resyncs = display.resyncs;
                log!(
                    "glitch: the glass showed rows out of step, at {} ms",
                    display.resync_at_ms
                );
            }
            for glitch in memory::home(|| self.watch.take(Instant::now().as_millis())) {
                log!("glitch: {glitch}");
            }
        }
    }
}

#[cfg(not(feature = "glitches"))]
mod off {
    use embedded_graphics::pixelcolor::Rgb565;
    use esp32s3_touch_lcd_7::board::Lcd7;
    use terrazzo_wall_panel::WallPanel;
    use terrazzo_wall_remote::Display;

    pub(crate) struct Glitches;

    #[expect(
        clippy::unused_self,
        clippy::needless_pass_by_ref_mut,
        reason = "as the one that does something"
    )]
    impl Glitches {
        pub(crate) fn new() -> Self {
            Self
        }
        pub(crate) fn worked(&mut self) {}
        pub(crate) fn rested(&mut self) {}
        pub(crate) fn touched(&mut self, _: Option<u64>, _: bool) {}
        pub(crate) fn marked(&mut self) {}
        pub(crate) fn shown(&mut self, _: &WallPanel<Rgb565>, _: &mut Lcd7) {}
        pub(crate) fn tell(&mut self, _: Option<&Display>) {}
    }
}
