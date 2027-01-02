//! The screens beside the one on the glass, drawn ahead into frames of their own.
use embedded_graphics::pixelcolor::Rgb565;
use esp32s3_touch_lcd_7::board::Lcd7;
use esp32s3_touch_lcd_7::panel::Frame;
use rc_device::{Board as _, MonoFonts};
use terrazzo_wall_panel::{PanelFonts, Prepared, Slide, WallPanel};

use crate::{log, memory};

/// A frame for each way to page, once there has been need for one. Each takes 750 KB of PSRAM.
#[derive(Default)]
pub(crate) struct Spares([Option<Frame>; 2]);

impl Spares {
    /// Does a step for the screen on one side, or the other if that is ready. False when both are.
    pub(crate) fn prepare(
        &mut self,
        panel: &mut WallPanel<Rgb565>,
        board: &mut Lcd7,
        fonts: &PanelFonts<MonoFonts>,
    ) -> bool {
        let time = board.time();
        // On before back: more go that way.
        for (forward, spare) in [true, false].into_iter().zip(&mut self.0) {
            if spare.is_none() {
                *spare = Frame::new();
            }
            let Some(spare) = spare else {
                return false;
            };
            // It stays in PSRAM: what is shown needs the internal memory more.
            let Ok(done) = memory::home(|| panel.prepare(forward, time, spare, fonts));
            if done == Prepared::Some {
                return true;
            }
        }
        false
    }

    /// Shows the frame on the glass and one of these side by side, from the next refresh on.
    pub(crate) fn slide(&self, slide: Slide, board: &mut Lcd7) {
        let [on, back] = &self.0;
        let Some(spare) = (if slide.forward { on } else { back }) else {
            return;
        };
        let (shift, rows) = (slide.shift as usize, slide.rows as usize);
        if let Err(error) = board.slide(spare, slide.forward, shift, rows) {
            log!("screen: {error}");
        }
    }

    /// After a frame was shown: if that turned away from a screen, its frame stays ready here.
    pub(crate) fn keep_gone(&mut self, panel: &mut WallPanel<Rgb565>, board: &mut Lcd7) {
        let [on, back] = &mut self.0;
        panel.keep_gone(|forward| {
            let spare = if forward { on } else { back };
            if spare.is_none() {
                *spare = Frame::new();
            }
            let Some(spare) = spare else {
                return false;
            };
            board.exchange(spare);
            true
        });
    }

    /// After a turn to a screen that is ready: has the board draw on the frame it is in.
    pub(crate) fn turned(&mut self, panel: &mut WallPanel<Rgb565>, board: &mut Lcd7) -> bool {
        let Some(forward) = panel.take_turned() else {
            return false;
        };
        let [on, back] = &mut self.0;
        let spare = if forward { on } else { back };
        let Some(spare) = spare else {
            return false;
        };
        board.exchange(spare);
        true
    }
}
