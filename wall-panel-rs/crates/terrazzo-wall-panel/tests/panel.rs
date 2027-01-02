//! The panel on a frame buffer in memory, against a scripted Home Assistant.
#![allow(
    clippy::indexing_slicing,
    clippy::panic,
    reason = "a test stops at the first surprise"
)]
mod common;

use common::{
    FIXTURES, Screen, answer, change, config, design, draw, panel, posted, scaled, scaled_by, tap,
    touch, values,
};
use embedded_graphics::geometry::Size;
use embedded_graphics::pixelcolor::{Rgb565, RgbColor};
use rc_device::MonoFonts;
use rc_player::{NextFrame, Time, TouchPhase};
use terrazzo_wall_client::{Config, Identity, Method, Saver, Step};
use terrazzo_wall_panel::{PanelFonts, Prepared, WallPanel};

const TILE: Size = Size::new(400, 56);

fn tile(values: &str) -> WallPanel<Rgb565> {
    panel(TILE, &[(&design("tile"), values)])
}

/// The first frame of a tile with these values.
fn first_frame(values: &str) -> Vec<Rgb565> {
    let mut screen = Screen::new(400, 56);
    assert!(draw(&mut tile(values), &mut screen, 0).is_drawn);
    screen.pixels
}

#[test]
fn every_fixture_loads_and_draws() {
    for (name, width, height) in FIXTURES {
        let card = (&design(name)[..], &values(name)[..]);
        let mut panel = panel(Size::new(width, height), &[card]);
        let mut screen = Screen::new(width, height);
        assert!(draw(&mut panel, &mut screen, 0).is_drawn, "{name}");
        assert_eq!(panel.status(), "", "{name}");
        assert_eq!(screen.painted(), screen.pixels.len(), "{name}");
        let first = screen.pixels[0];
        assert!(screen.pixels.iter().any(|&p| p != first), "{name} is blank");
    }
}

/// Designs dim what is off by its opacity, and the player can't blend.
#[test]
fn a_switch_that_is_off_is_dimmer_than_one_that_is_on() {
    let mut screen = Screen::new(400, 300);
    let card = (&design("entities")[..], &values("entities")[..]);
    assert!(draw(&mut panel(Size::new(400, 300), &[card]), &mut screen, 0).is_drawn);
    // The track beside the knob, and that of the light above it, which is on.
    let pixel = |x: usize, y: usize| screen.pixels[y * 400 + x];
    let (on, off) = (pixel(360, 57), pixel(380, 104));
    assert!(on.r() == 31, "{on:?}");
    assert!((8..18).contains(&off.r()), "{off:?}");
}

#[test]
fn the_first_frame_shows_the_pushed_name() {
    let baked = first_frame("{}");
    let pushed = first_frame(r#"{"light.s0.name": "Hall"}"#);
    assert!(baked != pushed);
    // It is the same picture when the name comes later.
    let mut late = tile("{}");
    let mut screen = Screen::new(400, 56);
    draw(&mut late, &mut screen, 0);
    change(&mut late, r#"{"light.s0.name": "Hall"}"#);
    draw(&mut late, &mut screen, 1000);
    assert!(screen.pixels == pushed);
}

#[test]
fn a_value_that_does_not_fit_leaves_the_rest() {
    let good = first_frame(r#"{"light.s0.name": "Hall", "light.s0.state": "Dim"}"#);
    let mixed = first_frame(
        r#"{"light.s0.is_on": "maybe", "light.s0.name": "Hall", "light.s0.is_available": null,
            "light.s0.nothing": 3, "light.s0.state": "Dim"}"#,
    );
    assert!(good == mixed);
}

#[test]
fn a_boolean_reaches_an_integer_slot() {
    assert!(
        first_frame(r#"{"light.s0.is_on": true}"#) != first_frame(r#"{"light.s0.is_on": false}"#)
    );
}

#[test]
fn a_change_repaints_part_of_the_frame() {
    let mut panel = tile(&values("tile"));
    let mut screen = Screen::new(400, 56);
    draw(&mut panel, &mut screen, 0);
    draw(&mut panel, &mut screen, 1000);
    change(&mut panel, r#"{"light.s0.state": "Off"}"#);
    let before = screen.pixels.clone();
    assert!(draw(&mut panel, &mut screen, 2000).is_drawn);
    assert!(screen.pixels != before);
    let painted = screen.painted();
    assert!(painted < screen.pixels.len() / 2, "{painted} pixels");
}

/// What the board's timing run does: a change that only the screen knows of.
#[cfg(feature = "bench")]
#[test]
fn a_change_to_time_repaints_part_of_the_frame() {
    use terrazzo_wall_panel::Change;

    for (name, width, height, what, entity) in [
        ("gauge", 300, 200, Change::Number, "sensor.s0"),
        ("tile", 400, 56, Change::Light, "light.s0"),
    ] {
        let size = Size::new(width, height);
        let mut panel = panel(size, &[(&design(name)[..], &values(name)[..])]);
        let mut screen = Screen::new(width, height);
        panel.change(what, false);
        draw(&mut panel, &mut screen, 0);
        // Long enough for what moves to be still.
        for ms in 1..100 {
            draw(&mut panel, &mut screen, ms * 100);
        }
        let before = screen.pixels.clone();
        let changed = panel.change(what, true);
        assert!(
            changed.is_some_and(|changed| changed.ends_with(entity)),
            "{name}"
        );
        assert!(draw(&mut panel, &mut screen, 20_000).is_drawn, "{name}");
        assert!(screen.painted() < screen.pixels.len(), "{name}");
        draw(&mut panel, &mut screen, 30_000);
        assert!(screen.pixels != before, "{name}");

        panel.redraw();
        draw(&mut panel, &mut screen, 40_000);
        assert_eq!(screen.painted(), screen.pixels.len(), "{name}");
    }
    let mut panel = tile(&values("tile"));
    assert_eq!(panel.change(Change::Number, true), None);
}

#[test]
fn nothing_new_draws_nothing() {
    let mut panel = tile(&values("tile"));
    let mut screen = Screen::new(400, 56);
    draw(&mut panel, &mut screen, 0);
    draw(&mut panel, &mut screen, 1000);
    assert!(!draw(&mut panel, &mut screen, 2000).is_drawn);
    assert_eq!(screen.painted(), 0);
}

#[test]
fn a_tap_posts_the_tiles_action() {
    let mut panel = tile(&values("tile"));
    draw(&mut panel, &mut Screen::new(400, 56), 0);
    assert!(!panel.is_waiting());
    tap(&mut panel, 200.0, 28.0);
    assert!(panel.is_waiting());
    let Step::Request(request) = panel.step() else {
        panic!("waits")
    };
    assert_eq!(request.method, Method::Post);
    assert_eq!(request.path, "/api/terrazzo/wall/v1/actions/d/s0");
    assert!(request.body.contains("light.s0"), "{}", request.body);
    panel.handle(&request, 200, b"{}");
    assert!(answer(&mut panel, 200, br#"{"cursor": "2", "etag": "e"}"#).contains("/values/"));
    assert!(!panel.is_waiting());
}

#[test]
fn a_poll_gives_way_to_another_dashboard() {
    let mut panel = tile("{}");
    let Step::Request(poll) = panel.step() else {
        panic!("waits")
    };
    assert!(!panel.is_waiting());
    assert!(panel.switch_dashboard("d2"));
    assert!(panel.is_waiting());
    let Step::Request(next) = panel.step() else {
        panic!("waits")
    };
    assert!(poll.path.contains("/values/d?") && next.path.ends_with("/dashboards/d2"));
    assert!(!panel.is_waiting());
}

#[test]
fn a_damaged_design_is_a_status_and_the_next_one_plays() {
    let tile = design("tile");
    let cards = [(&tile[..tile.len() / 2], "{}"), (&tile[..], "{}")];
    let mut panel = panel(TILE, &cards);
    let mut screen = Screen::new(400, 56);
    assert!(draw(&mut panel, &mut screen, 0).is_drawn);
    let status = panel.status();
    assert!(
        status.starts_with("design design-0 doesn't load"),
        "{status}"
    );
    assert!(!panel.is_waiting());
    panel.page(true);
    draw(&mut panel, &mut screen, 1000);
    assert_eq!(panel.status(), "");
    assert!(screen.pixels == first_frame("{}"));
}

#[test]
fn a_design_that_doesnt_load_is_an_error_of_its_screen_also_when_another_is_on() {
    let tile = design("tile");
    let half = &tile[..tile.len() / 2];
    let cards = [(&tile[..], "{}"), (half, "{}"), (&tile[..], "{}")];
    let mut panel = panel(TILE, &cards);
    let errors = |panel: &WallPanel<Rgb565>| {
        let errors = panel.errors();
        errors
            .map(|(screen, why)| (screen.to_string(), why.to_string()))
            .collect::<Vec<_>>()
    };
    assert_eq!(errors(&panel), []);
    while panel.check() {}
    let found = errors(&panel);
    assert_eq!(found.len(), 1, "{found:?}");
    assert_eq!(found[0].0, "s1");
    let why = &found[0].1;
    assert!(why.starts_with("design design-1 doesn't load"), "{why}");
    assert_eq!(panel.status(), "");

    // It is no error of the next view or of another design in its place.
    let body = r#"{"cursor": "2", "etag": "e", "cards": {"s1": {"design": "other", "rc": "/rc/o",
        "values": {}}}}"#;
    answer(&mut panel, 200, body.as_bytes());
    assert_eq!(errors(&panel), []);
    assert_eq!(answer(&mut panel, 200, &tile), "/rc/o");
    while panel.check() {}
    assert_eq!(errors(&panel), []);
}

#[test]
fn a_status_goes_over_the_design_and_away_again() {
    let mut panel = tile("{}");
    let mut screen = Screen::new(400, 56);
    draw(&mut panel, &mut screen, 0);
    let clean = screen.pixels.clone();
    panel.say("no Wi-Fi");
    assert!(draw(&mut panel, &mut screen, 1000).is_drawn);
    assert!(screen.pixels != clean);
    panel.say("");
    assert!(draw(&mut panel, &mut screen, 2000).is_drawn);
    assert!(screen.pixels == clean);
}

#[test]
fn a_view_without_cards_is_black_until_one_comes_back() {
    let size = Size::new(400, 120);
    let mut panel = panel(size, &[(&design("tile"), &values("tile"))]);
    let mut screen = Screen::new(size.width, size.height);
    draw(&mut panel, &mut screen, 0);
    // Long enough for what moves to be still.
    draw(&mut panel, &mut screen, 5000);
    let card = screen.pixels.clone();

    let none = br#"{"cursor": "2", "etag": "e", "screens": [], "cards": {}}"#;
    answer(&mut panel, 200, none);
    assert!(draw(&mut panel, &mut screen, 6000).is_drawn);
    assert_eq!(panel.status(), "this view has nothing to show");
    assert_eq!(screen.painted(), screen.pixels.len());
    let (above, line) = screen.pixels.split_at(400 * 90);
    assert!(above.iter().all(|&pixel| pixel == Rgb565::BLACK));
    assert!(line.iter().any(|&pixel| pixel != Rgb565::BLACK));
    assert!(!draw(&mut panel, &mut screen, 7000).is_drawn, "once");
    // There is nothing under a finger.
    tap(&mut panel, 200.0, 28.0);
    assert!(!panel.is_waiting());

    let back = format!(
        r#"{{"cursor": "3", "etag": "e", "screens": ["s0"],
            "cards": {{"s0": {{"design": "design-0", "rc": "/rc/0", "values": {}}}}}}}"#,
        values("tile")
    );
    answer(&mut panel, 200, back.as_bytes());
    assert_eq!(panel.status(), "", "the design was kept");
    // The tap showed the overlay, which goes by itself.
    draw(&mut panel, &mut screen, 8000);
    draw(&mut panel, &mut screen, 60_000);
    draw(&mut panel, &mut screen, 65_000);
    assert!(screen.pixels == card);
}

#[test]
fn a_swipe_from_an_edge_turns_the_page() {
    let tile = design("tile");
    let mut panel = panel(TILE, &[(&tile, "{}"), (&tile, "{}")]);
    draw(&mut panel, &mut Screen::new(400, 56), 0);
    assert_eq!(panel.client().screen(), Some("s0"));
    for (from, to, screen) in [(395.0, 300.0, "s1"), (5.0, 100.0, "s0")] {
        touch(&mut panel, TouchPhase::Down, from, 28.0);
        touch(&mut panel, TouchPhase::Drag, to, 28.0);
        touch(&mut panel, TouchPhase::Up, to, 28.0);
        assert_eq!(panel.client().screen(), Some(screen));
    }
    assert!(!panel.is_waiting(), "a swipe is not a tap");
}

#[test]
fn a_tap_at_an_edge_is_still_a_tap() {
    let mut panel = tile("{}");
    draw(&mut panel, &mut Screen::new(400, 56), 0);
    tap(&mut panel, 390.0, 28.0);
    assert!(panel.is_waiting());
}

#[test]
fn two_buffers_that_swap_show_the_same_as_one() {
    let mut panel = tile(&values("tile"));
    let mut buffers = [Screen::new(400, 56), Screen::new(400, 56)];
    let mut one = tile(&values("tile"));
    let mut screen = Screen::new(400, 56);
    let steps: [fn(&mut WallPanel<Rgb565>); 6] = [
        |_| {},
        |panel| panel.say("no Wi-Fi"),
        |panel| change(panel, r#"{"light.s0.state": "Off"}"#),
        |panel| panel.say(""),
        |panel| change(panel, r#"{"light.s0.state": "Dim"}"#),
        |panel| change(panel, r#"{"light.s0.name": "Hall"}"#),
    ];
    for (step, ms) in steps.iter().zip((0..).step_by(1000)) {
        step(&mut one);
        draw(&mut one, &mut screen, ms);
        step(&mut panel);
        let (time, fonts) = (Time::at(ms), PanelFonts::new(MonoFonts));
        let Ok(is_new) = panel.mark(time, &mut buffers[0], &fonts);
        let Ok(frame) = panel.draw(time, &mut buffers[1], &fonts, 2);
        assert!(is_new != frame.is_drawn, "one of them at {ms} ms");
        if frame.is_drawn {
            buffers.swap(0, 1);
            let Ok(()) = panel.swapped(&mut buffers[1]);
        }
        assert!(buffers[0].pixels == screen.pixels, "at {ms} ms");
    }
}

/// Every card but for its text, whose letters come in whole sizes.
#[test]
fn a_scale_draws_the_same_picture_larger() {
    let (name, width, height) = ("thermostat", 400, 400);
    let card = (&design(name)[..], &values(name)[..]);
    let mut small = Screen::new(width, height);
    draw(&mut panel(small.size, &[card]), &mut small, 0);
    let mut large = Screen::new(2 * width, 2 * height);
    draw(&mut scaled(2.0, large.size, &[card]), &mut large, 0);
    assert_eq!(large.painted(), large.pixels.len());
    let same = (0..height)
        .flat_map(|y| (0..width).map(move |x| (x, y)))
        .filter(|&(x, y)| {
            small.pixels[(y * width + x) as usize]
                == large.pixels[(2 * y * 2 * width + 2 * x) as usize]
        })
        .count();
    assert!(same * 100 > small.pixels.len() * 95, "{same} the same");
}

#[test]
fn at_a_scale_a_change_still_repaints_part_of_the_frame() {
    let (tile, values) = (design("tile"), values("tile"));
    for (scale, width, height) in [(1.5, 600, 84), (2.0, 800, 112)] {
        let mut panel = scaled(scale, Size::new(width, height), &[(&tile, &values)]);
        let mut screen = Screen::new(width, height);
        draw(&mut panel, &mut screen, 0);
        draw(&mut panel, &mut screen, 1000);
        change(&mut panel, r#"{"light.s0.state": "Off"}"#);
        assert!(draw(&mut panel, &mut screen, 2000).is_drawn);
        assert!(screen.painted() < screen.pixels.len() / 2);
        // What was kept is what drawing all of it gives.
        let partly = screen.pixels.clone();
        panel.say("no Wi-Fi");
        draw(&mut panel, &mut screen, 3000);
        assert!(screen.pixels != partly);
        panel.say("");
        draw(&mut panel, &mut screen, 4000);
        assert!(screen.pixels == partly, "at {scale}");
    }
}

/// Home Assistant sets another size while the panel runs: the host hears of it once, and the next
/// design is as large as on a panel that started like that.
#[test]
fn another_scale_from_home_assistant_is_kept_and_draws_the_next_design() {
    let (tile, values) = (design("tile"), values("tile"));
    let size = Size::new(800, 112);
    let mut panel = WallPanel::new(Config {
        identity: Some(Identity {
            id: "desk-1".into(),
            name: "Desk".into(),
            model: "Test".into(),
            version: "1".into(),
        }),
        ..config(size)
    });
    let mut screen = Screen::new(size.width, size.height);
    let card = |sha: &str| {
        format!(
            r#"{{"cursor": "1", "etag": "e", "screens": ["s0"],
                "cards": {{"s0": {{"design": "{sha}", "rc": "/rc/{sha}", "values": {values}}}}}}}"#
        )
    };
    let told = br#"{"panel": {"cursor": "1.1"}}"#;
    assert!(answer(&mut panel, 200, told).ends_with("/panels/desk-1"));
    let list = br#"{"dashboards": [{"url_path": "d", "title": "D", "default": true}]}"#;
    answer(&mut panel, 200, list);
    let layout =
        br#"{"dashboard": "d", "etag": "e", "views": [{"index": 0, "path": "v", "title": "V"}]}"#;
    answer(&mut panel, 200, layout);
    answer(&mut panel, 200, card("small").as_bytes());
    assert_eq!(answer(&mut panel, 200, &tile), "/rc/small");
    draw(&mut panel, &mut screen, 0);
    assert_eq!(panel.scales(), [1.0, 1.0]);
    assert_eq!(panel.set_up(), None);
    let small = screen.pixels.clone();

    let settings = br#"{"cursor": "2", "etag": "e",
        "panel": {"cursor": "2.1", "settings": {"scale": 2, "font_scale": 1.25}}}"#;
    assert!(answer(&mut panel, 200, settings).contains("/values/d?"));
    assert_eq!(panel.scales(), [2.0, 1.25]);
    let set_up = panel.set_up();
    let set_up = set_up.map(|set_up| (set_up.scale, set_up.font_scale));
    assert_eq!(set_up, Some((Some(2.0), Some(1.25))));
    assert_eq!(panel.set_up(), None, "once");

    let asked = answer(&mut panel, 200, card("large").as_bytes());
    assert!(asked.contains("width=400&height=56"), "{asked}");
    assert_eq!(answer(&mut panel, 200, &tile), "/rc/large");
    draw(&mut panel, &mut screen, 1000);
    assert!(screen.pixels != small);
    let started = Config {
        scale: 2.0,
        font_scale: 1.25,
        ..config(size)
    };
    let mut expected = Screen::new(size.width, size.height);
    draw(
        &mut scaled_by(started, &[(&tile, &values)]),
        &mut expected,
        0,
    );
    assert!(screen.pixels == expected.pixels);
}

#[test]
fn touches_are_in_pixels_and_distances_in_dp() {
    let (tile, values) = (design("tile"), values("tile"));
    let size = Size::new(800, 112);
    let new = || {
        let mut panel = scaled(2.0, size, &[(&tile, &values), (&tile, &values)]);
        draw(&mut panel, &mut Screen::new(800, 112), 0);
        panel
    };
    // The far half is only there if the touch is scaled.
    let mut tapped = new();
    tap(&mut tapped, 700.0, 90.0);
    assert!(posted(&mut tapped).0.contains("/actions/"));

    // 40 pixels from the edge is within its 24 dp, and 100 aren't yet the 60 dp a swipe takes.
    let mut swiped = new();
    touch(&mut swiped, TouchPhase::Down, 760.0, 56.0);
    touch(&mut swiped, TouchPhase::Drag, 660.0, 56.0);
    assert_eq!(swiped.client().screen(), Some("s0"));
    touch(&mut swiped, TouchPhase::Drag, 630.0, 56.0);
    assert_eq!(swiped.client().screen(), Some("s1"));

    // 14 pixels aren't yet the 8 dp a drag takes.
    let mut held = new();
    let mut screen = Screen::new(800, 112);
    touch(&mut held, TouchPhase::Down, 400.0, 56.0);
    draw(&mut held, &mut screen, 1000);
    touch(&mut held, TouchPhase::Drag, 414.0, 56.0);
    draw(&mut held, &mut screen, 1500);
    let (_, body) = posted(&mut held);
    assert!(body.ends_with(r#""x":200,"y":28,"width":400}"#), "{body}");
}

#[test]
fn a_finger_held_on_a_tile_asks_for_its_details_and_does_not_tap_it() {
    let mut panel = tile(&values("tile"));
    let mut screen = Screen::new(400, 56);
    draw(&mut panel, &mut screen, 0);
    touch(&mut panel, TouchPhase::Down, 200.0, 28.0);
    let frame = draw(&mut panel, &mut screen, 1000);
    assert_ne!(frame.next, NextFrame::Idle, "nobody else would come round");
    touch(&mut panel, TouchPhase::Drag, 203.0, 26.0);
    draw(&mut panel, &mut screen, 1400);
    assert!(!panel.is_waiting(), "too soon");
    draw(&mut panel, &mut screen, 1500);
    let (path, body) = posted(&mut panel);
    assert_eq!(path, "/api/terrazzo/wall/v1/details/d/s0");
    assert!(body.contains("light.s0"), "{body}");
    assert!(body.ends_with(r#""x":200,"y":28,"width":400}"#), "{body}");
    touch(&mut panel, TouchPhase::Up, 203.0, 26.0);
    draw(&mut panel, &mut screen, 3000);
    assert!(!panel.is_waiting(), "it goes up without a tap");
    tap(&mut panel, 200.0, 28.0);
    assert!(posted(&mut panel).0.contains("/actions/"));
}

#[test]
fn a_finger_held_where_the_card_has_no_action_says_where() {
    let size = Size::new(400, 400);
    let mut panel = panel(size, &[(&design("thermostat"), &values("thermostat"))]);
    let mut screen = Screen::new(400, 400);
    draw(&mut panel, &mut screen, 0);
    touch(&mut panel, TouchPhase::Down, 200.0, 8.0);
    draw(&mut panel, &mut screen, 1000);
    draw(&mut panel, &mut screen, 1600);
    assert_eq!(posted(&mut panel).1, r#"{"x":200,"y":8,"width":400}"#);
}

#[test]
fn a_drag_is_not_a_hold() {
    let mut panel = tile(&values("tile"));
    let mut screen = Screen::new(400, 56);
    draw(&mut panel, &mut screen, 0);
    touch(&mut panel, TouchPhase::Down, 200.0, 28.0);
    draw(&mut panel, &mut screen, 1000);
    touch(&mut panel, TouchPhase::Drag, 230.0, 28.0);
    draw(&mut panel, &mut screen, 5000);
    assert!(!panel.is_waiting());
}

#[test]
fn a_finger_held_at_the_edge_does_not_tap_either() {
    let mut panel = tile(&values("tile"));
    let mut screen = Screen::new(400, 56);
    draw(&mut panel, &mut screen, 0);
    touch(&mut panel, TouchPhase::Down, 12.0, 28.0);
    draw(&mut panel, &mut screen, 1000);
    draw(&mut panel, &mut screen, 1500);
    let (path, body) = posted(&mut panel);
    assert_eq!(path, "/api/terrazzo/wall/v1/details/d/s0");
    assert!(body.contains("light.s0"), "{body}");
    touch(&mut panel, TouchPhase::Up, 12.0, 28.0);
    draw(&mut panel, &mut screen, 3000);
    assert!(!panel.is_waiting(), "it goes up without a tap");
}

/// A tile that is on when it's saved, and the panel after a restart.
fn restarted() -> WallPanel<Rgb565> {
    let mut before = tile(&values("tile"));
    let mut screen = Screen::new(400, 56);
    draw(&mut before, &mut screen, 0);
    let mut saver = Saver::new("home");
    assert!(saver.next(before.client(), 0).is_none());
    let Some(save) = saver.next(before.client(), 60_000) else {
        panic!("nothing is saved")
    };
    let mut after = WallPanel::new(common::config(TILE));
    let designs = save.designs.unwrap_or_default();
    assert!(after.restore(&mut Saver::new("home"), save.text.as_bytes(), &designs));
    after
}

#[test]
fn after_a_restart_the_saved_screen_is_there_and_says_so() {
    let mut panel = restarted();
    assert_eq!(panel.status(), "Saved values");
    panel.say("joining Wi-Fi");
    assert_eq!(panel.status(), "Saved values: joining Wi-Fi");
    let mut screen = Screen::new(400, 56);
    assert!(draw(&mut panel, &mut screen, 0).is_drawn);
    // Above the line it is as it was.
    let mut before = Screen::new(400, 56);
    draw(&mut tile(&values("tile")), &mut before, 0);
    assert!(screen.pixels[..400 * 10] == before.pixels[..400 * 10]);
    assert!(screen.pixels != before.pixels);
}

#[test]
fn a_saved_screen_takes_no_taps() {
    let mut panel = restarted();
    let mut screen = Screen::new(400, 56);
    draw(&mut panel, &mut screen, 0);
    tap(&mut panel, 200.0, 28.0);
    touch(&mut panel, TouchPhase::Down, 200.0, 28.0);
    draw(&mut panel, &mut screen, 100);
    draw(&mut panel, &mut screen, 1000);
    touch(&mut panel, TouchPhase::Up, 200.0, 28.0);
    assert!(!panel.is_waiting());
    match panel.step() {
        Step::Request(request) => assert_eq!(request.method, Method::Get),
        Step::WaitMs(ms) => panic!("waits {ms} ms"),
    }
}

/// A host with two frames, and one more for the next screen.
struct Frames {
    shown: Screen,
    back: Screen,
    spare: Screen,
    is_even: bool,
}

impl Frames {
    fn new() -> Self {
        let [shown, back, spare] = [(); 3].map(|()| Screen::new(400, 56));
        Self {
            shown,
            back,
            spare,
            is_even: false,
        }
    }

    fn draw(&mut self, panel: &mut WallPanel<Rgb565>, ms: u64) {
        let is_turned = panel.take_turned() == Some(true);
        if is_turned {
            std::mem::swap(&mut self.back, &mut self.spare);
        }
        let fonts = PanelFonts::new(MonoFonts);
        let age = if is_turned || self.is_even { 1 } else { 2 };
        let Ok(frame) = panel.draw(Time::at(ms), &mut self.back, &fonts, age);
        if frame.is_drawn || is_turned {
            std::mem::swap(&mut self.back, &mut self.shown);
            self.is_even = false;
        }
    }

    /// What a host does when it has nothing else to do.
    fn even_out(&mut self) {
        self.even_out_rows(56);
    }

    /// The first rows of it: it may be interrupted.
    fn even_out_rows(&mut self, rows: usize) {
        let pixels = ..rows.saturating_mul(400);
        self.back.pixels[pixels].copy_from_slice(&self.shown.pixels[pixels]);
        self.is_even = rows == 56;
    }

    fn prepare(&mut self, panel: &mut WallPanel<Rgb565>, ms: u64) -> usize {
        let fonts = PanelFonts::new(MonoFonts);
        let mut step = || panel.prepare(true, Time::at(ms), &mut self.spare, &fonts);
        std::iter::from_fn(|| (step() == Ok(Prepared::Some)).then_some(())).count()
    }
}

#[test]
fn a_screen_drawn_ahead_is_the_same_as_one_that_is_not() {
    let values = [
        r#"{"light.s0.name": "Hall"}"#,
        r#"{"light.s0.name": "Attic"}"#,
    ];
    let design = design("tile");
    let new = || panel(TILE, &[(&design, values[0]), (&design, values[1])]);
    let (mut ahead, mut plain) = (new(), new());
    let (mut a, mut b) = (Frames::new(), Frames::new());
    for (panel, frames) in [(&mut ahead, &mut a), (&mut plain, &mut b)] {
        frames.draw(panel, 0);
        frames.draw(panel, 20);
    }
    assert_eq!(a.prepare(&mut ahead, 40), 2, "it loads, and draws");
    assert_eq!(a.prepare(&mut ahead, 60), 0);
    for (n, name) in ["Loft", "Cellar", "Porch"].into_iter().enumerate() {
        // The other screen changes while it is ahead, and then the one that is shown does.
        for (panel, frames) in [(&mut ahead, &mut a), (&mut plain, &mut b)] {
            let ms = 100 * n as u64 + 100;
            let other = if n % 2 == 0 { "s1" } else { "s0" };
            let body = format!(
                r#"{{"cursor": "2", "etag": "e", "cards": {{"{other}": {{"values": {{"light.s0.name": "{name}"}}}}}}}}"#
            );
            answer(panel, 200, body.as_bytes());
            frames.draw(panel, ms);
        }
        assert!(a.prepare(&mut ahead, 100 * n as u64 + 120) > 0);
        for (panel, frames) in [(&mut ahead, &mut a), (&mut plain, &mut b)] {
            let ms = 100 * n as u64 + 140;
            panel.page(true);
            frames.draw(panel, ms);
        }
        assert!(a.shown.pixels == b.shown.pixels, "turned to it, {n}");
        if n > 0 {
            a.even_out();
        }
        for (i, value) in ["A", "B", "C"].into_iter().enumerate() {
            for (panel, frames) in [(&mut ahead, &mut a), (&mut plain, &mut b)] {
                let shown = if n % 2 == 0 { "s1" } else { "s0" };
                let body = format!(
                    r#"{{"cursor": "2", "etag": "e", "cards": {{"{shown}": {{"values": {{"light.s0.name": "{value}"}}}}}}}}"#
                );
                answer(panel, 200, body.as_bytes());
                frames.draw(panel, 100 * n as u64 + 150 + i as u64);
            }
            assert!(a.shown.pixels == b.shown.pixels, "changed to {value}, {n}");
        }
    }
}

#[test]
fn a_frame_that_is_copied_in_part_is_drawn_right() {
    let values = [
        r#"{"light.s0.name": "Hall"}"#,
        r#"{"light.s0.name": "Attic"}"#,
    ];
    let design = design("tile");
    for rows in [0, 8, 24, 32, 55, 56] {
        let mut panel = panel(TILE, &[(&design, values[0]), (&design, values[1])]);
        let mut frames = Frames::new();
        frames.draw(&mut panel, 0);
        frames.draw(&mut panel, 20);
        assert!(frames.prepare(&mut panel, 40) > 0);
        // The other frame has the screen before this, and then what this one had before each change.
        panel.page(true);
        frames.draw(&mut panel, 60);
        for (ms, name) in (80..).step_by(20).zip(["Loft", "Cellar", "Porch"]) {
            frames.even_out_rows(rows);
            let body = format!(
                r#"{{"cursor": "2", "etag": "e", "cards": {{"s1": {{"values": {{"light.s0.name": "{name}"}}}}}}}}"#
            );
            answer(&mut panel, 200, body.as_bytes());
            frames.draw(&mut panel, ms);
            let whole = first_frame(&format!(r#"{{"light.s0.name": "{name}"}}"#));
            assert!(frames.shown.pixels == whole, "{name}, {rows} rows");
        }
    }
}

/// A panel that Home Assistant knows, with two cards, and a poll held.
fn known() -> WallPanel<Rgb565> {
    let mut panel = WallPanel::new(Config {
        identity: Some(Identity {
            id: "esp32s3-0011".into(),
            name: "Kitchen".into(),
            model: "Wall panel".into(),
            version: "1".into(),
        }),
        ..config(TILE)
    });
    answer(&mut panel, 200, br#"{"panel": {"cursor": "1.1"}}"#);
    let tile = (&design("tile")[..], &values("tile")[..]);
    common::fetch(&mut panel, &[tile, tile]);
    let Step::Request(poll) = panel.step() else {
        panic!("no poll")
    };
    assert!(poll.is_poll());
    panel
}

#[test]
fn a_report_waits_for_all_that_is_done_for_the_screen() {
    let mut panel = known();
    let mut frames = Frames::new();
    frames.draw(&mut panel, 1000);
    // What it shows first.
    frames.draw(&mut panel, 3000);
    let report = panel.report_beside();
    let report = report.unwrap_or_else(|| panic!("no report"));
    panel.handle(&report, 200, br#"{"panel": {"cursor": "1.1"}}"#);

    let mut now = 10_000;
    let mut quiet_at = |panel: &mut WallPanel<Rgb565>, frames: &mut Frames, what: &str| {
        // Each is the last thing that was done.
        frames.draw(panel, now + 1999);
        assert!(
            panel.report_beside().is_none() && !panel.is_waiting(),
            "{what}"
        );
        now += 1999;
        now
    };
    frames.draw(&mut panel, 10_000);
    panel.page(true);
    frames.draw(&mut panel, 10_000);
    let at = quiet_at(&mut panel, &mut frames, "a turn");
    assert!(frames.prepare(&mut panel, at) > 0 || panel.check());
    quiet_at(&mut panel, &mut frames, "the next screen made ready");
    // Neither a tap nor a swipe.
    touch(&mut panel, TouchPhase::Down, 200.0, 5.0);
    touch(&mut panel, TouchPhase::Drag, 200.0, 50.0);
    touch(&mut panel, TouchPhase::Up, 200.0, 50.0);
    quiet_at(&mut panel, &mut frames, "a finger");
    panel.screen_busy();
    let at = quiet_at(&mut panel, &mut frames, "what the host does");
    frames.draw(&mut panel, at + 1);
    assert!(panel.report_beside().is_some());
}

/// Two cards, the first on the glass since 1000 ms.
fn two_on_the_glass() -> (WallPanel<Rgb565>, Screen) {
    let tile = (&design("tile")[..], &values("tile")[..]);
    let mut panel = panel(TILE, &[tile, tile]);
    let mut screen = Screen::new(400, 56);
    draw(&mut panel, &mut screen, 900);
    panel.shown(1000);
    (panel, screen)
}

fn touch_at(panel: &mut WallPanel<Rgb565>, phase: TouchPhase, x: f32, at: Option<u64>) {
    panel.touch_at(rc_player::TouchEvent { phase, x, y: 5.0 }, at);
}

fn tap_at(panel: &mut WallPanel<Rgb565>, at: Option<u64>) {
    touch_at(panel, TouchPhase::Down, 200.0, at);
    touch_at(panel, TouchPhase::Up, 200.0, at);
}

#[test]
fn a_tap_on_what_is_on_the_glass_is_one_however_late_it_is_taken() {
    let (mut panel, mut screen) = two_on_the_glass();
    // The next frames change nothing of where things are.
    draw(&mut panel, &mut screen, 5000);
    panel.shown(5000);
    tap_at(&mut panel, Some(1200));
    assert!(posted(&mut panel).0.contains("/actions/"));
}

#[test]
fn a_tap_on_the_page_before_does_nothing_on_the_next() {
    let (mut panel, mut screen) = two_on_the_glass();
    panel.page(true);
    // Before it is drawn, as it is drawn, and once it is there.
    tap_at(&mut panel, Some(1100));
    draw(&mut panel, &mut screen, 1100);
    tap_at(&mut panel, Some(1300));
    panel.shown(2400);
    tap_at(&mut panel, Some(1500));
    draw(&mut panel, &mut screen, 2500);
    assert!(!matches!(panel.step(), Step::Request(request) if request.method == Method::Post));
    tap_at(&mut panel, Some(2500));
    assert!(posted(&mut panel).0.contains("/actions/"));
}

#[test]
fn a_finger_found_somewhere_can_swipe_but_not_tap_or_hold() {
    let (mut panel, mut screen) = two_on_the_glass();
    tap_at(&mut panel, None);
    assert!(!panel.is_waiting());
    touch_at(&mut panel, TouchPhase::Down, 200.0, None);
    draw(&mut panel, &mut screen, 2000);
    draw(&mut panel, &mut screen, 4000);
    assert!(!panel.is_waiting());
    touch_at(&mut panel, TouchPhase::Drag, 100.0, Some(4010));
    assert_eq!(panel.client().position(), (1, 2));
}

#[test]
fn swipes_during_a_long_frame_all_turn_the_page() {
    let (mut panel, _) = two_on_the_glass();
    for (from, to, at) in [(390.0, 200.0, 1), (10.0, 200.0, 0), (390.0, 200.0, 1)] {
        touch_at(&mut panel, TouchPhase::Down, from, Some(1100));
        touch_at(&mut panel, TouchPhase::Drag, to, Some(1200));
        touch_at(&mut panel, TouchPhase::Up, to, Some(1200));
        assert_eq!(panel.client().position(), (at, 2));
    }
    assert!(!matches!(panel.step(), Step::Request(request) if request.method == Method::Post));
}

#[test]
fn a_page_that_comes_under_a_finger_is_not_tapped() {
    let (mut panel, mut screen) = two_on_the_glass();
    touch_at(&mut panel, TouchPhase::Down, 200.0, Some(1100));
    panel.page(true);
    draw(&mut panel, &mut screen, 1200);
    panel.shown(1300);
    touch_at(&mut panel, TouchPhase::Up, 200.0, Some(1400));
    assert!(!matches!(panel.step(), Step::Request(request) if request.method == Method::Post));
}

#[test]
fn a_finger_is_held_from_when_it_came_down() {
    let (mut panel, mut screen) = two_on_the_glass();
    touch_at(&mut panel, TouchPhase::Down, 200.0, Some(1100));
    draw(&mut panel, &mut screen, 1590);
    assert!(!panel.is_waiting(), "too soon");
    draw(&mut panel, &mut screen, 1600);
    assert!(posted(&mut panel).0.contains("/details/"));
}

/// Two cards on a host that can slide, the second ready beside the first.
fn sliding() -> (WallPanel<Rgb565>, Frames) {
    let tile = (&design("tile")[..], &values("tile")[..]);
    let mut panel = panel(TILE, &[tile, tile, tile]);
    panel.set_slides(true);
    let mut frames = Frames::new();
    frames.draw(&mut panel, 0);
    frames.draw(&mut panel, 20);
    assert!(frames.prepare(&mut panel, 40) > 0);
    panel.shown(50);
    (panel, frames)
}

fn slide(panel: &mut WallPanel<Rgb565>, ms: u64) -> Option<(bool, u32)> {
    let slide = panel.slide(Time::at(ms))?;
    assert_eq!(slide.rows, 56);
    Some((slide.forward, slide.shift))
}

/// Has the screens settle from this time on. Where they were on the way.
fn settle(panel: &mut WallPanel<Rgb565>, ms: u64) -> Vec<u32> {
    let steps = (ms..).step_by(25).take(40);
    steps
        .map_while(|ms| slide(panel, ms))
        .map(|(_, shift)| shift)
        .collect()
}

#[test]
fn a_ready_screen_follows_the_finger_and_turns_once_it_is_up() {
    let (mut panel, mut frames) = sliding();
    touch(&mut panel, TouchPhase::Down, 300.0, 20.0);
    assert_eq!(slide(&mut panel, 100), None);
    touch(&mut panel, TouchPhase::Drag, 295.0, 20.0);
    assert_eq!(slide(&mut panel, 110), None);
    for (x, shift) in [(290.0, 2), (200.0, 92), (240.0, 52), (150.0, 142)] {
        touch(&mut panel, TouchPhase::Drag, x, 22.0);
        assert_eq!(slide(&mut panel, 200), Some((true, shift)));
    }
    assert_eq!(panel.client().position(), (0, 3));
    touch(&mut panel, TouchPhase::Up, 150.0, 22.0);
    let steps = settle(&mut panel, 300);
    assert!(steps.len() > 4 && steps.is_sorted(), "{steps:?}");
    assert_eq!(steps[0], 142);
    assert_eq!(panel.client().position(), (1, 3));
    // What slid in is what is shown.
    let beside = frames.spare.pixels.clone();
    frames.draw(&mut panel, 1300);
    assert!(frames.shown.pixels == beside);
    assert!(!matches!(panel.step(), Step::Request(request) if request.method == Method::Post));
}

#[test]
fn a_finger_that_comes_back_or_was_lost_turns_nothing() {
    for (last, to) in [
        (TouchPhase::Up, 250.0),
        (TouchPhase::Up, 200.0),
        (TouchPhase::Cancel, 150.0),
    ] {
        let (mut panel, _) = sliding();
        for (phase, x) in [
            (TouchPhase::Down, 300.0),
            (TouchPhase::Drag, 150.0),
            (TouchPhase::Drag, to),
            (last, to),
        ] {
            touch(&mut panel, phase, x, 20.0);
        }
        let steps = settle(&mut panel, 100);
        assert!(steps.iter().rev().is_sorted(), "{steps:?}");
        // The host is told that it is over.
        assert_eq!(steps.last(), Some(&0));
        assert_eq!(panel.client().position(), (0, 3));
        assert!(!matches!(panel.step(), Step::Request(request) if request.method == Method::Post));
    }
}

#[test]
fn a_finger_that_rests_lets_the_screen_go_back() {
    let (mut panel, _) = sliding();
    touch(&mut panel, TouchPhase::Down, 300.0, 20.0);
    touch(&mut panel, TouchPhase::Drag, 100.0, 20.0);
    assert_eq!(slide(&mut panel, 1000), Some((true, 192)));
    assert_eq!(slide(&mut panel, 5900), Some((true, 192)));
    assert_eq!(settle(&mut panel, 6000).last(), Some(&0));
    touch(&mut panel, TouchPhase::Up, 100.0, 20.0);
    assert_eq!(slide(&mut panel, 7000), None);
    assert_eq!(panel.client().position(), (0, 3));
}

#[test]
fn to_a_screen_that_isnt_ready_the_page_turns_at_once() {
    let (mut panel, _) = sliding();
    // Only the next one is.
    touch(&mut panel, TouchPhase::Down, 100.0, 20.0);
    touch(&mut panel, TouchPhase::Drag, 150.0, 20.0);
    assert_eq!(slide(&mut panel, 100), None);
    touch(&mut panel, TouchPhase::Drag, 161.0, 20.0);
    assert_eq!(slide(&mut panel, 110), None);
    assert_eq!(panel.client().position(), (2, 3));
    touch(&mut panel, TouchPhase::Up, 161.0, 20.0);

    // A finger that goes there after all moves nothing any more.
    let (mut panel, _) = sliding();
    touch(&mut panel, TouchPhase::Down, 200.0, 20.0);
    touch(&mut panel, TouchPhase::Drag, 150.0, 20.0);
    assert_eq!(slide(&mut panel, 100), Some((true, 42)));
    touch(&mut panel, TouchPhase::Drag, 300.0, 20.0);
    // The host is told so for the one that was there: it may have no frame for the other.
    assert_eq!(slide(&mut panel, 110), Some((true, 0)));
    touch(&mut panel, TouchPhase::Up, 300.0, 20.0);
    settle(&mut panel, 120);
    assert_eq!(panel.client().position(), (0, 3));
}

#[test]
fn the_next_finger_doesnt_wait_for_the_screens() {
    let (mut panel, mut frames) = sliding();
    for phase in [TouchPhase::Down, TouchPhase::Drag, TouchPhase::Up] {
        let x = if phase == TouchPhase::Down {
            300.0
        } else {
            100.0
        };
        touch_at(&mut panel, phase, x, Some(100));
    }
    assert!(slide(&mut panel, 110).is_some());
    // It aims at what has moved there, which isn't what it sees as the glass has it.
    tap_at(&mut panel, Some(150));
    assert_eq!(panel.client().position(), (1, 3));
    assert_eq!(slide(&mut panel, 160), None);
    frames.draw(&mut panel, 170);
    assert!(!matches!(panel.step(), Step::Request(request) if request.method == Method::Post));
}

#[test]
fn the_bar_stays_while_the_screens_move() {
    let tile = (&design("tile")[..], &values("tile")[..]);
    let size = Size::new(400, 200);
    let config = Config {
        keeps_bar: true,
        ..config(size)
    };
    let mut panel = scaled_by(config, &[tile, tile]);
    panel.say("No Wi-Fi");
    panel.set_slides(true);
    let [mut shown, mut spare] = [(); 2].map(|()| Screen::new(400, 200));
    draw(&mut panel, &mut shown, 0);
    let fonts = PanelFonts::new(MonoFonts);
    while panel.prepare(true, Time::at(10), &mut spare, &fonts) == Ok(Prepared::Some) {}
    touch(&mut panel, TouchPhase::Down, 300.0, 100.0);
    touch(&mut panel, TouchPhase::Drag, 200.0, 100.0);
    let slide = panel.slide(Time::at(20)).unwrap();
    assert!(slide.rows > 100 && slide.rows < 200, "{slide:?}");

    // The screen that came in is on the glass as the bar is drawn in it: nothing else is.
    touch(&mut panel, TouchPhase::Up, 200.0, 100.0);
    assert!(panel.slide(Time::at(30)).is_some());
    assert_eq!(panel.slide(Time::at(1000)), None);
    assert_eq!(panel.take_turned(), Some(true));
    assert_eq!(panel.client().position(), (1, 2));
    draw(&mut panel, &mut spare, 1010);
    let above = (slide.rows * 400) as usize;
    assert!(spare.painted() > 0);
    assert!(spare.painted.iter().take(above).all(|painted| !painted));
}
