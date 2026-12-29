//! Updates that come packed.
#![allow(clippy::arithmetic_side_effects, clippy::unwrap_used)]
use std::io::Write;

use flate2::Compression;
use flate2::write::ZlibEncoder;
use terrazzo_wall_slots::Fault;
use terrazzo_wall_slots::inflate::Inflate;

fn pack(bytes: &[u8]) -> Vec<u8> {
    let mut encoder = ZlibEncoder::new(Vec::new(), Compression::best());
    encoder.write_all(bytes).unwrap();
    encoder.finish().unwrap()
}

fn unpack(packed: &[u8], piece: usize) -> Result<Vec<u8>, Fault> {
    let (mut inflate, mut all) = (Inflate::new().unwrap(), Vec::new());
    for piece in packed.chunks(piece) {
        inflate.write(piece, |bytes| {
            all.extend_from_slice(bytes);
            Ok(())
        })?;
    }
    Ok(all)
}

/// Code repeats itself, both near and at the far end of the window.
fn image() -> Vec<u8> {
    let mut state = 1_u32;
    let mut noise = || {
        state = state.wrapping_mul(1_103_515_245).wrapping_add(12_345);
        (state >> 16) as u8
    };
    let block: Vec<u8> = (0..20_000).map(|_| noise()).collect();
    let mut image = Vec::new();
    for i in 0..10 {
        image.extend(&block);
        image.extend(vec![i; 1_000 * usize::from(i)]);
        image.extend((0..700).map(|_| noise()));
    }
    image
}

#[test]
fn it_comes_out_as_it_was_however_it_is_cut() {
    let image = image();
    let packed = pack(&image);
    assert!(packed.len() < image.len() / 4);
    for piece in [1, 7, 2_048, packed.len()] {
        assert!(unpack(&packed, piece).unwrap() == image, "{piece}");
    }
    assert_eq!(unpack(&pack(&[]), 3).unwrap(), []);
}

#[test]
fn damage_and_anything_after_the_end_is_refused() {
    let packed = pack(&image());
    let mut longer = packed.clone();
    longer.push(0);
    assert_eq!(unpack(&longer, 2_048), Err(Fault::WrongPacking));
    assert_eq!(unpack(&[0; 100], 2_048), Err(Fault::WrongPacking));
    let mut damaged = packed.clone();
    *damaged.last_mut().unwrap() ^= 1;
    assert_eq!(unpack(&damaged, 2_048), Err(Fault::WrongPacking));
}

#[test]
fn what_takes_the_bytes_can_refuse_them() {
    let mut inflate = Inflate::new().unwrap();
    let refused = inflate.write(&pack(&image()), |_| Err(Fault::WrongLength));
    assert_eq!(refused, Err(Fault::WrongLength));
}
