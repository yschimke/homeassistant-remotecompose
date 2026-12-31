//! The styles to choose from are those the integration has.
#![expect(
    clippy::unwrap_used,
    reason = "a test stops at the first thing it did not expect"
)]
use std::collections::BTreeSet;

use terrazzo_wall_client::{RECOMMENDED, STYLES, known_style};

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
