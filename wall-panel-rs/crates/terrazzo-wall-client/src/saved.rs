//! What a panel saves of its first view, to show it after a restart until Home Assistant answers.
use alloc::collections::BTreeMap;
use alloc::string::String;
use alloc::vec::Vec;

use serde::{Deserialize, Serialize};
use serde_json::Value as Json;

use crate::{Value, WallClient};

/// Counts up when what is below means something else.
pub(crate) const FORMAT: u32 = 1;

#[derive(Serialize, Deserialize)]
pub(crate) struct Saved {
    pub(crate) format: u32,
    /// What it was asked for with: another dashboard, size or look is another view.
    pub(crate) asked: String,
    pub(crate) screens: Vec<SavedScreen>,
}

#[derive(Serialize, Deserialize)]
pub(crate) struct SavedScreen {
    pub(crate) id: String,
    pub(crate) design: String,
    pub(crate) values: BTreeMap<String, Json>,
}

/// As the API has it. A number that JSON has no form for is null there too.
pub(crate) fn json(value: &Value) -> Json {
    match value {
        Value::Bool(is_on) => Json::from(*is_on),
        Value::Int(number) => Json::from(*number),
        Value::Float(number) => Json::from(*number),
        Value::Text(text) => Json::from(text.as_str()),
    }
}

/// The designs as one piece: each one's name and contents, each with its length before it. `None`
/// without the memory for it.
pub(crate) fn pack<'a>(
    designs: impl Iterator<Item = (&'a str, &'a [u8])> + Clone,
) -> Option<Vec<u8>> {
    let parts = designs.clone().flat_map(|(sha, rc)| [sha.len(), rc.len()]);
    let bytes = parts.fold(0_usize, |sum, part| {
        sum.saturating_add(4).saturating_add(part)
    });
    let mut packed = Vec::new();
    packed.try_reserve_exact(bytes).ok()?;
    for (sha, rc) in designs {
        for part in [sha.as_bytes(), rc] {
            packed.extend((part.len() as u32).to_le_bytes());
            packed.extend(part);
        }
    }
    Some(packed)
}

/// The packed designs that go into `most` bytes, each one whole: one that is too large doesn't cost
/// the ones after it. `None` without the memory for them.
pub fn fitting(packed: &[u8], most: usize) -> Option<Vec<u8>> {
    let mut fit = Vec::new();
    fit.try_reserve_exact(most.min(packed.len())).ok()?;
    let mut rest = packed;
    while let Some(bytes) = record(rest) {
        let (one, after) = rest.split_at_checked(bytes)?;
        if fit.len().saturating_add(bytes) <= most {
            fit.extend_from_slice(one);
        }
        rest = after;
    }
    Some(fit)
}

/// How many bytes the first design takes, with its name and the lengths. `None` if it isn't whole.
fn record(packed: &[u8]) -> Option<usize> {
    let mut end = 0_usize;
    for _ in 0..2 {
        let (length, _) = packed.get(end..)?.split_first_chunk::<4>()?;
        let length = u32::from_le_bytes(*length) as usize;
        end = end.checked_add(4)?.checked_add(length)?;
    }
    (end <= packed.len()).then_some(end)
}

/// As many of them as can be read, and as there is memory for.
pub(crate) fn unpack(mut packed: &[u8]) -> BTreeMap<String, Vec<u8>> {
    let mut part = || {
        let (length, rest) = packed.split_first_chunk::<4>()?;
        let (part, rest) = rest.split_at_checked(u32::from_le_bytes(*length) as usize)?;
        packed = rest;
        Some(part)
    };
    let mut designs = BTreeMap::new();
    while let Some((sha, rc)) = part().and_then(|sha| Some((sha, part()?))) {
        if let Ok(sha) = core::str::from_utf8(sha)
            && !rc.is_empty()
        {
            let mut design = Vec::new();
            if design.try_reserve_exact(rc.len()).is_err() {
                break;
            }
            design.extend_from_slice(rc);
            designs.insert(sha.into(), design);
        }
    }
    designs
}

/// How long after a start the first save is: by then the values are in, and Wi-Fi has settled.
const FIRST_MS: u64 = 30_000;
/// How long after a save the next one is: flash wears out, and drawing waits while it is written.
const EVERY_MS: u64 = 60 * 60 * 1000;
/// How long until another look when there was nothing to save.
const LOOK_MS: u64 = 60_000;

/// What to write, for [`WallClient::restore`] to have after a restart.
#[derive(Debug, PartialEq, Eq)]
pub struct Save {
    /// The designs, if they aren't those written last. Write them before the text. Without room for
    /// all of them, write what [`fitting`] leaves.
    pub designs: Option<Vec<u8>>,
    /// The first view and its values.
    pub text: String,
}

/// Decides when there is something to save, and what.
#[derive(Default)]
pub struct Saver {
    home: String,
    written: String,
    designs: Vec<String>,
    look_at: Option<u64>,
}

impl Saver {
    /// `home` is what [`WallClient::restore`] is given.
    pub fn new(home: &str) -> Self {
        Self {
            home: home.into(),
            ..Self::default()
        }
    }

    /// Shows what was saved before a restart. See [`WallClient::restore`].
    pub fn restore(&mut self, client: &mut WallClient, text: &[u8], designs: &[u8]) -> bool {
        let is_shown = client.restore(&self.home, text, designs);
        if is_shown {
            self.designs = client.designs().map(String::from).collect();
            self.written = String::from_utf8_lossy(text).into_owned();
        }
        is_shown
    }

    /// What to save now, if anything. Once it is given, it counts as written.
    pub fn next(&mut self, client: &WallClient, now_ms: u64) -> Option<Save> {
        if now_ms < *self.look_at.get_or_insert(now_ms.saturating_add(FIRST_MS)) {
            return None;
        }
        self.look_at = Some(now_ms.saturating_add(LOOK_MS));
        let text = client.saved(&self.home)?;
        if text == self.written {
            return None;
        }
        self.look_at = Some(now_ms.saturating_add(EVERY_MS));
        let shas: Vec<String> = client.designs().map(String::from).collect();
        let designs = shas.iter().map(String::as_str);
        let designs = designs.map(|sha| (sha, client.design(sha).unwrap_or_default()));
        let designs = if shas == self.designs {
            None
        } else {
            Some(pack(designs)?)
        };
        self.designs = shas;
        self.written.clone_from(&text);
        Some(Save { designs, text })
    }

    /// What was written is no longer what a restart should show: saves again as soon as after a
    /// start, not after an hour.
    pub fn hurry(&mut self) {
        self.look_at = None;
    }

    /// The last [`Save`] couldn't be written: the next one is whole again.
    pub fn failed(&mut self) {
        self.written.clear();
        self.designs.clear();
    }
}
