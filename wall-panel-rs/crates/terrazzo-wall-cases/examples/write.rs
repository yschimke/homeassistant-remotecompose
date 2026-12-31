//! Writes the documents to `cases/`.
#[path = "write/doc.rs"]
mod doc;

use std::f32::consts::TAU;
use std::path::Path;

use doc::{Doc, id};
use rc_codec::rpn::float::{ADD, COS, DIV, FLOOR, MOD, MUL, SIN, SUB};

const TIME: f32 = id(30);
const SECONDS: f32 = id(2);
const MINUTES: f32 = id(3);
const HOURS: f32 = id(4);
const FINGER: f32 = id(13);

const BLACK: u32 = 0xFF10_1014;
const CARD: u32 = 0xFF1D_2024;
const TRACK: u32 = 0xFF3A_4048;
const ACCENT: u32 = 0xFFA8_C7FA;
const TEXT: u32 = 0xFFE3_E3E3;
const QUIET: u32 = 0xFF9A_A0A6;

/// Adds what a document has.
type Write = fn(&mut Doc);

fn main() {
    let folder = Path::new(env!("CARGO_MANIFEST_DIR")).join("cases");
    let all: [(&str, Write); 6] = [
        ("spinner", spinner),
        ("spinner-in-cards", spinner_in_cards),
        ("progress", progress),
        ("number", number),
        ("clock", clock),
        ("slider", slider),
    ];
    for (name, write) in all {
        let mut doc = Doc::new();
        doc.fill(BLACK);
        doc.rect([0.0, 0.0, 533.0, 320.0]);
        write(&mut doc);
        let bytes = doc.finish();
        println!("{name}: {} bytes", bytes.len());
        std::fs::write(folder.join(name).with_extension("rc"), bytes).expect("the folder is there");
    }
}

fn card(doc: &mut Doc, [left, top, right, bottom]: [f32; 4], title: &str, line: &str) {
    doc.fill(CARD);
    doc.round_rect([left, top, right, bottom], 12.0);
    doc.write(title, [left + 12.0, top + 22.0], 14.0, TEXT);
    doc.write(line, [left + 12.0, top + 42.0], 12.0, QUIET);
}

/// Turns once in 1.4 seconds, and is longer and shorter meanwhile.
fn arc(doc: &mut Doc, [x, y]: [f32; 2], radius: f32) {
    let start = doc.value(&[TIME, 257.0, MUL, 360.0, MOD]);
    let sweep = doc.value(&[TIME, TAU / 1.4, MUL, SIN, 120.0, MUL, 150.0, ADD]);
    doc.stroke(TRACK, 4.0);
    doc.circle([x, y], radius);
    doc.stroke(ACCENT, 4.0);
    doc.arc(
        [x - radius, y - radius, x + radius, y + radius],
        start,
        sweep,
    );
}

fn spinner(doc: &mut Doc) {
    card(
        doc,
        [106.0, 60.0, 426.0, 260.0],
        "Updating",
        "Bedroom light 2.4.1",
    );
    arc(doc, [266.0, 170.0], 24.0);
}

fn spinner_in_cards(doc: &mut Doc) {
    for i in 0..12 {
        let (left, top) = (8.0 + 131.0 * (i % 4) as f32, 8.0 + 103.0 * (i / 4) as f32);
        card(
            doc,
            [left, top, left + 123.0, top + 95.0],
            "Hall light",
            "On, 80%",
        );
        doc.fill(ACCENT);
        doc.disc([left + 24.0, top + 68.0], 12.0);
    }
    arc(
        doc,
        [8.0 + 131.0 * 3.0 + 90.0, 8.0 + 103.0 * 2.0 + 68.0],
        12.0,
    );
}

fn progress(doc: &mut Doc) {
    card(doc, [106.0, 60.0, 426.0, 260.0], "Washing machine", "Rinse");
    doc.fill(TRACK);
    doc.round_rect([126.0, 170.0, 406.0, 178.0], 4.0);
    let right = doc.value(&[TIME, 0.2, MUL, 1.0, MOD, 270.0, MUL, 136.0, ADD]);
    doc.fill(ACCENT);
    doc.round_rect([126.0, 170.0, right, 178.0], 4.0);
}

fn number(doc: &mut Doc) {
    card(doc, [106.0, 60.0, 426.0, 260.0], "Power draw", "W");
    let watts = doc.value(&[TIME, 137.0, MUL, 1000.0, ADD]);
    let text = doc.number(watts, 4, 1);
    doc.show(text, [266.0, 170.0], 36.0, TEXT);
}

fn clock(doc: &mut Doc) {
    card(doc, [106.0, 40.0, 426.0, 280.0], "Kitchen", "Thursday");
    let minutes = doc.value(&[MINUTES, 60.0, MOD]);
    let seconds = doc.value(&[SECONDS, 60.0, MOD, FLOOR]);
    for (value, x) in [(HOURS, 160.0), (minutes, 210.0), (seconds, 260.0)] {
        let text = doc.number(value, 2, 0);
        doc.show(text, [x, 170.0], 36.0, TEXT);
    }
    for x in [185.0, 235.0] {
        let text = doc.text(":");
        doc.show(text, [x, 168.0], 36.0, TEXT);
    }
    let [x, y] = [350.0, 170.0];
    doc.stroke(TRACK, 4.0);
    doc.circle([x, y], 50.0);
    let angle = [seconds, TAU / 60.0, MUL];
    let to_x = doc.value(&[&angle[..], &[SIN, 42.0, MUL, x, ADD]].concat());
    let to_y = doc.value(&[&[y][..], &angle, &[COS, 42.0, MUL, SUB]].concat());
    doc.stroke(ACCENT, 3.0);
    doc.line([x, y, to_x, to_y]);
}

/// From 146 to 386 dp across.
fn slider(doc: &mut Doc) {
    card(
        doc,
        [106.0, 60.0, 426.0, 260.0],
        "Bedroom light",
        "Brightness",
    );
    let level = doc.dragged(40.0, [0.0, 100.0], &[FINGER, 146.0, SUB, 2.4, DIV]);
    let x = doc.value(&[level, 2.4, MUL, 146.0, ADD]);
    let text = doc.number(level, 3, 0);
    doc.show(text, [266.0, 130.0], 36.0, TEXT);
    doc.fill(TRACK);
    doc.round_rect([138.0, 192.0, 394.0, 208.0], 8.0);
    doc.fill(ACCENT);
    doc.round_rect([138.0, 192.0, x, 208.0], 8.0);
    doc.disc([x, 200.0], 14.0);
}
