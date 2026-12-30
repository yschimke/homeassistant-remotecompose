//! Draws each fixture with its values, as the board would: `render <directory>`.
#![allow(
    clippy::panic,
    clippy::unwrap_used,
    reason = "a tool for a developer, who can read the panic"
)]
#[path = "../tests/common/mod.rs"]
mod common;

use std::fs::File;
use std::path::PathBuf;

use common::{FIXTURES, Screen, design, draw, panel, values};
use embedded_graphics::geometry::Size;
use embedded_graphics::pixelcolor::{Rgb888, RgbColor};

fn main() {
    let Some(directory) = std::env::args_os().nth(1).map(PathBuf::from) else {
        panic!("usage: render <directory>");
    };
    std::fs::create_dir_all(&directory).unwrap();
    for (name, width, height) in FIXTURES {
        let card = (&design(name)[..], &values(name)[..]);
        let mut panel = panel(Size::new(width, height), &[card]);
        let mut screen = Screen::new(width, height);
        draw(&mut panel, &mut screen, 0);
        let bytes: Vec<u8> = screen
            .pixels
            .iter()
            .map(|&pixel| Rgb888::from(pixel))
            .flat_map(|pixel| [pixel.r(), pixel.g(), pixel.b()])
            .collect();
        let path = directory.join(name).with_extension("png");
        let mut png = png::Encoder::new(File::create(&path).unwrap(), width, height);
        png.set_color(png::ColorType::Rgb);
        png.write_header()
            .unwrap()
            .write_image_data(&bytes)
            .unwrap();
        println!("{} {}", path.display(), panel.status());
    }
}
