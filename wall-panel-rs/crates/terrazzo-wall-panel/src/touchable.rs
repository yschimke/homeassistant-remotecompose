//! Where on the screen a document takes a finger.
//!
//! The player says where each component is, but not which of them do something. That is in the
//! document: a click, a value that a finger drags, a scroll. So is the padding, which the player
//! puts between a component and those in it. What the player does with a touch is the measure for
//! all of it: `rc-player`'s `touch.rs` and `layout/tree.rs`.
use alloc::vec::Vec;

use rc_codec::nan::id_from_nan;
use rc_codec::ops::TextParam;
use rc_codec::{Nesting, Op, Walk};
use rc_player::{Inspect, LiveDocument, PanelColor, Visibility};

/// What a component does with a finger.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Takes {
    /// A tap runs something.
    Tap,
    /// It drags a value, such as a slider's. A tap sets it.
    Slide,
    /// It moves what is in it.
    Scroll,
}

/// A part of the screen in dp: left, top, right, bottom.
pub(crate) type Area = [f32; 4];

pub(crate) fn is_in([left, top, right, bottom]: Area, x: f32, y: f32) -> bool {
    x >= left && x < right && y >= top && y < bottom
}

fn overlap(a: Area, b: Area) -> Area {
    let ([al, at, ar, ab], [bl, bt, br, bb]) = (a, b);
    [al.max(bl), at.max(bt), ar.min(br), ab.min(bb)]
}

const EVERYWHERE: Area = [f32::MIN, f32::MIN, f32::MAX, f32::MAX];
const NOWHERE: Area = [0.0; 4];

#[derive(Clone, Copy, Debug)]
enum Own {
    Takes(Takes),
    /// Left and top: numbers, or the ids of them.
    Padding(f32, f32),
}

/// What a document's components do, which doesn't change while it plays.
#[derive(Debug, Default)]
pub(crate) struct Touchable {
    /// With which component's it is, in the order they open.
    own: Vec<(usize, Own)>,
    /// How many components there are.
    count: usize,
    /// Something follows a finger wherever it is.
    pub(crate) follows_all: bool,
}

/// What is around an op.
#[derive(Clone, Copy)]
enum Place {
    /// None of it counts.
    Skipped,
    /// No component.
    Other,
    /// A component, or its content. Only a layout has modifiers.
    Component {
        at: usize,
        is_layout: bool,
    },
    Scroll,
    /// What a tap runs, if there is anything.
    Click(usize),
}

impl Touchable {
    /// Of a document that loads.
    pub(crate) fn of(document: &[u8]) -> Self {
        let mut found = Self::default();
        let mut around = Vec::new();
        for step in Walk::new(document).into_iter().flatten().flatten() {
            let nesting = step.op.nesting();
            if nesting == Nesting::Closes {
                around.pop();
                continue;
            }
            let place = around.last().copied().unwrap_or(Place::Other);
            if let (Place::Click(at), Some(last)) = (place, around.last_mut()) {
                found.own.push((at, Own::Takes(Takes::Tap)));
                *last = Place::Other;
            }
            let inside = found.add(&step.op, place);
            if nesting == Nesting::Opens {
                around.push(inside);
            }
        }
        // A component's own may come after what is in it.
        found.own.sort_by_key(|(at, _)| *at);
        found.own.shrink_to_fit();
        found
    }

    /// Keeps what an op says, and returns what is around those in it.
    fn add(&mut self, op: &Op<'_>, place: Place) -> Place {
        if matches!(place, Place::Skipped) || is_skipped(op.opcode()) {
            return Place::Skipped;
        }
        if matches!(op, Op::LayoutContent(_) | Op::CanvasContent(_)) {
            // Of the component around it: the player doesn't tell of these.
            return place;
        }
        if is_component(op) {
            let at = self.count;
            self.count = self.count.saturating_add(1);
            let is_layout = !matches!(op, Op::RootLayout(_) | Op::ComponentStart(_));
            return Place::Component { at, is_layout };
        }
        match (op, place) {
            (Op::TouchExpression(_), Place::Component { at, .. }) => {
                self.own.push((at, Own::Takes(Takes::Slide)));
            }
            (Op::TouchExpression(_), Place::Scroll) => {}
            (Op::TouchExpression(_), _) => self.follows_all = true,
            (Op::PaddingModifier(by), Place::Component { at, is_layout }) if is_layout => {
                self.own.push((at, Own::Padding(by.left, by.top)));
            }
            (Op::ScrollModifier(_), Place::Component { at, is_layout }) if is_layout => {
                self.own.push((at, Own::Takes(Takes::Scroll)));
                return Place::Scroll;
            }
            // Another type is a long press or a double tap, which the player leaves out.
            (Op::MultiClickModifier(click), _) if click.click_type != 0 => {}
            (
                Op::ClickModifier(_) | Op::MultiClickModifier(_) | Op::TouchDownModifier(_),
                Place::Component { at, is_layout },
            ) if is_layout => return Place::Click(at),
            _ => {}
        }
        Place::Other
    }

    /// Tells `each` what takes a finger and where, as the last frame of the document put it. False
    /// when the document isn't the one this is of.
    pub(crate) fn each<C: PanelColor>(
        &self,
        live: &LiveDocument<C>,
        mut each: impl FnMut(Takes, Area),
    ) -> bool {
        struct Around {
            depth: usize,
            /// Where what is in it starts.
            from: [f32; 2],
            /// The part of it that a finger reaches.
            seen: Area,
        }
        if self.own.is_empty() {
            return true;
        }
        let values = live.inspect();
        let mut own = self.own.iter().peekable();
        let mut around: Vec<Around> = Vec::new();
        let mut count = 0_usize;
        for (at, component) in values.components().enumerate() {
            count = count.saturating_add(1);
            while around.last().is_some_and(|a| a.depth >= component.depth) {
                around.pop();
            }
            let ([left, top], within) = match around.last() {
                Some(around) => (around.from, around.seen),
                None if at == 0 => ([0.0; 2], EVERYWHERE),
                // Only the first root is laid out.
                None => ([0.0; 2], NOWHERE),
            };
            let (left, top) = (left + component.x, top + component.y);
            let seen = if component.visibility == Visibility::Visible {
                let (right, bottom) = (left + component.width, top + component.height);
                overlap(within, [left, top, right, bottom])
            } else {
                NOWHERE
            };
            let mut from = [left - component.scroll_x, top - component.scroll_y];
            while let Some((_, own)) = own.next_if(|(of, _)| *of == at) {
                match *own {
                    Own::Padding(x, y) => {
                        let [left, top] = from;
                        from = [left + resolve(&values, x), top + resolve(&values, y)];
                    }
                    Own::Takes(what) => {
                        let [left, top, right, bottom] = seen;
                        if right > left && bottom > top {
                            each(what, seen);
                        }
                    }
                }
            }
            around.push(Around {
                depth: component.depth,
                from,
                seen,
            });
        }
        count == self.count
    }
}

/// A number, or the value that it is the id of.
fn resolve(values: &Inspect<'_>, number: f32) -> f32 {
    if number.is_nan() {
        let id = i32::try_from(id_from_nan(number)).ok();
        id.and_then(|id| values.float(id)).unwrap_or(0.0)
    } else {
        number
    }
}

/// Whether the player's list of components has it.
fn is_component(op: &Op<'_>) -> bool {
    match op {
        Op::CoreText(text) => text.params().any(|p| matches!(p, TextParam::Int(1, _))),
        Op::ComponentStart(_)
        | Op::CustomLayout(_)
        | Op::FitBoxLayout(_)
        | Op::RootLayout(_)
        | Op::BoxLayout(_)
        | Op::RowLayout(_)
        | Op::ColumnLayout(_)
        | Op::CanvasLayout(_)
        | Op::TextLayout(_)
        | Op::StateLayout(_)
        | Op::CollapsibleRowLayout(_)
        | Op::CollapsibleColumnLayout(_)
        | Op::ImageLayout(_)
        | Op::FlowLayout(_) => true,
        _ => false,
    }
}

/// Whether the player leaves out all that is in it: macros, particles, impulses and functions.
fn is_skipped(opcode: u8) -> bool {
    matches!(opcode, 142 | 163..=165 | 168 | 194 | 244 | 246 | 247 | 249)
}
