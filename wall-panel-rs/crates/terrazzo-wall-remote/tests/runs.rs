//! Frames survive packing.
#![allow(clippy::arithmetic_side_effects, clippy::unwrap_used)]
use terrazzo_wall_remote::runs::{header, pack};

fn packed(pixels: &[u16]) -> Vec<u8> {
    let mut bytes = Vec::new();
    pack(pixels, |more| bytes.extend_from_slice(more));
    bytes
}

fn unpacked(bytes: &[u8]) -> Vec<u16> {
    let mut words = bytes.as_chunks().0.iter().map(|b| u16::from_le_bytes(*b));
    let mut pixels = Vec::new();
    while let Some(head) = words.next() {
        let count = usize::from(head & 0x7FFF);
        if head & 0x8000 != 0 {
            pixels.extend(std::iter::repeat_n(words.next().unwrap(), count));
        } else {
            pixels.extend((0..count).map(|_| words.next().unwrap()));
        }
    }
    pixels
}

#[test]
fn what_is_packed_unpacks_to_the_same() {
    let noise: Vec<u16> = (0..100_000_u32)
        .map(|i| ((i * 40_503) >> 7) as u16)
        .collect();
    let mut state = 1_u32;
    let mixed: Vec<u16> = (0..20_000)
        .flat_map(|_| {
            state = state.wrapping_mul(1_103_515_245).wrapping_add(12_345);
            std::iter::repeat_n((state >> 16) as u16 & 3, (state >> 24) as usize % 9)
        })
        .collect();
    let cases = [
        vec![],
        vec![7],
        vec![1, 1],
        vec![1, 1, 1],
        vec![1, 2, 2, 2, 3, 3, 4],
        vec![0; 32_767],
        vec![0; 32_768],
        noise,
        mixed,
    ];
    for pixels in cases {
        assert_eq!(unpacked(&packed(&pixels)), pixels, "{}", pixels.len());
    }
}

#[test]
fn a_plain_frame_takes_next_to_nothing_and_no_frame_much_more() {
    assert_eq!(packed(&vec![0; 800 * 480]).len(), 12 * 4);
    let worst: Vec<u16> = (0..800 * 480_u32).map(|i| i as u16).collect();
    assert_eq!(packed(&worst).len(), 800 * 480 * 2 + 12 * 2);
}

#[test]
fn the_header_says_the_size() {
    assert_eq!(header(800, 480), *b"RUNS\x20\x03\xe0\x01");
}
