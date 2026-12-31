//! A document, written an op at a time. Any number in it may be a variable.
use rc_codec::ops::{
    DrawArc, DrawCircle, DrawLine, DrawRect, DrawRoundRect, DrawTextAnchored, FloatExpression,
    FloatWords, PaintData, TextData, TextFromFloat, TouchExpression,
};
use rc_codec::{Header, Op, Properties, Property, TaggedHeader};
use rc_creator::Writer;

/// `RcProfiles.PROFILE_ANDROIDX`.
const ANDROIDX: i32 = 0x200;

/// The word for a variable.
pub(crate) const fn id(id: u32) -> f32 {
    rc_codec::nan::as_nan(id)
}

pub(crate) struct Doc(Writer);

fn bytes(values: &[f32]) -> Vec<u8> {
    let words = values.iter().map(|value| value.to_bits());
    words.flat_map(u32::to_be_bytes).collect()
}

impl Doc {
    pub(crate) fn new() -> Self {
        let properties = [
            Property::int(Property::DOC_WIDTH, 533),
            Property::int(Property::DOC_HEIGHT, 320),
            Property::int(Property::DOC_PROFILES, ANDROIDX),
        ];
        let header = TaggedHeader::new(1, 1, 0, Properties::new(&properties));
        Self(Writer::new(&Header::Tagged(header)).expect("memory"))
    }

    pub(crate) fn finish(self) -> Vec<u8> {
        self.0.finish_checked().expect("a document that is right")
    }

    fn op(&mut self, op: Op<'_>) {
        self.0.push(&op).expect("memory");
    }

    fn paint(&mut self, words: &[u32]) {
        let words: Vec<u8> = words.iter().flat_map(|word| word.to_be_bytes()).collect();
        self.op(Op::PaintData(PaintData { words: &words }));
    }

    pub(crate) fn fill(&mut self, color: u32) {
        self.paint(&[8, 4, color]);
    }

    /// With round ends.
    pub(crate) fn stroke(&mut self, color: u32, width: f32) {
        self.paint(&[1 << 16 | 8, 1 << 16 | 7, 5, width.to_bits(), 4, color]);
    }

    /// Works out a value, in the order that a calculator with a stack does.
    pub(crate) fn value(&mut self, words: &[f32]) -> f32 {
        let value = self.0.alloc_id();
        let words = bytes(words);
        self.op(Op::FloatExpression(FloatExpression {
            id: value,
            values: FloatWords::from_bytes(&words).expect("whole words"),
            animation: FloatWords::EMPTY,
        }));
        id(value as u32)
    }

    /// A value that a finger sets.
    pub(crate) fn dragged(&mut self, value: f32, [min, max]: [f32; 2], words: &[f32]) -> f32 {
        let dragged = self.0.alloc_id();
        let words = bytes(words);
        self.op(Op::TouchExpression(TouchExpression {
            id: dragged,
            value,
            min,
            max,
            velocity_id: 0.0,
            touch_effects: 0,
            exp_len_high: 0,
            exp: FloatWords::from_bytes(&words).expect("whole words"),
            // It stays where the finger leaves it.
            stop_mode: 2,
            stops: FloatWords::EMPTY,
            easing: FloatWords::EMPTY,
        }));
        id(dragged as u32)
    }

    pub(crate) fn text(&mut self, text: &str) -> i32 {
        let id = self.0.alloc_id();
        let text = text.as_bytes();
        self.op(Op::TextData(TextData { id, text }));
        id
    }

    pub(crate) fn number(&mut self, value: f32, before: i32, after: i32) -> i32 {
        let text_id = self.0.alloc_id();
        self.op(Op::TextFromFloat(TextFromFloat {
            text_id,
            value,
            digits: before << 16 | after,
            flags: 0,
        }));
        text_id
    }

    /// A text around a place, with the fill's color.
    pub(crate) fn show(&mut self, text_id: i32, at: [f32; 2], size: f32, color: u32) {
        self.place(text_id, at, 0.0, size, color);
    }

    /// A text from a place on.
    pub(crate) fn write(&mut self, text: &str, at: [f32; 2], size: f32, color: u32) {
        let text = self.text(text);
        self.place(text, at, -1.0, size, color);
    }

    fn place(&mut self, text_id: i32, [x, y]: [f32; 2], pan_x: f32, size: f32, color: u32) {
        self.paint(&[8, 1, size.to_bits(), 4, color]);
        self.op(Op::DrawTextAnchored(DrawTextAnchored {
            text_id,
            x,
            y,
            pan_x,
            pan_y: 0.0,
            flags: 0,
        }));
    }

    pub(crate) fn rect(&mut self, [left, top, right, bottom]: [f32; 4]) {
        self.op(Op::DrawRect(DrawRect {
            left,
            top,
            right,
            bottom,
        }));
    }

    pub(crate) fn round_rect(&mut self, [left, top, right, bottom]: [f32; 4], radius: f32) {
        let [radius_x, radius_y] = [radius; 2];
        self.op(Op::DrawRoundRect(DrawRoundRect {
            left,
            top,
            right,
            bottom,
            radius_x,
            radius_y,
        }));
    }

    /// Filled or not, as the paint is.
    pub(crate) fn circle(&mut self, [center_x, center_y]: [f32; 2], radius: f32) {
        self.op(Op::DrawCircle(DrawCircle {
            center_x,
            center_y,
            radius,
        }));
    }

    pub(crate) fn disc(&mut self, at: [f32; 2], radius: f32) {
        self.circle(at, radius);
    }

    pub(crate) fn arc(&mut self, [left, top, right, bottom]: [f32; 4], start: f32, sweep: f32) {
        let (start_angle, sweep_angle) = (start, sweep);
        self.op(Op::DrawArc(DrawArc {
            left,
            top,
            right,
            bottom,
            start_angle,
            sweep_angle,
        }));
    }

    pub(crate) fn line(&mut self, [start_x, start_y, end_x, end_y]: [f32; 4]) {
        self.op(Op::DrawLine(DrawLine {
            start_x,
            start_y,
            end_x,
            end_y,
        }));
    }
}
