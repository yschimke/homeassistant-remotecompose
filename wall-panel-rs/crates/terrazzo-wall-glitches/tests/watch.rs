//! What is a glitch, and what only looks like one, on made-up screens of cards.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::unwrap_used
)]
use terrazzo_wall_glitches::{Area, Glitch, Picture, Watch, What};

const WIDTH: usize = 800;
const HEIGHT: usize = 480;

/// Cards at a place, each with its own text. Black elsewhere.
#[derive(Clone)]
struct Screen(Vec<u16>);

impl Screen {
    fn new() -> Self {
        Self(vec![0; WIDTH * HEIGHT])
    }

    /// An outline, and something like text that no other seed has.
    fn card(mut self, [x, y, width, height]: [usize; 4], seed: u32) -> Self {
        for row in y..y + height {
            for column in x..x + width {
                let is_edge =
                    row == y || row == y + height - 1 || column == x || column == x + width - 1;
                let is_text = (16..height - 16).contains(&(row - y)) && column - x > 10;
                // Of what is fed in bit by bit, as a sum would repeat itself a few rows on.
                let hash = [seed, (row - y) as u32, ((column - x) / 3) as u32]
                    .into_iter()
                    .fold(1_u32, |hash, with| {
                        let hash = (hash ^ with).wrapping_mul(0x9E37_79B1);
                        hash ^ hash >> 15
                    })
                    .wrapping_mul(0x85EB_CA77);
                self.0[row * WIDTH + column] = match () {
                    () if is_edge => 0x7bef,
                    () if is_text && hash >> 30 == 0 => 0xffff,
                    () => 0,
                };
            }
        }
        self
    }

    /// One colour there.
    fn fill(mut self, [x, y, width, height]: [usize; 4], color: u16) -> Self {
        for row in y..y + height {
            self.0[row * WIDTH + x..][..width].fill(color);
        }
        self
    }
}

const TOP: [usize; 4] = [0, 0, 800, 96];

/// Two tiles above a row about the bins, which is so far down.
fn home(temperature: u32, bins: usize) -> Screen {
    Screen::new()
        .card([0, 0, 396, 96], temperature)
        .card([404, 0, 396, 96], 2)
        .card([0, bins, 800, 66], 3)
}

struct Panel {
    watch: Watch,
    turn: u32,
    found: Vec<Glitch>,
}

impl Panel {
    /// It has been on for a while.
    fn on(screen: &Screen) -> Self {
        let mut panel = Self {
            watch: Watch::new(WIDTH),
            turn: 1,
            found: Vec::new(),
        };
        panel.show(1000, screen);
        panel
    }

    fn show(&mut self, at_ms: u64, screen: &Screen) {
        self.show_with(false, at_ms, screen);
    }

    /// With marks in it or not.
    fn show_with(&mut self, is_marked: bool, at_ms: u64, screen: &Screen) {
        self.watch.frame(Picture {
            at_ms,
            page: "home",
            turn: self.turn,
            is_marked,
            pixels: &screen.0,
        });
        self.found.extend(self.watch.take(at_ms));
    }

    fn tap(&mut self, at_ms: u64) {
        self.watch.touched(at_ms, true);
        self.watch.touched(at_ms + 80, false);
    }

    fn end(mut self) -> Vec<(What, Option<Area>)> {
        self.found.extend(self.watch.take(u64::MAX));
        self.found.into_iter().map(|g| (g.what, g.area)).collect()
    }

    fn whats(self) -> Vec<What> {
        self.end().into_iter().map(|(what, _)| what).collect()
    }
}

#[test]
fn a_row_that_is_pushed_down_has_moved() {
    let mut panel = Panel::on(&home(1, 104));
    panel.show(60_000, &home(1, 144));
    let found = panel.end();
    let [
        (
            What::Moved {
                by: 40,
                back_after: None,
            },
            Some(area),
        ),
    ] = found[..]
    else {
        panic!("{found:?}");
    };
    assert_eq!((area.x, area.width), (0, 800));
    assert!(
        (144..176).contains(&area.y) && area.y + area.height <= 210,
        "{area:?}"
    );
}

#[test]
fn a_row_that_comes_back_is_said_once() {
    let mut panel = Panel::on(&home(1, 104));
    panel.show(60_000, &home(5, 144));
    panel.show(60_250, &home(5, 104));
    let back_after = Some(250);
    assert_eq!(panel.whats(), [What::Moved { by: 40, back_after }]);
}

#[test]
fn a_row_that_moves_while_the_page_gets_another_name_has_moved() {
    let mut panel = Panel::on(&home(1, 144));
    panel.watch.frame(Picture {
        at_ms: 60_000,
        page: "home again",
        turn: 1,
        is_marked: false,
        pixels: &home(1, 104).0,
    });
    let back_after = None;
    assert_eq!(
        panel.whats(),
        [What::Moved {
            by: -40,
            back_after
        }]
    );
}

#[test]
fn a_value_that_changes_is_fine() {
    let mut panel = Panel::on(&home(1, 104));
    for second in 0..20 {
        panel.show(60_000 + second * 1000, &home(5 + second as u32 % 2, 104));
    }
    assert_eq!(panel.whats(), []);
}

#[test]
fn a_light_that_goes_on_as_another_goes_off_is_fine() {
    let lights = |first, second| {
        Screen::new()
            .card([0, 0, 800, 96], first)
            .card([0, 104, 800, 96], second)
            .card([0, 208, 800, 96], 1)
    };
    let mut panel = Panel::on(&lights(1, 2));
    panel.show(60_000, &lights(2, 1));
    assert_eq!(panel.whats(), []);
}

#[test]
fn another_page_is_fine_whatever_is_on_it() {
    let mut panel = Panel::on(&home(1, 104));
    panel.tap(60_000);
    panel.turn += 1;
    panel.show(60_100, &home(1, 244));
    panel.show(70_000, &home(2, 244));
    assert_eq!(panel.whats(), []);
}

#[test]
fn a_value_that_is_wrong_for_a_moment_flickers() {
    let mut panel = Panel::on(&home(1, 104));
    panel.show(60_000, &home(9, 104));
    panel.show(60_200, &home(1, 104));
    let found = panel.end();
    let [(What::Flickered(200), Some(area))] = found[..] else {
        panic!("{found:?}");
    };
    assert_eq!((area.x, area.y, area.width), (0, 16, 400));
}

#[test]
fn a_card_that_lights_up_under_a_finger_is_fine() {
    let mut panel = Panel::on(&home(1, 104));
    panel.watch.touched(60_000, true);
    panel.show(60_050, &home(9, 104));
    panel.watch.touched(60_100, false);
    panel.show(60_150, &home(1, 104));
    assert_eq!(panel.whats(), []);
}

#[test]
fn a_switch_that_goes_back_and_forth_after_a_tap_flickers() {
    let mut panel = Panel::on(&home(1, 104));
    panel.tap(60_000);
    panel.show(60_120, &home(9, 104));
    panel.show(60_400, &home(1, 104));
    panel.show(60_600, &home(9, 104));
    assert_eq!(panel.whats(), [What::Flickered(280), What::Flickered(200)]);
}

#[test]
fn two_quick_taps_that_open_and_close_something_are_fine() {
    let mut panel = Panel::on(&home(1, 104));
    // Both are over before the first one shows.
    panel.tap(60_000);
    panel.tap(60_200);
    panel.show(60_340, &home(1, 104).fill(TOP, 0));
    panel.show(60_520, &home(1, 104));
    assert_eq!(panel.whats(), []);
    // A third change is nobody's wish.
    let mut panel = Panel::on(&home(1, 104));
    panel.tap(60_000);
    panel.tap(60_200);
    panel.show(60_340, &home(9, 104));
    panel.show(60_520, &home(1, 104));
    panel.show(60_700, &home(9, 104));
    assert_eq!(panel.whats(), [What::Flickered(180)]);
}

#[test]
fn a_card_that_is_gone_for_a_moment_leaves_a_gap() {
    let mut panel = Panel::on(&home(1, 104));
    panel.show(60_000, &home(1, 104).fill(TOP, 0));
    panel.show(60_300, &home(7, 104));
    assert_eq!(panel.whats(), [What::Blank(300)]);
}

#[test]
fn what_was_wrong_for_a_moment_is_said_with_when_it_began() {
    // So that the picture before that one is what the screen should have been.
    let mut panel = Panel::on(&home(1, 104));
    panel.show(60_000, &home(1, 104).fill(TOP, 0));
    panel.show(60_300, &home(7, 104));
    panel.show(70_000, &home(9, 104));
    panel.show(70_200, &home(7, 104));
    panel.found.extend(panel.watch.take(u64::MAX));
    let found: Vec<_> = panel.found.iter().map(|g| (g.at_ms, g.what)).collect();
    assert_eq!(
        found,
        [(60_000, What::Blank(300)), (70_000, What::Flickered(200))]
    );
}

#[test]
fn what_keeps_moving_is_an_animation() {
    let mut panel = Panel::on(&home(1, 104));
    for frame in 0..10 {
        panel.show(60_000 + frame * 200, &home(1, 112 + frame as usize * 8));
    }
    // A spinner, which is where it was after every other frame.
    for frame in 0..10 {
        panel.show(70_000 + frame * 200, &home(1 + frame as u32 % 2, 184));
    }
    assert_eq!(panel.whats(), []);
}

#[test]
fn a_photo_that_comes_after_its_page_is_late() {
    let mut panel = Panel::on(&home(1, 104));
    panel.turn += 1;
    let page = Screen::new().card(TOP, 1);
    panel.show(60_000, &page);
    // As the clock changes, which is no photo.
    let page = page.card([0, 200, 90, 40], 4);
    panel.show(60_500, &page);
    let photo = page.fill([200, 160, 400, 240], 0x1234);
    panel.show(61_200, &photo);
    assert_eq!(
        panel.end(),
        [(
            What::Late {
                ms: 1200,
                percent: 25
            },
            Some(Area {
                x: 200,
                y: 160,
                width: 400,
                height: 240
            })
        )]
    );
}

#[test]
fn a_photo_is_late_too_when_the_page_shows_before_the_finger_is_up() {
    let photo = |screen: Screen| screen.fill([200, 160, 400, 240], 0x1234);
    let page = Screen::new().card(TOP, 1);
    let mut panel = Panel::on(&home(1, 104));
    panel.watch.touched(60_000, true);
    panel.turn += 1;
    panel.show(60_060, &page);
    panel.watch.touched(60_120, false);
    panel.show(61_260, &photo(page.clone()));
    let (ms, percent) = (1200, 25);
    assert_eq!(panel.whats(), [What::Late { ms, percent }]);

    // Not if it's what another touch asked for, also right after the swipe.
    let mut panel = Panel::on(&home(1, 104));
    panel.watch.touched(60_000, true);
    panel.turn += 1;
    panel.show(60_060, &page);
    panel.watch.touched(60_120, false);
    panel.tap(60_200);
    panel.show(60_600, &photo(page));
    assert_eq!(panel.whats(), []);
}

#[test]
fn a_touch_that_shows_late_is_slow() {
    let mut panel = Panel::on(&home(1, 104));
    panel.tap(60_000);
    panel.show(60_980, &home(9, 104));
    panel.tap(70_000);
    panel.show(70_200, &home(1, 104));
    // It did nothing, and the value would have changed anyway.
    panel.tap(80_000);
    panel.show(89_000, &home(9, 104));
    assert_eq!(panel.whats(), [What::Slow(900)]);
}

#[test]
fn a_mark_answers_a_touch() {
    let mut panel = Panel::on(&home(1, 104));
    // While the finger is down, or for a short tap just after.
    panel.watch.touched(60_000, true);
    panel.watch.marked(60_020);
    panel.watch.touched(60_080, false);
    panel.show(60_980, &home(9, 104));
    panel.tap(70_000);
    panel.watch.marked(70_090);
    panel.show(70_980, &home(1, 104));
    // Not one that is late itself, nor one from before.
    panel.tap(80_000);
    panel.watch.marked(80_780);
    panel.show(81_500, &home(9, 104));
    panel.tap(90_000);
    panel.show(90_980, &home(1, 104));
    assert_eq!(panel.whats(), [What::Slow(700), What::Slow(900)]);
}

#[test]
fn a_mark_that_goes_is_no_flicker() {
    let marked = || home(1, 104).fill([404, 0, 396, 4], 0x001f);
    let mut panel = Panel::on(&home(1, 104));
    panel.tap(60_000);
    // An answer to that, and then the mark is in one picture and not in the next.
    panel.show(60_100, &home(1, 104).fill([0, 300, 64, 32], 0x07e0));
    panel.show_with(true, 61_500, &marked());
    panel.show(61_700, &home(1, 104));
    assert_eq!(panel.whats(), []);

    // What flickers while it stays is one.
    let mut panel = Panel::on(&home(1, 104));
    panel.show_with(true, 61_500, &marked());
    let value = |color| marked().fill([0, 300, 64, 32], color);
    panel.show_with(true, 63_000, &value(0x07e0));
    panel.show_with(true, 63_200, &marked());
    assert_eq!(panel.whats(), [What::Flickered(200)]);

    // As it is without one.
    let mut panel = Panel::on(&home(1, 104));
    panel.show(61_500, &marked());
    panel.show(61_700, &home(1, 104));
    assert_eq!(panel.whats(), [What::Flickered(200)]);
}

#[test]
fn a_panel_that_lets_a_finger_wait_is_stuck() {
    let mut panel = Panel::on(&home(1, 104));
    // Nobody waits for this one,
    panel.watch.busy(50_000, 1170);
    panel.tap(52_000);
    // nor for long for this one.
    panel.watch.busy(60_000, 300);
    panel.tap(60_200);
    panel.watch.busy(70_000, 1170);
    panel.tap(70_500);
    assert_eq!(panel.whats(), [What::Stuck(1170)]);
}

#[test]
fn a_glitch_says_what_where_and_when() {
    let glitch = Glitch {
        at_ms: 60_000,
        page: "v0.p1".into(),
        what: What::Moved {
            by: 40,
            back_after: Some(250),
        },
        area: Some(Area {
            x: 0,
            y: 144,
            width: 800,
            height: 66,
        }),
    };
    assert_eq!(
        glitch.to_string(),
        "moved 40 px down, and back after 250 ms, at 0,144 800x66, on v0.p1, at 60000 ms"
    );
}
