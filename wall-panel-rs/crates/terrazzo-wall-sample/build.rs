//! Takes the home in `recorded/`, or the one in the folder that `SAMPLE_HOME` names: a
//! `sample.json`, and its designs as `<start of the hash>.rc`.
#![allow(clippy::unwrap_used, reason = "a build stops at what is wrong")]
use std::env;
use std::fmt::Write as _;
use std::fs;
use std::path::PathBuf;

fn main() {
    println!("cargo::rerun-if-env-changed=SAMPLE_HOME");
    let own = PathBuf::from(env::var_os("CARGO_MANIFEST_DIR").unwrap()).join("recorded");
    let chosen = env::var_os("SAMPLE_HOME").filter(|folder| !folder.is_empty());
    let folder = chosen.map_or(own, PathBuf::from).canonicalize().unwrap();
    println!("cargo::rerun-if-changed={}", folder.display());

    let files = fs::read_dir(&folder)
        .unwrap()
        .map(|file| file.unwrap().path());
    let mut designs: Vec<_> = files
        .filter(|path| path.extension().is_some_and(|kind| kind == "rc"))
        .collect();
    designs.sort();
    let mut code = format!(
        "const RECORDED: &str = include_str!({:?});\nconst DESIGNS: &[(&str, &[u8])] = &[\n",
        folder.join("sample.json")
    );
    for path in designs {
        let name = path.file_stem().unwrap();
        writeln!(code, "    ({name:?}, include_bytes!({path:?})),").unwrap();
    }
    code.push_str("];\n");
    fs::write(
        PathBuf::from(env::var_os("OUT_DIR").unwrap()).join("home.rs"),
        code,
    )
    .unwrap();
}
