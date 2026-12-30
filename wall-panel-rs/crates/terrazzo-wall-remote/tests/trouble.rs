//! What the status line says when something is wrong.
use terrazzo_wall_remote::Trouble;

#[test]
fn all_well_is_an_empty_line() {
    assert_eq!(Trouble::default().line(12_345), "");
}

#[test]
fn a_short_text_stays() {
    let trouble = Trouble {
        network: "No Wi-Fi: joining".into(),
        ..Trouble::default()
    };
    assert_eq!(trouble.line(0), "No Wi-Fi: joining");
    assert_eq!(trouble.line(9_000), "No Wi-Fi: joining");
}

#[test]
fn long_texts_take_turns() {
    let trouble = Trouble {
        network: "No Wi-Fi: joining".into(),
        last_run: format!("{}{}", "a".repeat(80), "é".repeat(5)),
    };
    let lines = [0, 4_000, 8_000, 12_000].map(|ms| trouble.line(ms));
    assert_eq!(lines[0], "1/3 No Wi-Fi: joining");
    assert_eq!(lines[1], format!("2/3 {}", "a".repeat(80)));
    assert_eq!(lines[2], "3/3 ééééé");
    assert_eq!(lines[3], lines[0]);
}

#[test]
fn a_run_is_told_without_directories() {
    let reason =
        "panicked at /home/me/.cargo/registry/src/x/esp-radio-1/src/lib.rs:12:5: no memory";
    assert_eq!(
        Trouble::of_run(&["joining Wi-Fi", "drawing"], reason),
        "Last run: panicked at lib.rs:12:5: no memory; at: joining Wi-Fi + drawing"
    );
    assert_eq!(
        Trouble::of_run(&[], ""),
        "Last run: stuck, or the power went; at: nothing"
    );
}
