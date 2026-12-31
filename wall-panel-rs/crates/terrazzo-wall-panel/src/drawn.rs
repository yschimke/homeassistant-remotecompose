//! A target that knows whether anything was drawn, for a board that swaps frames only then.
use embedded_graphics::Pixel;
use embedded_graphics::draw_target::DrawTarget;
use embedded_graphics::geometry::{Dimensions, Point};
use embedded_graphics::primitives::Rectangle;
use rc_player::ReadPixels;

pub(crate) struct Drawn<'a, D> {
    pub(crate) on: &'a mut D,
    pub(crate) any: bool,
}

impl<D: Dimensions> Dimensions for Drawn<'_, D> {
    fn bounding_box(&self) -> Rectangle {
        self.on.bounding_box()
    }
}

impl<D: DrawTarget> DrawTarget for Drawn<'_, D> {
    type Color = D::Color;
    type Error = D::Error;

    fn draw_iter<I>(&mut self, pixels: I) -> Result<(), Self::Error>
    where
        I: IntoIterator<Item = Pixel<Self::Color>>,
    {
        self.any = true;
        self.on.draw_iter(pixels)
    }

    fn fill_contiguous<I>(&mut self, area: &Rectangle, colors: I) -> Result<(), Self::Error>
    where
        I: IntoIterator<Item = Self::Color>,
    {
        self.any = true;
        self.on.fill_contiguous(area, colors)
    }

    fn fill_solid(&mut self, area: &Rectangle, color: Self::Color) -> Result<(), Self::Error> {
        self.any = true;
        self.on.fill_solid(area, color)
    }
}

impl<D: ReadPixels> ReadPixels for Drawn<'_, D> {
    fn read_pixels(&self, at: Point, into: &mut [D::Color]) {
        self.on.read_pixels(at, into);
    }
}
