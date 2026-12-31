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
    /// Where the values come from: `sample`, `demo` or `home-assistant`.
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
    /// How much of the stack drawing has used. None, when nothing is drawn.
    pub drawing_stack: Option<StackUse>,
    /// The Wi-Fi signal, in dBm.
    pub signal: Option<i32>,
    /// How often the Wi-Fi link was lost.
    pub links_lost: u32,
    /// How it gets on with Home Assistant. None, for the made-up home.
    pub home: Option<Connection>,
    /// The screen is from before the last restart: Home Assistant has yet to answer.
    pub is_saved: bool,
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
    /// Frames drawn, and turns to a page that was drawn ahead.
    pub frames: u32,
    /// How long the last one took.
    pub last_draw_ms: u32,
    /// How long the slowest one took, since the restart.
    pub slowest_draw_ms: u32,
    /// How the glass gets its picture. None, when nothing is drawn.
    pub display: Option<Display>,
    /// It takes updates packed.
    pub takes_packed: bool,
}

/// How the glass gets its picture, which it can't keep by itself. The counts are since the last
/// restart.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize)]
pub struct Display {
    /// It gets one now. If not, it shows an old one or none.
    pub is_on: bool,
    /// It has got one for long enough that a build may stay.
    pub is_steady: bool,
    /// How often it stopped getting one.
    pub stops: u32,
    /// Drawn pictures that it didn't take in time. They are tried again.
    pub missed: u32,
    /// How often its rows were out of step and put right, which shows for a moment.
    pub resyncs: u32,
    /// When that last happened, by the panel's clock, or 0.
    pub resync_at_ms: u64,
    /// Copies of rows that the DMA finished without saying so. They do no harm.
    pub unmarked: u32,
    /// The core copies the rows for it, and not the DMA.
    pub is_by_cpu: bool,
    /// The DMA's copy that never ended. The core copies since.
    pub failed_copy: Option<FailedCopy>,
}

/// What the DMA was at when a copy was given up, as its registers have it.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize)]
pub struct FailedCopy {
    /// When that was noticed, by the panel's clock.
    pub at_ms: u64,
    /// `DMA_IN_INT_RAW`.
    pub in_events: u32,
    /// `DMA_OUT_INT_RAW`.
    pub out_events: u32,
    /// `DMA_IN_STATE`.
    pub in_state: u32,
    /// `DMA_OUT_STATE`.
    pub out_state: u32,
    /// `DMA_INFIFO_STATUS`.
    pub in_fifo: u32,
    /// The first word of the last descriptor that it was to write.
    pub last: u32,
    /// Where in the picture: the first of its 96 parts, and 256 times how many.
    pub place: u32,
    /// [`Display::resyncs`] until then.
    pub resyncs: u32,
    /// [`Display::unmarked`] until then.
    pub unmarked: u32,
}

/// Free memory, in bytes.
#[derive(Clone, Copy, Debug, Default, Serialize)]
pub struct Memory {
    /// Of the chip's own.
    pub internal: usize,
    /// The least that was free of it since the last restart.
    pub internal_lowest: usize,
    /// When that was, by the panel's clock.
    pub internal_lowest_at_ms: u64,
    /// The largest piece of that, unless the panel was too busy to tell.
    pub internal_largest: Option<usize>,
    /// The largest piece of more than 4 KB that was taken from it at once since the radio is up,
    /// by the core that has to leave it to the radio. There should be none.
    pub internal_taken: Option<usize>,
    /// Of the PSRAM.
    pub psram: usize,
    /// The largest piece of that, unless the panel was too busy to tell.
    pub psram_largest: Option<usize>,
}

/// How much of a thread's stack is used, in bytes.
#[derive(Clone, Copy, Debug, Serialize)]
pub struct StackUse {
    /// All there is.
    pub size: usize,
    /// The most that was used at any moment since the last restart.
    pub most_used: usize,
}

/// How a panel gets on with its Home Assistant.
#[derive(Clone, Debug, Default, Serialize)]
pub struct Connection {
    /// Where it is, or where it failed: `name lookup`, `connecting`, `TLS`, `signing in` or
    /// `connected`.
    pub step: &'static str,
    /// How long each of those took, the last time.
    pub name_ms: Option<u32>,
    /// See [`name_ms`](Self::name_ms).
    pub connect_ms: Option<u32>,
    /// See [`name_ms`](Self::name_ms).
    pub tls_ms: Option<u32>,
    /// See [`name_ms`](Self::name_ms).
    pub sign_in_ms: Option<u32>,
    /// How many connections there were. A tap ends one.
    pub connections: u32,
    /// Requests that were answered.
    pub answers: u32,
    /// How many of those asked for what has changed.
    pub polls: u32,
    /// When the last answer came, by the panel's clock.
    pub answered_at_ms: u64,
    /// Requests that had no answer.
    pub failures: u32,
    /// How many of those since the last good answer.
    pub failures_in_a_row: u32,
    /// Why the last of them had none.
    pub last_error: String,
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
