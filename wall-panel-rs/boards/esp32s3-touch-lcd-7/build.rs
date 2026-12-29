//! Links the firmware with its log strings and the chip's memory layout, in that order.
fn main() {
    for script in ["defmt.x", "linkall.x"] {
        println!("cargo:rustc-link-arg-bins=-T{script}");
    }
}
