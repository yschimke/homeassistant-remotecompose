//! The pictures of the document on screen: a camera's, which Home Assistant sends as a JPEG, and
//! those a design has inside it as a PNG or JPEG. Each is decoded once, into the screen's own
//! colors, and goes when its document does.
use alloc::format;
use alloc::string::String;
use alloc::vec::Vec;

use embedded_graphics::geometry::Size;
use rc_player::{LiveDocument, PanelColor, Picture, PictureSource};
use terrazzo_wall_client::WallClient;
use zune_jpeg::JpegDecoder;
use zune_jpeg::zune_core::bytestream::ZCursor;
use zune_jpeg::zune_core::colorspace::ColorSpace;
use zune_jpeg::zune_core::options::DecoderOptions;

/// The most pixels a picture may have: over twice the 7" screen's. One takes some bytes for each
/// while it's decoded, and a decoder can't say what it does without them.
const MOST: usize = 1024 * 1024;
/// How large the parts are that a JPEG's decoder asks for, a pixel. A progressive one takes this
/// much, and others next to nothing.
const JPEG_WORK: usize = 6;

/// A picture that was decoded, for the log.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct DecodedPicture {
    /// The player's number for it.
    pub id: usize,
    /// In pixels.
    pub size: Size,
    /// How long that took. 0 without a [clock](crate::WallPanel::set_clock).
    pub ms: u64,
}

/// Which pictures the document has, or can't have.
#[derive(Default)]
pub(crate) struct Pictures {
    /// Each by the player's number for it, with the client's for what came. One inside the design
    /// has 0, which the client doesn't use.
    done: Vec<(usize, u32)>,
    /// One that can't be shown, and why, for the log.
    pub(crate) problem: Option<String>,
    /// The last one that can be.
    pub(crate) decoded: Option<DecodedPicture>,
}

impl Pictures {
    /// Decodes one that the document doesn't have yet. False if there is none. The client is asked
    /// for those the last frame had room for.
    ///
    /// It can take a while, so draw the frame before it first.
    pub(crate) fn add_one<C: PanelColor>(
        &mut self,
        live: &mut LiveDocument<C>,
        client: &mut WallClient,
        now_ms: fn() -> u64,
    ) -> bool {
        let began = now_ms();
        let Some((id, version, picture)) = self.next(live, client) else {
            return false;
        };
        match self.done.iter_mut().find(|(i, _)| *i == id) {
            Some((_, had)) => *had = version,
            None => self.done.push((id, version)),
        }
        let ms = now_ms().saturating_sub(began);
        let shown = picture.and_then(|picture| {
            let size = picture.size;
            live.set_picture(id, Some(picture))
                .map_err(|_| "isn't the size that the design says")?;
            Ok(DecodedPicture { id, size, ms })
        });
        match shown {
            Ok(decoded) => self.decoded = Some(decoded),
            // The one before stays.
            Err(why) => self.problem = Some(format!("the design's picture {id} {why}")),
        }
        true
    }

    fn next<C: PanelColor>(
        &self,
        live: &LiveDocument<C>,
        client: &mut WallClient,
    ) -> Option<(usize, u32, Decoded<C>)> {
        live.pictures().find_map(|request| {
            let (version, bytes) = match (request.source, request.size) {
                (PictureSource::Encoded(bytes), _) => (0, bytes),
                (PictureSource::Url(url), Some(size)) => {
                    let url = core::str::from_utf8(url).ok()?;
                    client.picture(url, size.width, size.height)?
                }
                (PictureSource::Url(_), None) => return None,
            };
            let is_done = self.done.contains(&(request.id, version));
            (!is_done).then(|| (request.id, version, decode(bytes)))
        })
    }
}

/// One of the reasons below, if there is no picture.
type Decoded<C> = Result<Picture<C>, &'static str>;

fn decode<C: PanelColor>(bytes: &[u8]) -> Decoded<C> {
    if bytes.starts_with(&[0xFF, 0xD8]) {
        decode_jpeg(bytes)
    } else {
        decode_png(bytes)
    }
}

const NOT_JPEG: &str = "isn't a JPEG that can be read";
const NOT_PNG: &str = "isn't a PNG that can be read";
const TOO_LARGE: &str = "is too large";
const NO_MEMORY: &str = "has no room in memory";

fn decode_jpeg<C: PanelColor>(bytes: &[u8]) -> Decoded<C> {
    let options = DecoderOptions::default().jpeg_set_out_colorspace(ColorSpace::RGB);
    let mut decoder = JpegDecoder::new_with_options(ZCursor::new(bytes), options);
    decoder.decode_headers().map_err(|_| NOT_JPEG)?;
    let (width, height) = decoder.dimensions().ok_or(NOT_JPEG)?;
    let count = area(width, height)?;
    let mut pixels = Vec::new();
    pixels.try_reserve_exact(count).map_err(|_| NO_MEMORY)?;
    let mut rgb = room(decoder.output_buffer_size().ok_or(NOT_JPEG)?)?;
    // The decoder stops the panel where there is no memory for its own parts. So look first.
    drop(room(count.saturating_mul(JPEG_WORK))?);
    decoder.decode_into(&mut rgb).map_err(|_| NOT_JPEG)?;
    pixels.extend(rgb.chunks_exact(3).filter_map(|rgb| match *rgb {
        [r, g, b] => Some(C::from_rgb8(r, g, b)),
        _ => None,
    }));
    finish(width, height, count, pixels, Vec::new()).ok_or(NOT_JPEG)
}

fn decode_png<C: PanelColor>(bytes: &[u8]) -> Decoded<C> {
    let header = minipng::decode_png_header(bytes).map_err(|_| NOT_PNG)?;
    let (width, height) = (header.width() as usize, header.height() as usize);
    let count = area(width, height)?;
    let (mut pixels, mut mask) = (Vec::new(), room(count.div_ceil(8))?);
    pixels.try_reserve_exact(count).map_err(|_| NO_MEMORY)?;
    let mut rgba = room(header.required_bytes_rgba8bpc())?;
    let mut image = minipng::decode_png(bytes, &mut rgba).map_err(|_| NOT_PNG)?;
    image.convert_to_rgba8bpc().map_err(|_| NOT_PNG)?;
    let mut is_opaque = true;
    for (i, rgba) in image.pixels().chunks_exact(4).enumerate() {
        let &[r, g, b, a] = rgba else { break };
        pixels.push(C::from_rgb8(r, g, b));
        // The screen has no half transparent pixels.
        if a < 0x80 {
            is_opaque = false;
        } else if let Some(bits) = mask.get_mut(i / 8) {
            *bits |= 1 << (i % 8);
        }
    }
    let mask = if is_opaque { Vec::new() } else { mask };
    finish(width, height, count, pixels, mask).ok_or(NOT_PNG)
}

fn area(width: usize, height: usize) -> Result<usize, &'static str> {
    let count = width.checked_mul(height).filter(|count| *count <= MOST);
    count.ok_or(TOO_LARGE)
}

fn room(bytes: usize) -> Result<Vec<u8>, &'static str> {
    let mut room = Vec::new();
    room.try_reserve_exact(bytes).map_err(|_| NO_MEMORY)?;
    room.resize(bytes, 0);
    Ok(room)
}

fn finish<C>(
    width: usize,
    height: usize,
    count: usize,
    pixels: Vec<C>,
    mask: Vec<u8>,
) -> Option<Picture<C>> {
    let size = Size::new(width.try_into().ok()?, height.try_into().ok()?);
    (count > 0 && pixels.len() == count).then_some(Picture { size, pixels, mask })
}
