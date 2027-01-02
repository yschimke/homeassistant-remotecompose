//! A home against the panel's memory, as the firmware shares it out: the real client and the
//! made-up home, on an allocator that counts what the chip would have left.
//!
//! With `SAMPLE_HOME` set, the last test takes that recording: what an image with it would do.
#![allow(
    clippy::arithmetic_side_effects,
    clippy::panic,
    clippy::unwrap_used,
    unsafe_code
)]
use std::alloc::{GlobalAlloc, Layout, System};
use std::cell::Cell;
use std::fmt::Write as _;

use terrazzo_wall_client::{Config, Step, WallClient};
use terrazzo_wall_memory::{Asker, Internal, RESERVE};
use terrazzo_wall_sample::{Answer, Sample};

/// The internal memory in the firmware's heap.
const HEAP: usize = 136 * 1024;
/// What was in use of it on a panel that had just joined, with next to nothing of a home in it.
const RADIO: usize = 65 * 1024;

thread_local! {
    static ASKER: Cell<Option<Asker>> = const { Cell::new(None) };
    static NOW: Cell<Internal> = const { Cell::new(Internal { free: HEAP, is_radio_up: false }) };
    static LEAST: Cell<usize> = const { Cell::new(HEAP) };
}

struct Counting;

#[global_allocator]
static COUNTING: Counting = Counting;

/// Room before each piece to note whether it is internal.
fn with_note(layout: Layout) -> (Layout, usize) {
    let note = layout.align().max(16);
    let whole = Layout::from_size_align(layout.size() + note, note).unwrap();
    (whole, note)
}

// SAFETY: the system's, with a note before each piece.
unsafe impl GlobalAlloc for Counting {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        let size = layout.size();
        let is_internal = ASKER.get().is_some_and(|asker| {
            let now = NOW.get();
            // What the chip's heap rounds up to, and no less than on the chip: its words are half
            // as long.
            !now.is_for_psram(asker, size) && now.free >= size
        });
        if is_internal {
            let mut now = NOW.get();
            now.free -= size;
            NOW.set(now);
            LEAST.set(LEAST.get().min(now.free));
        }
        let (whole, note) = with_note(layout);
        // SAFETY: the size isn't zero.
        let place = unsafe { System.alloc(whole) };
        if place.is_null() {
            return place;
        }
        // SAFETY: there is room for the note before the piece.
        unsafe {
            place.write(is_internal.into());
            place.add(note)
        }
    }

    unsafe fn dealloc(&self, place: *mut u8, layout: Layout) {
        let (whole, note) = with_note(layout);
        // SAFETY: it came from `alloc`, which wrote the note.
        unsafe {
            let place = place.sub(note);
            if place.read() != 0 {
                let mut now = NOW.get();
                now.free += layout.size();
                NOW.set(now);
            }
            System.dealloc(place, whole);
        }
    }
}

fn asking<T>(asker: Asker, work: impl FnOnce() -> T) -> T {
    let before = ASKER.replace(Some(asker));
    let done = work();
    ASKER.set(before);
    done
}

/// Goes through every view of a home, and returns the least that was ever free, and how many
/// designs there were. As on the panel, the home is there before the radio starts.
fn least_free(
    home: impl FnOnce() -> Sample,
    on_first_core: Asker,
    on_second: Asker,
) -> (usize, usize) {
    NOW.set(Internal {
        free: HEAP,
        is_radio_up: false,
    });
    LEAST.set(HEAP);
    let mut home = asking(on_first_core, home);
    let mut now = NOW.get();
    now.free = now.free.saturating_sub(RADIO);
    now.is_radio_up = true;
    NOW.set(now);
    LEAST.set(LEAST.get().min(now.free));

    let mut client = asking(on_second, || WallClient::new(Config::default()));
    let mut shown = Vec::new();
    let (mut ms, mut views) = (0, 0);
    loop {
        match asking(on_second, || client.step()) {
            Step::Request(request) => match asking(on_first_core, || home.answer(ms, &request)) {
                Answer::Now(status, body) => {
                    asking(on_second, || client.handle(&request, status, &body));
                }
                Answer::At { ms: at } => {
                    // Nothing more comes for this view.
                    ms = at;
                    views += 1;
                    let count = client.place().1.len();
                    if views >= count || !client.switch_view(views) {
                        break;
                    }
                }
            },
            Step::WaitMs(wait) => ms += u64::from(wait),
        }
        while let Some(event) = asking(on_second, || client.event()) {
            if let terrazzo_wall_client::Event::Show { design, .. } = event {
                // The player's own copy.
                let own = asking(Asker::Drawing, || {
                    client.design(&design).map(<[u8]>::to_vec)
                });
                shown.extend(own);
            }
        }
    }
    let count = shown.len();
    (LEAST.get(), count)
}

/// Sixteen views with a hundred and some values each, about 100 KB in many small pieces.
fn large_home() -> Sample {
    let mut json = String::from(
        r#"{"entities":{},"dashboards":[{"url_path":"large","title":"Large","views":["#,
    );
    for view in 0..16 {
        let comma = if view > 0 { "," } else { "" };
        write!(
            json,
            r#"{comma}{{"title":"View {view}","path":"v{view}","screens":[{{"id":"v{view}.p0-9","slots":[],"changes":{{}},"designs":[{{"when":{{}},"sha":"{view:064x}"}}],"fixed":{{"#
        )
        .unwrap();
        for value in 0..130 {
            let comma = if value > 0 { "," } else { "" };
            write!(json, r#"{comma}"sensor.s{value}.state":"value {value}""#).unwrap();
        }
        json.push_str("}}]}");
    }
    json.push_str("]}]}");
    Sample::recorded(&json, DESIGNS)
}

static DESIGN: [u8; 20_000] = [0; 20_000];
/// All sixteen, by how their names start.
const DESIGNS: &[(&str, &[u8])] = &[("000000000000000", &DESIGN)];

#[test]
fn a_large_home_leaves_the_radio_what_it_needs() {
    let (least, designs) = least_free(large_home, Asker::Home, Asker::Home);
    assert!(least >= RESERVE, "{least} bytes left");
    assert_eq!(designs, 16);
}

#[test]
fn it_would_not_if_it_were_taken_for_the_radio() {
    let (least, _) = least_free(large_home, Asker::System, Asker::Home);
    assert!(least < RESERVE, "{least} bytes left");
}

#[test]
fn the_home_in_this_build_leaves_the_radio_what_it_needs() {
    let (least, designs) = least_free(Sample::new, Asker::Home, Asker::Home);
    println!("{designs} designs, and {least} bytes of internal memory left at the least");
    assert!(least >= RESERVE, "{least} bytes left");
    assert!(designs > 0);
}

/// The tables of a page on the screen are the largest pieces that drawing keeps. It may have them in
/// any order, and as many as it likes.
#[test]
fn drawing_leaves_the_radio_what_it_needs_and_half_of_it_spare() {
    /// What the radio and the answers it brings took of the reserve on a panel, 32 s after a start.
    const BUSIEST: usize = 18 * 1024;
    let mut now = Internal {
        free: HEAP - RADIO,
        is_radio_up: true,
    };
    for size in [20_176, 12_840, 9_856, 4_096, 3_152, 1_792, 1_488, 560, 64]
        .into_iter()
        .cycle()
        .take(900)
    {
        if !now.is_for_psram(Asker::Drawing, size) {
            now.free -= size;
        }
    }
    assert!(now.free >= RESERVE, "{} bytes left", now.free);
    assert!(now.free - BUSIEST >= RESERVE / 2);
}

#[test]
fn nothing_digs_into_the_reserve_when_psram_is_full() {
    let starting = Internal {
        free: HEAP,
        is_radio_up: false,
    };
    let up = Internal {
        free: RESERVE + 100,
        is_radio_up: true,
    };
    for asker in [Asker::Home, Asker::Drawing] {
        assert!(starting.is_for_psram(asker, 1) && !starting.may_help_out(asker, 1));
        assert!(up.may_help_out(asker, 99) && !up.may_help_out(asker, 100));
        assert!(up.is_for_psram(asker, 100));
    }
    assert!(!up.is_for_psram(Asker::Drawing, 99));
    assert!(up.may_help_out(Asker::System, HEAP));
}
