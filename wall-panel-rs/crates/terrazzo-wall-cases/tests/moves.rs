//! Each document has something new to draw in each of its frames.
use std::convert::Infallible;

use embedded_graphics::Pixel;
use embedded_graphics::prelude::*;
use rc_player::{
    FontMetrics, FontSpec, Fonts, LiveDocument, LoadOptions, Rgb565, Time, TouchEvent, TouchPhase,
};
use terrazzo_wall_cases::{CASES, Moves, finger};

struct Screen(Vec<Rgb565>);

impl OriginDimensions for Screen {
    fn size(&self) -> Size {
        Size::new(800, 480)
    }
}

impl DrawTarget for Screen {
    type Color = Rgb565;
    type Error = Infallible;

    fn draw_iter<I: IntoIterator<Item = Pixel<Rgb565>>>(
        &mut self,
        on: I,
    ) -> Result<(), Infallible> {
        for Pixel(at, color) in on {
            if self.bounding_box().contains(at) {
                self.0[(at.y * 800 + at.x) as usize] = color;
            }
        }
        Ok(())
    }
}

/// Each character is a box as large as its code.
struct Boxes;

impl Fonts for Boxes {
    fn metrics(&self, font: &FontSpec<'_>) -> FontMetrics {
        FontMetrics {
            ascent: font.size,
            descent: 0.0,
        }
    }

    fn advance(&self, font: &FontSpec<'_>, _: char) -> f32 {
        font.size * 0.6
    }

    fn draw<D: DrawTarget>(
        &self,
        font: &FontSpec<'_>,
        c: char,
        at: Point,
        color: D::Color,
        target: &mut D,
    ) -> Result<(), D::Error> {
        let size = Size::new((font.size * 0.5) as u32, u32::from(c) % 16);
        target.fill_solid(
            &embedded_graphics::primitives::Rectangle::new(at, size),
            color,
        )
    }
}

#[test]
fn every_frame_differs_from_the_last() {
    for case in CASES {
        let size = Size::new(800, 480);
        let mut live =
            LiveDocument::load(case.document.to_vec(), size, LoadOptions::default()).unwrap();
        live.set_scale(1.5);
        let mut last = Vec::new();
        for i in 0..40_u64 {
            let ms = match case.moves {
                Moves::Time(step) => i * u64::from(step),
                Moves::Finger => {
                    let phase = if i == 0 {
                        TouchPhase::Down
                    } else {
                        TouchPhase::Drag
                    };
                    let [x, y] = finger(i as u32);
                    live.touch(TouchEvent { phase, x, y });
                    i * 16
                }
            };
            let time = Time::at(ms).with_epoch(1_767_355_200_000 + ms as i64);
            let mut screen = Screen(vec![Rgb565::BLACK; 800 * 480]);
            live.step(time, &mut screen, &Boxes).unwrap();
            let is_drawn = screen.0.iter().any(|&pixel| pixel != Rgb565::BLACK);
            assert!(is_drawn, "{}, frame {i} isn't drawn", case.name);
            assert!(screen.0 != last, "{}, frame {i}", case.name);
            last = screen.0;
        }
    }
}
