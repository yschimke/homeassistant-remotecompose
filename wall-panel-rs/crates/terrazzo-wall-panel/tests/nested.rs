//! Pages whose containers nest as deep as they may: cards in a grid, each in boxes of its own.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::panic,
    clippy::unwrap_used,
    reason = "a test stops at the first surprise"
)]
mod common;

use common::{Screen, draw, panel, posted, tap, touch};
use embedded_graphics::geometry::Size;
use embedded_graphics::pixelcolor::{Rgb565, Rgb888};
use rc_codec::nan::as_nan;
use rc_codec::ops::{
    BoxLayout, CanvasLayout, CanvasOperations, ClickModifier, CollapsibleRowLayout, ColumnLayout,
    Conditional, ContainerEnd, DrawContent, DrawRect, FitBoxLayout, FloatWords, FlowLayout,
    HeightModifier, HostNamedAction, LayoutContent, PaintData, RootLayout, RowLayout,
    ScrollModifier, StateLayout, TextData, TouchExpression, WidthModifier,
};
use rc_codec::{Header, Op, UntaggedHeader};
use rc_player::{MAX_DEPTH, TouchPhase};

const SIZE: Size = Size::new(400, 300);

/// What the page's containers are, from the outside in.
#[derive(Clone, Copy, Debug, PartialEq)]
enum Around {
    Boxes,
    /// Each draws something of its own around its content, which takes no depth and much stack.
    Drawn,
    Rows,
    Columns,
    /// As rows of cards with a column in each.
    Grid,
    Flows,
    FitBoxes,
    States,
    Collapsible,
    Canvases,
    Scrolling,
    Conditions,
}

const ALL: [Around; 12] = [
    Around::Boxes,
    Around::Drawn,
    Around::Rows,
    Around::Columns,
    Around::Grid,
    Around::Flows,
    Around::FitBoxes,
    Around::States,
    Around::Collapsible,
    Around::Canvases,
    Around::Scrolling,
    Around::Conditions,
];

struct Writer {
    bytes: Vec<u8>,
    id: i32,
    open: usize,
    deepest: usize,
}

impl Writer {
    fn add(&mut self, op: Op<'_>) {
        op.encode(&mut self.bytes).unwrap();
    }

    fn open(&mut self, op: Op<'_>) {
        self.add(op);
        self.open += 1;
        self.deepest = self.deepest.max(self.open);
    }

    fn end(&mut self) {
        self.add(Op::ContainerEnd(ContainerEnd {}));
        self.open -= 1;
    }

    fn next(&mut self) -> i32 {
        self.id -= 1;
        self.id
    }

    fn size(&mut self, [width, height]: [(i32, f32); 2]) {
        let ((kind, value), (tall, high)) = (width, height);
        self.add(Op::WidthModifier(WidthModifier { kind, value }));
        let (kind, value) = (tall, high);
        self.add(Op::HeightModifier(HeightModifier { kind, value }));
    }

    fn content(&mut self) {
        let component_id = self.next();
        self.open(Op::LayoutContent(LayoutContent { component_id }));
    }

    fn rect(&mut self, argb: u32, right: f32, bottom: f32) {
        let words = [[0, 0, 0, 4], argb.to_be_bytes()].concat();
        self.add(Op::PaintData(PaintData { words: &words }));
        self.add(Op::DrawRect(DrawRect {
            left: 0.0,
            top: 0.0,
            right,
            bottom,
        }));
    }

    /// One layout that fills the one around it, and its content.
    fn around(&mut self, around: Around, number: usize) {
        let component_id = self.next();
        let animation_id = -1;
        let (horizontal_positioning, vertical_positioning) = (1, 4);
        let spaced_by = 0.0;
        let (fill, weight) = ((1, 1.0), (3, 1.0));
        let kind = match around {
            Around::Grid if number % 4 == 0 => Around::Columns,
            Around::Grid if number % 4 == 2 => Around::Rows,
            Around::Grid => Around::Boxes,
            _ => around,
        };
        // Only a row's or column's child shares its room.
        let weighs = number > 0 && kind == around;
        let mut size = [fill, fill];
        let op = match kind {
            Around::Rows => {
                size = [if weighs { weight } else { fill }, fill];
                Op::RowLayout(RowLayout {
                    component_id,
                    animation_id,
                    horizontal_positioning,
                    vertical_positioning,
                    spaced_by,
                })
            }
            Around::Columns => {
                size = [(0, 400.0), if weighs { weight } else { fill }];
                Op::ColumnLayout(ColumnLayout {
                    component_id,
                    animation_id,
                    horizontal_positioning,
                    vertical_positioning,
                    spaced_by,
                })
            }
            Around::Collapsible => {
                // What has no length of its own goes.
                size = [(0, 400.0), fill];
                Op::CollapsibleRowLayout(CollapsibleRowLayout {
                    component_id,
                    animation_id,
                    horizontal_positioning,
                    vertical_positioning,
                    spaced_by,
                })
            }
            Around::Flows => Op::FlowLayout(FlowLayout {
                component_id,
                animation_id,
                horizontal_positioning,
                vertical_positioning,
                spaced_by,
                max_items_in_each_row: 100,
                max_lines: 100,
            }),
            Around::FitBoxes => Op::FitBoxLayout(FitBoxLayout {
                component_id,
                animation_id,
                horizontal_positioning,
                vertical_positioning,
            }),
            Around::States => Op::StateLayout(StateLayout {
                component_id,
                animation_id,
                horizontal_positioning,
                vertical_positioning,
                index_id: 92,
            }),
            Around::Canvases => Op::CanvasLayout(CanvasLayout {
                component_id,
                animation_id,
            }),
            _ => Op::BoxLayout(BoxLayout {
                component_id,
                animation_id,
                horizontal_positioning,
                vertical_positioning,
            }),
        };
        self.open(op);
        self.size(size);
        if kind == Around::Scrolling {
            self.open(Op::ScrollModifier(ScrollModifier {
                direction: 0,
                position: 0.0,
                max: 0.0,
                notch_max: 0.0,
            }));
            self.end();
        }
        if kind == Around::Drawn {
            self.open(Op::CanvasOperations(CanvasOperations {}));
            self.rect(0xFF20_2020, 400.0, 300.0);
            self.add(Op::DrawContent(DrawContent {}));
            self.end();
        }
        self.content();
    }
}

/// A page whose innermost card has a button of 100 by 60 dp, and under it a slider: 50 dp wide, and as
/// much more as a finger drags it. `depth` containers are open around the slider's bar.
fn page(around: Around, depth: usize) -> Vec<u8> {
    let mut page = Writer {
        bytes: Vec::new(),
        id: 0,
        open: 0,
        deepest: 0,
    };
    let header = UntaggedHeader {
        major: 1,
        minor: 1,
        patch: 0,
        width: 400,
        height: 300,
        capabilities: 0,
    };
    Header::Untagged(header).encode(&mut page.bytes).unwrap();
    for (id, text) in [(90, &b"ha"[..]), (91, b"{}")] {
        page.add(Op::TextData(TextData { id, text }));
    }
    let component_id = page.next();
    page.open(Op::RootLayout(RootLayout { component_id }));
    // The card takes four of them: its column and a canvas in it.
    let mut number = 0;
    while around != Around::Conditions && page.open + 6 <= depth {
        page.around(around, number);
        number += 1;
    }
    page.around(Around::Columns, 0);

    let (exact, fill) = (|dp| (0, dp), (1, 1.0));
    let component_id = page.next();
    page.open(Op::BoxLayout(BoxLayout {
        component_id,
        animation_id: -1,
        horizontal_positioning: 1,
        vertical_positioning: 4,
    }));
    page.open(Op::ClickModifier(ClickModifier {}));
    page.add(Op::HostNamedAction(HostNamedAction {
        text_id: 90,
        value_type: 2,
        value_id: 91,
    }));
    page.end();
    page.size([exact(100.0), exact(60.0)]);
    page.content();
    page.end();
    page.end();

    let component_id = page.next();
    page.open(Op::CanvasLayout(CanvasLayout {
        component_id,
        animation_id: -1,
    }));
    page.size([fill, exact(100.0)]);
    page.content();
    let finger_x = as_nan(13).to_be_bytes();
    page.add(Op::TouchExpression(TouchExpression {
        id: 100,
        value: 50.0,
        min: 0.0,
        max: 400.0,
        velocity_id: 0.0,
        touch_effects: 0,
        exp_len_high: 0,
        exp: FloatWords::from_bytes(&finger_x).unwrap(),
        stop_mode: 0,
        stops: FloatWords::EMPTY,
        easing: FloatWords::EMPTY,
    }));
    while page.open < depth {
        page.open(Op::Conditional(Conditional {
            kind: 0,
            a: 1.0,
            b: 1.0,
        }));
    }
    page.rect(0xFFFF_0000, as_nan(100), 100.0);
    while page.open > 0 {
        page.end();
    }
    assert_eq!(page.deepest, depth);
    page.bytes
}

/// How long the slider's bar is.
fn bar(screen: &Screen) -> usize {
    let red: Rgb565 = Rgb888::new(255, 0, 0).into();
    let row = 100 * SIZE.width as usize;
    let pixels = &screen.pixels[row..row + SIZE.width as usize];
    pixels.iter().filter(|&&pixel| pixel == red).count()
}

#[test]
fn a_page_as_deep_as_may_be_draws_and_takes_touches() {
    for around in ALL {
        for depth in [MAX_DEPTH - 1, MAX_DEPTH] {
            let page = page(around, depth);
            let mut panel = panel(SIZE, &[(&page, "{}")]);
            assert_eq!(panel.status(), "", "{around:?} {depth}");
            let mut screen = Screen::new(SIZE.width, SIZE.height);
            draw(&mut panel, &mut screen, 0);
            assert_eq!(bar(&screen), 50, "{around:?} {depth}");

            tap(&mut panel, 50.0, 30.0);
            let (_, body) = posted(&mut panel);
            assert_eq!(body, r#"{"action":"{}"}"#, "{around:?} {depth}");

            touch(&mut panel, TouchPhase::Down, 50.0, 100.0);
            touch(&mut panel, TouchPhase::Drag, 200.0, 100.0);
            draw(&mut panel, &mut screen, 1000);
            assert_eq!(bar(&screen), 200, "{around:?} {depth}");
        }
    }
}

#[test]
fn a_page_that_is_deeper_is_an_error() {
    let page = page(Around::Boxes, MAX_DEPTH + 1);
    let panel = panel(SIZE, &[(&page, "{}")]);
    let (screen, why) = panel.errors().next().unwrap();
    assert_eq!(screen, "s0");
    assert!(why.contains("doesn't load: depth at byte"), "{why}");
}
