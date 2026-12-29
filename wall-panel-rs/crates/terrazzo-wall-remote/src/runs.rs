//! A frame of RGB565 pixels with its runs packed: a panel's screen is mostly plain.
//!
//! After [`header`] come packs, each with a little-endian `u16`. Its lowest 15 bits are a count of
//! pixels. With the highest bit set, one pixel follows, which goes on for that many. Without it, that
//! many follow.

/// What starts the file, before the width and the height.
const MAGIC: [u8; 4] = *b"RUNS";
const RUN: u16 = 1 << 15;
/// A shorter run takes no less than its pixels.
const SHORTEST: usize = 3;

/// What comes before the packs.
pub fn header(width: u16, height: u16) -> [u8; 8] {
    let ([a, b, c, d], [e, f], [g, h]) = (MAGIC, width.to_le_bytes(), height.to_le_bytes());
    [a, b, c, d, e, f, g, h]
}

/// Packs `pixels`, a few bytes at a time.
pub fn pack(pixels: &[u16], mut put: impl FnMut(&[u8])) {
    let mut plain = pixels;
    let mut count: usize = 0;
    let mut rest = pixels;
    while let Some((&first, _)) = rest.split_first() {
        let run = rest.iter().take_while(|&&pixel| pixel == first).count();
        rest = rest.get(run..).unwrap_or_default();
        if run < SHORTEST {
            count = count.saturating_add(run);
            continue;
        }
        put_plain(plain.get(..count).unwrap_or_default(), &mut put);
        let mut left = run;
        while left > 0 {
            let some = left.min(usize::from(RUN - 1));
            put(&(some as u16 | RUN).to_le_bytes());
            put(&first.to_le_bytes());
            left = left.saturating_sub(some);
        }
        (plain, count) = (rest, 0);
    }
    put_plain(plain, &mut put);
}

fn put_plain(pixels: &[u16], put: &mut impl FnMut(&[u8])) {
    for some in pixels.chunks(usize::from(RUN - 1)) {
        put(&(some.len() as u16).to_le_bytes());
        some.iter().for_each(|pixel| put(&pixel.to_le_bytes()));
    }
}
