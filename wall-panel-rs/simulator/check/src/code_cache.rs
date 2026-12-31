//! What waiting for code costs, and which line the code cache gives up for another. The chip's manual
//! doesn't say, and the simulator has to know. The bench of the wall panel's firmware has this too, so
//! that a panel can say it.
#![allow(clippy::arithmetic_side_effects, clippy::indexing_slicing)]
use core::arch::asm;

/// Code that is as large as a way of the cache is far: 4 KB each, so that the first line of one is in
/// the same set as that of any other.
const FAR: usize = 4096;
const PLACES: usize = 16;

core::arch::global_asm!(
    ".section .text.code_cache, \"ax\", @progbits",
    ".p2align 12",
    ".global code_cache_places",
    "code_cache_places:",
    ".rept 16",
    "entry a1, 32",
    ".rept 1362",
    "_nop",
    ".endr",
    "nop.n",
    "nop.n",
    "retw",
    ".endr",
);

unsafe extern "C" {
    static code_cache_places: u8;
}

const LINES: u32 = (FAR / 32) as u32;
const ROUNDS: u32 = 8;
/// The performance counter for what holds instructions up, and its kinds.
const HELD_UP: u32 = 4 << 8;
const KINDS: [(&str, u32); 5] = [
    ("all", 0x1ff),
    ("cache miss", 0x001),
    ("memory busy", 0x002),
    ("not cached", 0x020),
    ("division", 0x100),
];

#[inline(always)]
fn write(register: u32, value: u32) {
    // SAFETY: these are the registers of the performance counters.
    unsafe { asm!("wer {}, {}", in(reg) value, in(reg) register) }
}

#[inline(always)]
fn read(register: u32) -> u32 {
    let value;
    // SAFETY: as above, and reading them changes nothing.
    unsafe { asm!("rer {}, {}", out(reg) value, in(reg) register) }
    value
}

/// Runs the places in this order over and over, from internal memory. The cycles of a round, and those
/// of them that the counter has for this kind.
#[esp_hal::ram]
fn run(order: &[u8], kind: u32) -> (u32, u32) {
    let round = || {
        for &place in order {
            let at = (&raw const code_cache_places).wrapping_add(usize::from(place) * FAR);
            // SAFETY: a function begins there, which does nothing.
            let place: extern "C" fn() = unsafe { core::mem::transmute(at) };
            place();
        }
    };
    round();
    write(0x10_1000, 0);
    write(0x10_1100, 1 << 16);
    write(0x10_1104, kind << 16 | HELD_UP);
    write(0x10_1080, 0);
    write(0x10_1084, 0);
    write(0x10_1000, 1);
    for _ in 0..ROUNDS {
        round();
    }
    write(0x10_1000, 0);
    (read(0x10_1080) / ROUNDS, read(0x10_1084) / ROUNDS)
}

/// Passes lines on to `say`.
pub(crate) fn time(say: impl Fn(core::fmt::Arguments<'_>)) {
    let mut order = [0u8; PLACES * 2];
    for (i, place) in order.iter_mut().enumerate() {
        *place = i as u8;
    }
    // One after the other: up to 32 KB it all fits.
    for places in [4, 7, 8, 9, 10, 12, 16] {
        let (cycles, held_up) = run(&order[..places], 0x1ff);
        let lines = places as u32 * LINES;
        say(format_args!(
            "code cache: {} KB in turn: {cycles} cycles, held up {held_up}, {} a line",
            places * 4,
            held_up / lines
        ));
    }
    for (name, kind) in KINDS {
        let (_, held_up) = run(&order[..PLACES], kind);
        say(format_args!("code cache: 64 KB in turn, {name}: {held_up}"));
    }
    // The first one again after each other one. It stays if the line that goes is the one that wasn't
    // used for the longest. If it is the one that came first, or any, it goes too.
    for (i, place) in order.iter_mut().enumerate() {
        *place = if i % 2 == 0 { 0 } else { i as u8 / 2 + 1 };
    }
    let (cycles, held_up) = run(&order[..24], 0x1ff);
    say(format_args!(
        "code cache: 48 KB and one in between: {cycles} cycles, held up {held_up}, {} for each of the others' lines",
        held_up / (12 * LINES)
    ));
}
