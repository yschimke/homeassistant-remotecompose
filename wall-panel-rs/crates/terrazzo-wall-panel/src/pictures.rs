//! The pictures of the document on screen: a camera's, which Home Assistant sends as a JPEG, and
//! those a design has inside it as a PNG or JPEG. Each is decoded once, into the screen's own
//! colors, and goes when its document does.
use alloc::boxed::Box;
use alloc::format;
use alloc::string::String;
use alloc::vec::Vec;

use embedded_graphics::geometry::Size;
use rc_player::{LiveDocument, PanelColor, Picture, PictureRequest, PictureSource};
use terrazzo_wall_client::WallClient;
use zune_jpeg::JpegDecoder;
use zune_jpeg::zune_core::bytestream::ZCursor;
use zune_jpeg::zune_core::colorspace::ColorSpace;
use zune_jpeg::zune_core::options::DecoderOptions;

use crate::png::{self, Fault, Png};

/// The most pixels a picture may have: over twice the 7" screen's. One takes some bytes for each
/// while it's decoded, and a decoder can't say what it does without them.
const MOST: usize = 1024 * 1024;
/// How large the parts are that a JPEG's decoder asks for, a pixel. A progressive one takes this
/// much, and others next to nothing.
const JPEG_WORK: usize = 6;
/// What a PNG takes for each pixel while it is decoded, and besides: what is unpacked last, and how.
const PNG_WORK: usize = 64 * 1024;
/// For how long one is decoded before the host can look after the rest again, such as a finger. A JPEG is
/// decoded in one go.
pub(crate) const STEP_MS: u64 = 50;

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
///
/// Those inside a design are parts of one drawing: one may be there to cover another. So the
/// document gets them all at once, when the last of them is decoded, and none is seen without the
/// rest.
pub(crate) struct Pictures<C> {
    /// Each by the player's number for it, with the client's for what came. One inside the design
    /// has 0, which the client doesn't use.
    done: Vec<(usize, u32)>,
    /// Those inside the design that wait for the rest of them.
    waiting: Vec<(usize, Picture<C>)>,
    /// One that is decoded in part.
    reading: Option<Reading<C>>,
    /// One that can't be shown, and why, for the log.
    pub(crate) problem: Option<String>,
    /// The last one that can be.
    pub(crate) decoded: Option<DecodedPicture>,
}

struct Reading<C> {
    id: usize,
    /// A camera's next picture may come before this one is done, and has nothing of it.
    version: u32,
    png: Box<Png<C>>,
    /// What it has taken so far.
    ms: u64,
}

/// What came of looking for a picture to decode.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Step {
    /// The document has all there are.
    Nothing,
    /// There may be more to do.
    Some,
    /// The document has one more than before, or all of those inside it.
    Shown,
}

/// Those inside a design, by the player's number for each.
pub(crate) type Inside<C> = Vec<(usize, Picture<C>)>;

impl<C> Default for Pictures<C> {
    fn default() -> Self {
        Self {
            done: Vec::new(),
            waiting: Vec::new(),
            reading: None,
            problem: None,
            decoded: None,
        }
    }
}

impl<C: PanelColor> Pictures<C> {
    /// Decodes one that the document doesn't have yet, or a part of it that takes about `step_ms`. A
    /// client is asked for a camera's, if the last frame had room for it.
    ///
    /// It can take a while, so draw the frame before it first.
    pub(crate) fn add_one(
        &mut self,
        live: &mut LiveDocument<C>,
        client: Option<&mut WallClient>,
        now_ms: fn() -> u64,
        step_ms: u64,
    ) -> Step {
        let Some(next) = self.next(live, client, now_ms, step_ms) else {
            return Step::Nothing;
        };
        let Next { id, version, .. } = next;
        let (ms, picture) = match next.came {
            Came::Part(reading) => {
                self.reading = Some(reading);
                return Step::Some;
            }
            Came::All(ms, picture) => (ms, picture),
        };
        match self.done.iter_mut().find(|(i, _)| *i == id) {
            Some((_, had)) => *had = version,
            None => self.done.push((id, version)),
        }
        let mut step = Step::Some;
        let shown = picture.and_then(|picture| {
            let size = picture.size;
            if next.declared.is_some_and(|declared| declared != size) {
                return Err(WRONG_SIZE);
            }
            if next.declared.is_some() {
                self.waiting.push((id, picture));
            } else {
                live.set_picture(id, Some(picture))
                    .map_err(|_| WRONG_SIZE)?;
                step = Step::Shown;
            }
            Ok(DecodedPicture { id, size, ms })
        });
        match shown {
            Ok(decoded) => self.decoded = Some(decoded),
            // The one before stays.
            Err(why) => self.say(id, why),
        }
        // One that can't be shown doesn't keep the others waiting.
        if !self.is_one_left(live) {
            for (id, picture) in core::mem::take(&mut self.waiting) {
                step = Step::Shown;
                if live.set_picture(id, Some(picture)).is_err() {
                    self.say(id, WRONG_SIZE);
                }
            }
        }
        step
    }

    /// How much memory decoding the next one inside the design takes, at most. 0 if there is none.
    pub(crate) fn room_for_next(&self, live: &LiveDocument<C>) -> usize {
        if self.reading.is_some() {
            return 0;
        }
        let next = live.pictures().find_map(|request| match request.source {
            PictureSource::Encoded(bytes) if !self.has(request.id) => Some((bytes, request.size?)),
            _ => None,
        });
        next.map_or(0, |(bytes, size)| {
            let count = (size.width as usize).saturating_mul(size.height as usize);
            let work = if is_jpeg(bytes) {
                count.saturating_mul(JPEG_WORK.saturating_add(3))
            } else {
                count.div_ceil(8).saturating_add(PNG_WORK)
            };
            count.saturating_mul(size_of::<C>()).saturating_add(work)
        })
    }

    /// Takes those inside the design out of the document that goes, if all of them were there.
    pub(crate) fn take(&mut self, live: &mut LiveDocument<C>) -> Inside<C> {
        if self.is_one_left(live) {
            return Vec::new();
        }
        let mut ids = Vec::new();
        ids.extend(live.pictures().filter(is_inside).map(|request| request.id));
        ids.into_iter()
            .filter_map(|id| Some((id, live.set_picture(id, None).ok()??)))
            .collect()
    }

    /// Gives them to a document with the same design.
    pub(crate) fn give(&mut self, live: &mut LiveDocument<C>, inside: Inside<C>) {
        for (id, picture) in inside {
            if live.set_picture(id, Some(picture)).is_ok() {
                self.done.push((id, 0));
            }
        }
    }

    fn has(&self, id: usize) -> bool {
        self.done.iter().any(|(done, _)| *done == id)
    }

    fn say(&mut self, id: usize, why: &str) {
        self.problem = Some(format!("the design's picture {id} {why}"));
    }

    /// Whether one inside the design is still to be decoded.
    fn is_one_left(&self, live: &LiveDocument<C>) -> bool {
        live.pictures()
            .any(|request| is_inside(&request) && !self.has(request.id))
    }

    fn next(
        &mut self,
        live: &LiveDocument<C>,
        mut client: Option<&mut WallClient>,
        now_ms: fn() -> u64,
        step_ms: u64,
    ) -> Option<Next<C>> {
        // A camera's first: looking for one has it fetched, which takes as long as some of the
        // others do.
        let cameras = live.pictures().filter(|request| !is_inside(request));
        let mut all = cameras.chain(live.pictures().filter(is_inside));
        all.find_map(|request| {
            let id = request.id;
            let mut declared = None;
            let (version, bytes) = match (request.source, request.size) {
                (PictureSource::Encoded(bytes), size) => {
                    declared = size;
                    (0, bytes)
                }
                (PictureSource::Url(url), Some(size)) => {
                    let url = core::str::from_utf8(url).ok()?;
                    let client = client.as_deref_mut()?;
                    client.picture(url, size.width, size.height)?
                }
                (PictureSource::Url(_), None) => return None,
            };
            if self.done.contains(&(id, version)) {
                return None;
            }
            Some(Next {
                id,
                version,
                declared,
                came: self.decode((id, version), bytes, now_ms, step_ms),
            })
        })
    }

    /// Goes on with this one, or begins.
    fn decode(
        &mut self,
        which: (usize, u32),
        bytes: &[u8],
        now_ms: fn() -> u64,
        step_ms: u64,
    ) -> Came<C> {
        let began = now_ms();
        if is_jpeg(bytes) {
            let picture = decode_jpeg(bytes);
            return Came::All(now_ms().saturating_sub(began), picture);
        }
        let had = self.reading.take();
        let had = had.filter(|had| (had.id, had.version) == which);
        let reading = had.map_or_else(|| Reading::new(which, bytes), Ok);
        let mut reading = match reading {
            Ok(reading) => reading,
            Err(why) => return Came::All(0, Err(why)),
        };
        let is_enough = || now_ms().saturating_sub(began) >= step_ms;
        let is_all = reading.png.read(bytes, is_enough);
        let ms = reading.ms.saturating_add(now_ms().saturating_sub(began));
        reading.ms = ms;
        match is_all {
            Ok(false) => Came::Part(reading),
            Ok(true) => Came::All(ms, reading.done()),
            Err(fault) => Came::All(ms, Err(why(fault))),
        }
    }
}

impl<C: PanelColor> Reading<C> {
    fn new((id, version): (usize, u32), bytes: &[u8]) -> Result<Self, &'static str> {
        let (width, height) = png::size(bytes).ok_or(NOT_PNG)?;
        area(width, height)?;
        let png = Box::new(Png::new(bytes).map_err(why)?);
        Ok(Self {
            id,
            version,
            png,
            ms: 0,
        })
    }

    fn done(self) -> Decoded<C> {
        let (width, height) = (self.png.width, self.png.height);
        let count = area(width, height)?;
        let (pixels, mask) = self.png.done();
        finish(width, height, count, pixels, mask).ok_or(NOT_PNG)
    }
}

/// What came of looking at one.
struct Next<C> {
    id: usize,
    version: u32,
    /// The size the design says, for one inside it.
    declared: Option<Size>,
    came: Came<C>,
}

enum Came<C> {
    Part(Reading<C>),
    /// With how long it took.
    All(u64, Decoded<C>),
}

/// One of the reasons below, if there is no picture.
type Decoded<C> = Result<Picture<C>, &'static str>;

fn is_inside(request: &PictureRequest<'_>) -> bool {
    matches!(request.source, PictureSource::Encoded(_))
}

fn is_jpeg(bytes: &[u8]) -> bool {
    bytes.starts_with(&[0xFF, 0xD8])
}

const NOT_JPEG: &str = "isn't a JPEG that can be read";
const NOT_PNG: &str = "isn't a PNG that can be read";
const WRONG_SIZE: &str = "isn't the size that the design says";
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

fn why(fault: Fault) -> &'static str {
    match fault {
        Fault::Damaged => NOT_PNG,
        Fault::NoMemory => NO_MEMORY,
    }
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
