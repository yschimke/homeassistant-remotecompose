//! The program as someone new runs it.
use std::path::Path;
use std::process::Command;

fn run(name: &str, steps: &[&str]) -> (bool, std::path::PathBuf) {
    let out = Path::new(env!("CARGO_TARGET_TMPDIR")).join(name);
    let _ = std::fs::remove_dir_all(&out);
    let mut program = Command::new(env!("CARGO_BIN_EXE_terrazzo-wall-desktop"));
    let status = program.arg("--out").arg(&out).args(steps).status();
    (status.is_ok_and(|status| status.success()), out)
}

fn frame(out: &Path, name: &str) -> Vec<u8> {
    std::fs::read(out.join(name)).unwrap_or_default()
}

#[test]
fn the_tour_shows_every_screen() {
    let (is_fine, out) = run("tour", &[]);
    assert!(is_fine);
    let mut frames: Vec<_> = std::fs::read_dir(&out)
        .unwrap()
        .map(|file| std::fs::read(file.unwrap().path()).unwrap())
        .collect();
    let count = frames.len();
    frames.sort();
    frames.dedup();
    assert_eq!(
        (count, frames.len()),
        (8, 8),
        "each step changes the screen"
    );
}

#[test]
fn a_tap_is_undone_by_another() {
    let (is_fine, out) = run("taps", &["swipe", "swipe", "tap:100,40", "tap:100,40"]);
    assert!(is_fine);
    let [before, on, off] =
        ["02-swipe.png", "03-tap-100-40.png", "04-tap-100-40.png"].map(|name| frame(&out, name));
    assert!(before != on);
    assert!(on != off);
}

#[test]
fn a_step_that_isnt_one_is_an_error() {
    assert!(!run("steps", &["jump"]).0);
    assert!(!run("nowhere", &["dashboard:nowhere"]).0);
}

#[test]
fn a_home_is_the_demo_or_a_server() {
    assert!(!run("both", &["--demo", "--server", "http://localhost:1"]).0);
}
