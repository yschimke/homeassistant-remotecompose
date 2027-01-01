//! The card styles to choose from, and what a panel keeps of what was chosen on it.
use alloc::string::String;

/// How many of [`STYLES`] draw best on a panel. The README's "Which look to use" says why.
pub const RECOMMENDED: usize = 6;

/// Every card style, as its id and its name: those that suit a panel first, best first. They are the
/// `THEMES` of the integration's `wall_api.py`.
pub const STYLES: [(&str, &str); 24] = [
    ("home-assistant", "Home Assistant"),
    ("ev-dash", "EV Dash"),
    ("classic", "Classic"),
    ("ikea", "IKEA Showroom"),
    ("braun", "Braun"),
    ("lcd", "LCD"),
    ("expressive", "Material 3 Expressive"),
    ("trinitron", "Trinitron"),
    ("nixie", "Nixie"),
    ("console", "Console"),
    ("mushroom", "Mushroom"),
    ("bubble", "Bubble"),
    ("minimalist", "UI Minimalist"),
    ("cupertino", "Control Centre"),
    ("catppuccin", "Catppuccin"),
    ("obsidian", "Obsidian Minimal"),
    ("noctis", "Noctis"),
    ("lcars", "LCARS · Starship"),
    ("arctic", "Arctic"),
    ("aeon", "Aeon"),
    ("aurora", "Aurora"),
    ("engineered", "Engineered"),
    ("cockpit", "Cockpit"),
    ("rugged", "Rugged Digital"),
];

/// The style with this id, as it was kept. `None` if it is damaged, or none that this build knows.
pub fn known_style(id: &[u8]) -> Option<&'static str> {
    let mut ids = STYLES.iter().map(|(known, _)| *known);
    ids.find(|known| known.as_bytes() == id)
}

/// What was chosen on the panel, as it is kept for the next start. What wasn't is as the build has it.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Kept {
    /// The card style's id.
    pub style: Option<&'static str>,
    /// Whether the bar stays on the screen.
    pub keeps_bar: Option<bool>,
}

const BAR_STAYS: &str = "bar=stays";
const BAR_GOES: &str = "bar=goes";

impl Kept {
    /// Reads what [`to_text`](Self::to_text) gave: the style's id in the first line, as older builds
    /// wrote it by itself, and the bar in the next. What is damaged, or unknown to this build, counts
    /// as not chosen.
    pub fn from_bytes(bytes: &[u8]) -> Self {
        let mut lines = bytes.split(|byte| *byte == b'\n');
        Self {
            style: lines.next().and_then(known_style),
            keeps_bar: lines.next().and_then(|line| {
                let is = |text: &str| line == text.as_bytes();
                (is(BAR_STAYS) || is(BAR_GOES)).then(|| is(BAR_STAYS))
            }),
        }
    }

    /// The text to keep.
    pub fn to_text(self) -> String {
        let mut text = String::from(self.style.unwrap_or_default());
        if let Some(stays) = self.keeps_bar {
            let bar = if stays { BAR_STAYS } else { BAR_GOES };
            text.push('\n');
            text.push_str(bar);
        }
        text
    }

    /// This, with what `newer` has in place of its own.
    #[must_use]
    pub fn with(self, newer: Self) -> Self {
        Self {
            style: newer.style.or(self.style),
            keeps_bar: newer.keeps_bar.or(self.keeps_bar),
        }
    }
}
