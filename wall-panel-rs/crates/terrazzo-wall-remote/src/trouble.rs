//! What is wrong, for someone who has only the screen to go by.
use alloc::string::{String, ToString};
use alloc::vec::Vec;

/// What fits on the status line of an 800 pixel screen.
const WIDTH: usize = 80;
/// How long each piece of a longer text stays.
const TURN_MS: u64 = 4_000;

/// Why the panel isn't on the network and how its last run ended, as text for the status line.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Trouble {
    /// Of the network. Empty: it's fine.
    pub network: String,
    /// Of the last run. Empty: it ended as it should.
    pub last_run: String,
}

impl Trouble {
    /// How a run that ended by itself is told: how far each core got, and why it stopped.
    pub fn of_run(steps: &[&str], reason: &str) -> String {
        let at = if steps.is_empty() {
            "nothing".into()
        } else {
            steps.join(" + ")
        };
        let why = match reason {
            "" => "stuck, or the power went",
            reason => reason,
        };
        alloc::format!("Last run: {}; at: {at}", without_directories(why))
    }

    /// The line to show at `now_ms`. What is too long for one takes turns, each with its number.
    pub fn line(&self, now_ms: u64) -> String {
        let pieces: Vec<String> = [&self.network, &self.last_run]
            .into_iter()
            .flat_map(|text| pieces(text))
            .collect();
        let count = pieces.len();
        let turn = usize::try_from(now_ms / TURN_MS).unwrap_or_default();
        let at = turn.checked_rem(count).unwrap_or_default();
        match pieces.get(at) {
            None => String::new(),
            Some(piece) if count == 1 => piece.clone(),
            Some(piece) => alloc::format!("{}/{count} {piece}", at.saturating_add(1)),
        }
    }
}

/// `panicked at /home/me/.cargo/…/lib.rs:1:2:` with only the file's name: the rest fills the line.
fn without_directories(text: &str) -> String {
    let words = text.split(' ').map(|word| match word.rsplit_once('/') {
        Some((_, name)) if name.contains(".rs:") => name,
        _ => word,
    });
    words.collect::<Vec<_>>().join(" ")
}

fn pieces(text: &str) -> Vec<String> {
    let characters: Vec<char> = text.chars().collect();
    let pieces = characters.chunks(WIDTH);
    pieces
        .map(|piece| piece.iter().collect::<String>().trim().to_string())
        .collect()
}
