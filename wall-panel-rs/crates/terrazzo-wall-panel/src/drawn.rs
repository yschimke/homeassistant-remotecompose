//! Targets that know whether anything was drawn, for a board that swaps frames only then, and that stop
//! when a finger comes down.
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

/// Why a document wasn't drawn to its end.
pub(crate) enum Stop<E> {
    /// A finger came down.
    Touched,
    Failed(E),
}

/// Fails as soon as `stops` says so. The player then draws all of the document the next time.
pub(crate) struct Stopping<'a, D> {
    pub(crate) on: &'a mut D,
    pub(crate) stops: fn() -> bool,
}

impl<D: DrawTarget> Stopping<'_, D> {
    fn go_on(&self) -> Result<(), Stop<D::Error>> {
        if (self.stops)() {
            Err(Stop::Touched)
        } else {
            Ok(())
        }
    }
}

impl<D: Dimensions> Dimensions for Stopping<'_, D> {
    fn bounding_box(&self) -> Rectangle {
        self.on.bounding_box()
    }
}

impl<D: DrawTarget> DrawTarget for Stopping<'_, D> {
    type Color = D::Color;
    type Error = Stop<D::Error>;

    fn draw_iter<I>(&mut self, pixels: I) -> Result<(), Self::Error>
    where
        I: IntoIterator<Item = Pixel<Self::Color>>,
    {
        self.go_on()?;
        self.on.draw_iter(pixels).map_err(Stop::Failed)
    }

    fn fill_contiguous<I>(&mut self, area: &Rectangle, colors: I) -> Result<(), Self::Error>
    where
        I: IntoIterator<Item = Self::Color>,
    {
        self.go_on()?;
        self.on.fill_contiguous(area, colors).map_err(Stop::Failed)
    }

    fn fill_solid(&mut self, area: &Rectangle, color: Self::Color) -> Result<(), Self::Error> {
        self.go_on()?;
        self.on.fill_solid(area, color).map_err(Stop::Failed)
    }
}

impl<D: ReadPixels> ReadPixels for Stopping<'_, D> {
    fn read_pixels(&self, at: Point, into: &mut [D::Color]) {
        self.on.read_pixels(at, into);
    }
}
