use alloc::string::String;
use alloc::vec::Vec;

use serde::Serialize;

/// How a panel is. It names no network, server or token.
#[derive(Clone, Debug, Default, Serialize)]
pub struct Status {
    /// `normal` or `safe`.
    pub mode: &'static str,
    /// The build, as its maker names it.
    pub version: &'static str,
    /// Where the values come from: `sample` or `home-assistant`.
    pub source: &'static str,
    /// Since the last restart.
    pub uptime_ms: u64,
    /// The app slot it runs from.
    pub slot: Option<u32>,
    /// This build isn't confirmed yet: a restart goes back to the one before.
    pub on_trial: bool,
    /// Runs in a row that ended by themselves, before this one.
    pub crashes: u32,
    /// Why the last run ended, if it said.
    pub last_stop: String,
    /// How far each core had got then.
    pub last_steps: Vec<&'static str>,
    /// How far each core has got.
    pub steps: Vec<&'static str>,
    /// Another firmware had left the second core on.
    pub second_core_was_on: bool,
    /// What is free.
    pub memory: Memory,
    /// The Wi-Fi signal, in dBm.
    pub signal: Option<i32>,
    /// How often the Wi-Fi link was lost.
    pub links_lost: u32,
    /// The dashboard's `url_path`.
    pub dashboard: String,
    /// The screen's id.
    pub screen: String,
    /// Which screen, from 0, of how many.
    pub position: [usize; 2],
    /// Cards that can't be shown, with why.
    pub errors: Vec<CardError>,
    /// Cards that are on no screen, because there is no design for them.
    pub left_out: Vec<LeftOut>,
    /// The line at the bottom of the screen.
    pub line: String,
    /// Frames drawn.
    pub frames: u32,
    /// How long the last one took.
    pub last_draw_ms: u32,
    /// How long the slowest one took, since the restart.
    pub slowest_draw_ms: u32,
    /// It takes updates packed.
    pub takes_packed: bool,
}

/// Free memory, in bytes.
#[derive(Clone, Copy, Debug, Default, Serialize)]
pub struct Memory {
    /// Of the chip's own.
    pub internal: usize,
    /// The least that was free of it since the last restart.
    pub internal_lowest: usize,
    /// The largest piece of that, unless the panel was too busy to tell.
    pub internal_largest: Option<usize>,
    /// Of the PSRAM.
    pub psram: usize,
    /// The largest piece of that, unless the panel was too busy to tell.
    pub psram_largest: Option<usize>,
}

/// A card that can't be shown.
#[derive(Clone, Debug, PartialEq, Eq, Serialize)]
pub struct CardError {
    /// The screen it's on.
    pub screen: String,
    /// Why.
    pub error: String,
}

/// A card that is on no screen.
#[derive(Clone, Debug, PartialEq, Eq, Serialize)]
pub struct LeftOut {
    /// Its place in the dashboard: view, section and card, from 0.
    pub card: String,
    /// What kind it is.
    pub kind: String,
}

/// What came of an update, or of anything else that has only one thing to say.
#[derive(Clone, Copy, Debug, Serialize)]
pub struct Update<'a> {
    /// It was done.
    pub ok: bool,
    /// What happens next, or what was wrong.
    pub message: &'a str,
}

impl Status {
    /// As JSON.
    pub fn to_json(&self) -> String {
        serde_json::to_string(self).unwrap_or_default()
    }
}

impl Update<'_> {
    /// As JSON.
    pub fn to_json(self) -> String {
        serde_json::to_string(&self).unwrap_or_default()
    }
}
