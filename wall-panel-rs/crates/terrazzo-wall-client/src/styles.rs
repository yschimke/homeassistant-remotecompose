//! The card styles to choose from, and what a panel keeps of what was chosen on it.
use alloc::format;
use alloc::string::{String, ToString};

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

/// What Home Assistant has set for this panel, of what a start needs before it answers. What it
/// hasn't is as the build has it.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct SetUp {
    /// In place of [`Config::scale`](crate::Config::scale).
    pub scale: Option<f32>,
    /// In place of [`Config::font_scale`](crate::Config::font_scale).
    pub font_scale: Option<f32>,
    /// The dashboard to start on, in place of [`Config::dashboard`](crate::Config::dashboard).
    pub start: Option<String>,
    /// In place of [`Config::layout`](crate::Config::layout).
    pub layout: Option<String>,
}

/// What was chosen on the panel or for it, as it is kept for the next start. What wasn't is as the
/// build has it.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Kept {
    /// The card style's id.
    pub style: Option<&'static str>,
    /// Whether the bar stays on the screen.
    pub keeps_bar: Option<bool>,
    /// What Home Assistant has set, all of it.
    pub set_up: Option<SetUp>,
}

const BAR_STAYS: &str = "bar=stays";
const BAR_GOES: &str = "bar=goes";
const SCALE: &str = "scale=";
const FONT_SCALE: &str = "text=";
const START: &str = "start=";
const LAYOUT: &str = "layout=";

impl Kept {
    /// Reads what [`to_text`](Self::to_text) gave: the style's id in the first line, as older builds
    /// wrote it by itself, the bar in the next, and then what Home Assistant has set, each by its name.
    /// What is damaged, or unknown to this build, counts as not chosen.
    pub fn from_bytes(bytes: &[u8]) -> Self {
        let mut lines = bytes.split(|byte| *byte == b'\n');
        let mut kept = Self {
            style: lines.next().and_then(known_style),
            ..Self::default()
        };
        let mut set_up = SetUp::default();
        for line in lines.filter_map(|line| core::str::from_utf8(line).ok()) {
            if line == BAR_STAYS || line == BAR_GOES {
                kept.keeps_bar = Some(line == BAR_STAYS);
                continue;
            }
            let number = |text: &str| text.parse().ok().filter(|n: &f32| (0.5..=8.0).contains(n));
            let text = |text: &str| Some(text.to_string()).filter(|text| !text.is_empty());
            if let Some(scale) = line.strip_prefix(SCALE) {
                set_up.scale = number(scale);
            } else if let Some(scale) = line.strip_prefix(FONT_SCALE) {
                set_up.font_scale = number(scale);
            } else if let Some(start) = line.strip_prefix(START) {
                set_up.start = text(start);
            } else if let Some(layout) = line.strip_prefix(LAYOUT) {
                set_up.layout = text(layout);
            }
        }
        kept.set_up = Some(set_up).filter(|set_up| *set_up != SetUp::default());
        kept
    }

    /// The text to keep.
    pub fn to_text(&self) -> String {
        let mut text = String::from(self.style.unwrap_or_default());
        // Older builds look for the bar in the second line, whatever it has.
        if self.keeps_bar.is_some() || self.set_up.is_some() {
            text.push('\n');
        }
        text.push_str(match self.keeps_bar {
            Some(true) => BAR_STAYS,
            Some(false) => BAR_GOES,
            None => "",
        });
        if let Some(set_up) = &self.set_up {
            if let Some(scale) = set_up.scale {
                text.push_str(&format!("\n{SCALE}{scale}"));
            }
            if let Some(scale) = set_up.font_scale {
                text.push_str(&format!("\n{FONT_SCALE}{scale}"));
            }
            for (name, value) in [(START, &set_up.start), (LAYOUT, &set_up.layout)] {
                if let Some(value) = value.as_ref().filter(|value| !value.contains('\n')) {
                    text.push_str(&format!("\n{name}{value}"));
                }
            }
        }
        text
    }

    /// This, with what `newer` has in place of its own.
    #[must_use]
    pub fn with(self, newer: Self) -> Self {
        Self {
            style: newer.style.or(self.style),
            keeps_bar: newer.keeps_bar.or(self.keeps_bar),
            set_up: newer.set_up.or(self.set_up),
        }
    }
}
