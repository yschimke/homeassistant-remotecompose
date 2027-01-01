//! A frame buffer that can be saved.
use std::convert::Infallible;
use std::fs::File;
use std::path::Path;

use embedded_graphics::Pixel;
use embedded_graphics::draw_target::DrawTarget;
use embedded_graphics::geometry::{Dimensions, OriginDimensions, Point, Size};
use embedded_graphics::pixelcolor::{IntoStorage, Rgb565, Rgb888, RgbColor};
use rc_player::ReadPixels;

use crate::Failure;

#[derive(Clone)]
pub(crate) struct Screen {
    size: Size,
    pixels: Vec<Rgb565>,
}

impl Screen {
    pub(crate) fn new(width: u32, height: u32) -> Self {
        Self {
            size: Size::new(width, height),
            pixels: vec![Rgb565::BLACK; (width * height) as usize],
        }
    }

    /// Each pixel as the panel has it.
    pub(crate) fn raw(&self) -> Vec<u16> {
        self.pixels
            .iter()
            .map(|pixel| pixel.into_storage())
            .collect()
    }

    /// As a PNG.
    pub(crate) fn save(&self, path: &Path) -> Result<(), Failure> {
        let pixels = self.pixels.iter().map(|&pixel| Rgb888::from(pixel));
        let bytes: Vec<u8> = pixels.flat_map(|p| [p.r(), p.g(), p.b()]).collect();
        let mut png = png::Encoder::new(File::create(path)?, self.size.width, self.size.height);
        png.set_color(png::ColorType::Rgb);
        png.write_header()?.write_image_data(&bytes)?;
        Ok(())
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
            if let (Ok(x), Ok(y)) = (u32::try_from(at.x), u32::try_from(at.y))
                && x < self.size.width
                && y < self.size.height
            {
                self.pixels[(y * self.size.width + x) as usize] = color;
            }
        }
        Ok(())
    }
}
