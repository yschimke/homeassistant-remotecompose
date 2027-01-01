//! What the watcher sees is what was on the glass. `read` here is what
//! `custom_components/terrazzo/wall_frames.py` does with a body.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::indexing_slicing,
    clippy::unwrap_used
)]
use terrazzo_wall_frames::{Finger, Sender};

const WIDTH: u16 = 8;
const HEIGHT: usize = 5;

fn screen() -> Vec<u16> {
    (0..WIDTH * HEIGHT as u16)
        .map(|i| if i % 11 < 6 { 7 } else { i })
        .collect()
}

#[derive(Default)]
struct Watcher {
    pixels: Vec<u16>,
    number: u32,
    finger: Option<Finger>,
}

impl Watcher {
    /// The rows that came.
    fn read(&mut self, body: &[u8]) -> Result<Vec<u16>, &'static str> {
        let short = |at: usize| u16::from_le_bytes([body[at], body[at + 1]]);
        let long = |at: usize| u32::from(short(at)) | u32::from(short(at + 2)) << 16;
        assert_eq!(&body[..4], b"ROWS");
        let (width, height) = (usize::from(short(4)), usize::from(short(6)));
        if long(12) == 0 {
            self.pixels = vec![0; width * height];
        } else if long(12) != self.number {
            return Err("another base");
        }
        self.number = long(8);
        self.finger = (short(16) != u16::MAX).then(|| (short(16), short(18)));
        let spans = usize::from(short(20));
        let runs = miniz_oxide::inflate::decompress_to_vec_zlib(&body[22 + spans * 4..]).unwrap();
        let mut runs = runs
            .as_chunks::<2>()
            .0
            .iter()
            .map(|b| u16::from_le_bytes(*b));
        let mut pixels = Vec::new();
        while let Some(head) = runs.next() {
            let count = usize::from(head & 0x7fff);
            if head & 0x8000 == 0 {
                pixels.extend(runs.by_ref().take(count));
            } else {
                pixels.extend(std::iter::repeat_n(runs.next().unwrap(), count));
            }
        }
        let mut pixels = pixels.chunks(width);
        let mut rows = Vec::new();
        for span in 0..spans {
            let (first, count) = (short(22 + span * 4), short(24 + span * 4));
            for row in first..first + count {
                let at = usize::from(row) * width;
                self.pixels[at..at + width].copy_from_slice(pixels.next().unwrap());
                rows.push(row);
            }
        }
        assert!(pixels.next().is_none());
        Ok(rows)
    }
}

#[test]
fn the_first_frame_is_whole_and_the_next_has_only_what_changed() {
    let (mut sender, mut watcher) = (Sender::default(), Watcher::default());
    let mut glass = screen();
    let frame = sender.take(&glass, WIDTH, None).unwrap();
    assert_eq!(watcher.read(&frame.body()), Ok(vec![0, 1, 2, 3, 4]));
    sender.sent(true);
    assert_eq!(sender.take(&glass, WIDTH, None), None);

    glass[3] = 99;
    glass[usize::from(WIDTH) * 3] = 98;
    glass[usize::from(WIDTH) * 4] = 97;
    let frame = sender.take(&glass, WIDTH, None).unwrap();
    assert_eq!(watcher.read(&frame.body()), Ok(vec![0, 3, 4]));
    assert_eq!(watcher.pixels, glass);
}

#[test]
fn one_frame_at_a_time_and_what_changed_meanwhile_is_in_the_next() {
    let (mut sender, mut watcher) = (Sender::default(), Watcher::default());
    let mut glass = screen();
    watcher
        .read(&sender.take(&glass, WIDTH, None).unwrap().body())
        .unwrap();
    glass[0] = 1;
    assert_eq!(sender.take(&glass, WIDTH, None), None);
    sender.sent(true);
    let frame = sender.take(&glass, WIDTH, None).unwrap();
    watcher.read(&frame.body()).unwrap();
    assert_eq!(watcher.pixels, glass);
}

#[test]
fn a_lost_frame_is_followed_by_a_whole_one() {
    let (mut sender, mut watcher) = (Sender::default(), Watcher::default());
    let mut glass = screen();
    watcher
        .read(&sender.take(&glass, WIDTH, None).unwrap().body())
        .unwrap();
    sender.sent(true);
    glass[0] = 1;
    drop(sender.take(&glass, WIDTH, None).unwrap());
    sender.sent(false);
    let frame = sender.take(&glass, WIDTH, None).unwrap();
    assert_eq!(watcher.read(&frame.body()), Ok(vec![0, 1, 2, 3, 4]));
    assert_eq!(watcher.pixels, glass);
}

#[test]
fn a_finger_moves_on_a_screen_that_stays_the_same() {
    let (mut sender, mut watcher) = (Sender::default(), Watcher::default());
    let glass = screen();
    for finger in [None, Some((3, 4)), Some((5, 4)), None] {
        let frame = sender.take(&glass, WIDTH, finger).unwrap();
        watcher.read(&frame.body()).unwrap();
        assert_eq!(watcher.finger, finger);
        sender.sent(true);
        assert_eq!(sender.take(&glass, WIDTH, finger), None);
    }
    assert_eq!(watcher.pixels, glass);
}

#[test]
fn a_run_longer_than_a_count_is_cut() {
    let (mut sender, mut watcher) = (Sender::default(), Watcher::default());
    let glass = vec![5; 800 * 480];
    let mut rows = Vec::new();
    while let Some(frame) = sender.take(&glass, 800, None) {
        let body = frame.body();
        assert!(body.len() < 200, "{}", body.len());
        rows.push(watcher.read(&body).unwrap().len());
        sender.sent(true);
    }
    assert_eq!(rows, [96; 5], "a few rows at a time");
    assert_eq!(watcher.pixels, glass);
}

#[test]
fn rows_without_runs_take_more_than_one_block() {
    let (mut sender, mut watcher) = (Sender::default(), Watcher::default());
    let glass: Vec<u16> = (0..800 * 96_u32)
        .map(|i| (i.wrapping_mul(40503) >> 4) as u16)
        .collect();
    let body = sender.take(&glass, 800, None).unwrap().body();
    assert!(body.len() > 2 * usize::from(u16::MAX), "{}", body.len());
    watcher.read(&body).unwrap();
    assert_eq!(watcher.pixels, glass);
}
