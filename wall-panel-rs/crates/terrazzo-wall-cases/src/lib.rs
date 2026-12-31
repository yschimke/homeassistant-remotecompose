//! Documents that move as cards do, each to time a frame of. `cargo run --example write` writes them,
//! apart from `type.rc`, which `rc-text-shapes` made of a line of Roboto Flex.
#![no_std]

/// What has the next frame differ from the last.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Moves {
    /// The time, by so many milliseconds.
    Time(u32),
    /// A finger on it, which goes to and fro.
    Finger,
}

/// A document, and how it moves.
#[derive(Clone, Copy, Debug)]
pub struct Case {
    /// What it's called in the results.
    pub name: &'static str,
    /// What the next frame needs.
    pub moves: Moves,
    /// The document, for 533 by 320 dp: the 7" screen at a scale of 1.5.
    pub document: &'static [u8],
}

/// All of them.
pub const CASES: &[Case] = &[
    // An arc that turns and grows, on a card with two lines of text.
    Case {
        name: "spinner",
        moves: Moves::Time(50),
        document: include_bytes!("../cases/spinner.rc"),
    },
    // The same one, on the last of twelve cards.
    Case {
        name: "spinner-in-cards",
        moves: Moves::Time(50),
        document: include_bytes!("../cases/spinner-in-cards.rc"),
    },
    // A bar that fills.
    Case {
        name: "progress",
        moves: Moves::Time(50),
        document: include_bytes!("../cases/progress.rc"),
    },
    // A number that counts up in each frame.
    Case {
        name: "number",
        moves: Moves::Time(50),
        document: include_bytes!("../cases/number.rc"),
    },
    // Hours, minutes and seconds, and a second hand that jumps.
    Case {
        name: "clock",
        // The player draws 2 ms after each second.
        moves: Moves::Time(1002),
        document: include_bytes!("../cases/clock.rc"),
    },
    // A track, a thumb and the value in figures.
    Case {
        name: "slider",
        moves: Moves::Finger,
        document: include_bytes!("../cases/slider.rc"),
    },
    // A line of type at 48 pixels whose weight moves, with its outlines in the document.
    Case {
        name: "type-in-document",
        moves: Moves::Time(50),
        document: include_bytes!("../cases/type.rc"),
    },
];

/// Where the finger is in a frame, in dp: to and fro, on the slider's track.
pub fn finger(frame: u32) -> [f32; 2] {
    let step = frame % 32;
    let step = if step < 16 { step } else { 32 - step };
    [200.0 + 6.0 * step as f32, 200.0]
}
