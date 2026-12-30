//! The fonts a panel can have.
use embedded_graphics::draw_target::DrawTarget;
use embedded_graphics::geometry::Point;
use rc_device::{MonoFonts, Typeface, Typefaces};
use rc_player::{Family, FontMetrics, FontSpec, Fonts};

/// Every weight, as Roboto Regular. See `fonts/README.md`.
static ROBOTO: Typefaces<'static> = Typefaces::new(&[Typeface {
    families: &[Family::Default, Family::SansSerif],
    file: include_bytes!("../fonts/roboto.face"),
}]);

/// What a panel writes with. What it doesn't use isn't in a build that names it in a constant.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Lettering {
    /// The player's own plain bitmap font, which takes the least room. Its large letters are small
    /// ones enlarged.
    #[default]
    Plain,
    /// Roboto Regular, with real large letters. It takes about 220 KB.
    Roboto,
}

impl Lettering {
    /// The one called `plain` or `roboto`.
    pub const fn named(name: &str) -> Option<Self> {
        match name.as_bytes() {
            b"plain" => Some(Self::Plain),
            b"roboto" => Some(Self::Roboto),
            _ => None,
        }
    }
}

impl Fonts for Lettering {
    fn metrics(&self, font: &FontSpec<'_>) -> FontMetrics {
        match self {
            Self::Plain => MonoFonts.metrics(font),
            Self::Roboto => ROBOTO.metrics(font),
        }
    }

    fn advance(&self, font: &FontSpec<'_>, c: char) -> f32 {
        match self {
            Self::Plain => MonoFonts.advance(font, c),
            Self::Roboto => ROBOTO.advance(font, c),
        }
    }

    fn draw<D: DrawTarget>(
        &self,
        font: &FontSpec<'_>,
        c: char,
        baseline: Point,
        color: D::Color,
        target: &mut D,
    ) -> Result<(), D::Error> {
        match self {
            Self::Plain => MonoFonts.draw(font, c, baseline, color, target),
            Self::Roboto => ROBOTO.draw(font, c, baseline, color, target),
        }
    }
}
