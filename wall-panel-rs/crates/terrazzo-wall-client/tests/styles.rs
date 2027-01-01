//! The styles to choose from are those the integration has.
#![expect(
    clippy::unwrap_used,
    reason = "a test stops at the first thing it did not expect"
)]
use std::collections::BTreeSet;

use terrazzo_wall_client::{Kept, RECOMMENDED, STYLES, SetUp, known_style};

/// What is in the brackets after `name = ` in the integration.
fn list(name: &str) -> String {
    let file = concat!(
        env!("CARGO_MANIFEST_DIR"),
        "/../../../custom_components/terrazzo/wall_api.py"
    );
    let python = std::fs::read_to_string(file).unwrap();
    let (_, after) = python.split_once(&format!("\n{name} = (")).unwrap();
    let end = after.find("\n)").into_iter().chain(after.find(")\n")).min();
    after.get(..end.unwrap()).unwrap().into()
}

#[test]
fn they_are_the_integrations() {
    let themes = list("THEMES");
    // Each line is `("id", "Name", ("light", "dark")),`.
    let theirs: BTreeSet<_> = themes
        .lines()
        .filter_map(|line| {
            let mut quoted = line.split('"').skip(1).step_by(2);
            Some((quoted.next()?, quoted.next()?))
        })
        .collect();
    assert_eq!(theirs, BTreeSet::from(STYLES));
}

#[test]
fn those_that_suit_a_panel_come_first() {
    let recommended = list("RECOMMENDED_THEMES");
    let theirs: Vec<_> = recommended.split('"').skip(1).step_by(2).collect();
    let ours: Vec<_> = STYLES.iter().take(RECOMMENDED).map(|(id, _)| *id).collect();
    assert_eq!(ours, theirs);
}

#[test]
fn only_a_whole_id_is_known() {
    assert_eq!(known_style(b"ev-dash"), Some("ev-dash"));
    for damaged in [
        &b""[..],
        b"ev-das",
        b"ev-dash ",
        b"EV Dash",
        b"steampunk",
        &[0xFF; 7],
    ] {
        assert_eq!(known_style(damaged), None);
    }
}

fn set_up() -> SetUp {
    SetUp {
        scale: Some(1.25),
        start: Some("terrazzo-panel.esp32s3-0011".into()),
        layout: Some("rich".into()),
        ..SetUp::default()
    }
}

#[test]
fn what_home_assistant_sets_is_kept_as_a_whole() {
    let old = Kept {
        set_up: Some(set_up()),
        ..Kept::from_bytes(b"ikea\nbar=stays")
    };
    assert_eq!(
        old.to_text(),
        "ikea\nbar=stays\nscale=1.25\nstart=terrazzo-panel.esp32s3-0011\nlayout=rich"
    );
    let text = SetUp {
        font_scale: Some(1.5),
        ..SetUp::default()
    };
    let newer = |set_up| Kept {
        set_up: Some(set_up),
        ..Kept::default()
    };
    assert_eq!(
        old.clone().with(newer(text)).to_text(),
        "ikea\nbar=stays\ntext=1.5"
    );
    assert_eq!(
        old.with(newer(SetUp::default())).to_text(),
        "ikea\nbar=stays"
    );
    for damaged in ["\n\nscale=0", "\n\nscale=big", "\n\nstart=", "\n\nsize=2"] {
        assert_eq!(Kept::from_bytes(damaged.as_bytes()), Kept::default());
    }
}

#[test]
fn what_was_chosen_is_read_as_it_was_kept() {
    for style in [None, Some("ikea")] {
        for keeps_bar in [None, Some(true), Some(false)] {
            for set_up in [None, Some(set_up())] {
                let kept = Kept {
                    style,
                    keeps_bar,
                    set_up,
                };
                assert_eq!(Kept::from_bytes(kept.to_text().as_bytes()), kept);
            }
        }
    }
}

#[test]
fn a_style_kept_by_an_older_build_is_read() {
    let style = Some("ikea");
    let keeps_bar = None;
    assert_eq!(
        Kept::from_bytes(b"ikea"),
        Kept {
            style,
            keeps_bar,
            set_up: None
        }
    );
}

#[test]
fn what_is_damaged_was_not_chosen() {
    let keeps_bar = Some(true);
    let style = None;
    let read = Kept::from_bytes(b"steampunk\nbar=stays");
    assert_eq!(
        read,
        Kept {
            style,
            keeps_bar,
            set_up: None
        }
    );
    for damaged in [&b"\nbar=sta"[..], b"", b"\n\n", &[0xFF; 9]] {
        assert_eq!(Kept::from_bytes(damaged), Kept::default());
    }
}

#[test]
fn choosing_one_thing_leaves_the_other() {
    let style = |id| Kept {
        style: Some(id),
        ..Kept::default()
    };
    let bar = |stays| Kept {
        keeps_bar: Some(stays),
        ..Kept::default()
    };
    let both = style("ikea").with(bar(true));
    assert_eq!(both.to_text(), "ikea\nbar=stays");
    assert_eq!(
        both.clone().with(style("braun")).to_text(),
        "braun\nbar=stays"
    );
    assert_eq!(both.with(bar(false)).to_text(), "ikea\nbar=goes");
}
