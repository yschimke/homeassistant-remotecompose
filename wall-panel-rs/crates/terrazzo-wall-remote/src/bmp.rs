//! A frame of RGB565 pixels as a BMP file, which can be sent row by row as it is in memory.

/// What comes before the pixels.
pub const HEADER_BYTES: usize = 66;

/// The file's length, or `None` if it can't be that large.
pub fn length(width: u16, height: u16) -> Option<u32> {
    let row = u32::from(width).checked_mul(2)?.next_multiple_of(4);
    row.checked_mul(height.into())?
        .checked_add(HEADER_BYTES as u32)
}

/// The header of a file of rows from the top down, little-endian. Each row takes a multiple of four
/// bytes, so `width` should be even.
pub fn header(width: u16, height: u16) -> [u8; HEADER_BYTES] {
    let length = length(width, height).unwrap_or(u32::MAX);
    let pixels = length.saturating_sub(HEADER_BYTES as u32);
    let mut header = [0; HEADER_BYTES];
    let fields: [(usize, &[u8]); 13] = [
        (0, b"BM"),
        (2, &length.to_le_bytes()),
        (10, &(HEADER_BYTES as u32).to_le_bytes()),
        // BITMAPINFOHEADER. A negative height starts at the top.
        (14, &40_u32.to_le_bytes()),
        (18, &i32::from(width).to_le_bytes()),
        (22, &i32::from(height).saturating_neg().to_le_bytes()),
        (26, &1_u16.to_le_bytes()),
        (28, &16_u16.to_le_bytes()),
        // BI_BITFIELDS: the masks of red, green and blue follow.
        (30, &3_u32.to_le_bytes()),
        (34, &pixels.to_le_bytes()),
        (54, &0xF800_u32.to_le_bytes()),
        (58, &0x07E0_u32.to_le_bytes()),
        (62, &0x001F_u32.to_le_bytes()),
    ];
    for (at, bytes) in fields {
        for (to, from) in header.iter_mut().skip(at).zip(bytes) {
            *to = *from;
        }
    }
    header
}
