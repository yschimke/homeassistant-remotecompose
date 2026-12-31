//! The card styles to choose from.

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
