//! The first view's pages and values in flash, for the panel to show them right after a restart, and
//! the card style that was picked on it, whether its bar stays, and what Home Assistant has set.
//!
//! `terrazzo-wall-client`'s `Saver` decides when to write: half a minute after a start, and then
//! once an hour at most, if anything has changed. What the home shows is in flash unencrypted, as the
//! network's password is.
use alloc::vec::Vec;

use embassy_futures::select::{Either, Either3, select, select3};
use embassy_sync::blocking_mutex::raw::CriticalSectionRawMutex;
use embassy_sync::channel::Channel;
use embassy_sync::signal::Signal;
use embassy_time::{Duration, Instant, Timer, with_timeout};
use esp_bootloader_esp_idf::partitions::FlashStorage;
use portable_atomic::{AtomicBool, AtomicU32, Ordering::Relaxed};
use terrazzo_wall_client::{Kept as Chosen, Save, SetUp, fitting};
use terrazzo_wall_slots::Fault;
use terrazzo_wall_slots::shelf::{Kept, Shelf};

use crate::life::Life;
use crate::{fed, log, memory};

/// Between two sectors, for the radio and the drawing: both wait while one is erased.
const PAUSE: Duration = Duration::from_millis(250);
/// How long nobody has touched the screen when a sector is written: somebody may be looking.
const UNTOUCHED: Duration = Duration::from_secs(30);
/// How often to look whether that is so.
const LOOK: Duration = Duration::from_secs(1);
/// After this many crashes in a row, what was saved may be why.
const CRASHES: u32 = 2;

/// How long after something was chosen it is written: somebody may be trying one after the other.
const SETTLED: Duration = Duration::from_secs(2);

/// The style picked last, to write.
pub(crate) static STYLE: Signal<CriticalSectionRawMutex, &'static str> = Signal::new();
/// Whether the bar is to stay, to write.
pub(crate) static BAR: Signal<CriticalSectionRawMutex, bool> = Signal::new();
/// What Home Assistant has set, to write.
pub(crate) static SET_UP: Signal<CriticalSectionRawMutex, SetUp> = Signal::new();
/// What to write next.
pub(crate) static SAVES: Channel<CriticalSectionRawMutex, Save, 1> = Channel::new();
/// The last one couldn't be written.
pub(crate) static HAS_FAILED: AtomicBool = AtomicBool::new(false);

/// Until when nothing is written, in seconds since the start.
static UNTIL: AtomicU32 = AtomicU32::new(0);

/// Tells of a finger. One that stays down holds writing off until it's up.
pub(crate) fn touched(is_down: bool) {
    let until = if is_down {
        u32::MAX
    } else {
        Instant::now().saturating_add(UNTOUCHED).as_secs() as u32
    };
    UNTIL.store(until, Relaxed);
}

/// What was saved: the text, and the designs it is about.
pub(crate) struct Pages {
    pub(crate) text: Vec<u8>,
    pub(crate) designs: Vec<u8>,
}

/// Reads it. Call it before the second core starts, which would have to wait meanwhile.
pub(crate) async fn read(life: &Life) -> Option<Pages> {
    if life.start.crashes >= CRASHES {
        log!("saved pages: left out after {} crashes", life.start.crashes);
        return None;
    }
    let mut flash = life.flash.lock().await;
    let flash = flash.as_mut()?;
    let began = Instant::now();
    let pages = memory::home(|| {
        let Some(shelf) = Shelf::find(flash)? else {
            return Ok(None);
        };
        let pages = shelf.read(flash)?;
        Ok::<_, Fault>(pages.map(|(text, designs)| Pages { text, designs }))
    });
    let took = began.elapsed().as_millis();
    match &pages {
        Ok(Some(pages)) => {
            let (text, designs) = (pages.text.len(), pages.designs.len());
            log!("saved pages: read {text} and {designs} bytes in {took} ms");
        }
        Ok(None) => log!("saved pages: none"),
        Err(fault) => log!("saved pages: can't be read: {fault:?}"),
    }
    pages.ok().flatten()
}

/// What was chosen on this panel, such as its card style. What wasn't, or isn't known to this build, is
/// as the build has it. Call it when [`read`] is.
pub(crate) async fn read_choice(life: &Life) -> Chosen {
    if life.start.crashes >= CRASHES {
        log!(
            "card style and bar: the build's, after {} crashes",
            life.start.crashes
        );
        return Chosen::default();
    }
    let mut flash = life.flash.lock().await;
    let Some(flash) = flash.as_mut() else {
        return Chosen::default();
    };
    match choice(flash) {
        Ok(chosen) => {
            if let Some(style) = chosen.style {
                log!("card style: {style}, picked on the panel");
            }
            if let Some(stays) = chosen.keeps_bar {
                log!("bar: stays: {stays}, picked on the panel");
            }
            if let Some(set_up) = &chosen.set_up {
                log!("set in Home Assistant: {set_up:?}");
            }
            chosen
        }
        Err(fault) => {
            log!("card style and bar: can't be read: {fault:?}");
            Chosen::default()
        }
    }
}

fn choice(flash: &mut FlashStorage<'_>) -> Result<Chosen, Fault> {
    let bytes = match Shelf::find(flash)? {
        Some(shelf) => shelf.choice(flash)?,
        None => None,
    };
    Ok(bytes.map_or_else(Chosen::default, |bytes| Chosen::from_bytes(&bytes)))
}

/// The next thing that is chosen.
async fn chosen() -> Chosen {
    match select3(STYLE.wait(), BAR.wait(), SET_UP.wait()).await {
        Either3::First(style) => Chosen {
            style: Some(style),
            ..Chosen::default()
        },
        Either3::Second(stays) => Chosen {
            keeps_bar: Some(stays),
            ..Chosen::default()
        },
        Either3::Third(set_up) => Chosen {
            set_up: Some(set_up),
            ..Chosen::default()
        },
    }
}

/// Writes each thing that is chosen, beside what was before. It doesn't wait for the screen to be left
/// alone, as the pages do: it is one sector, and a power cut soon after shouldn't lose it.
#[embassy_executor::task]
pub(crate) async fn write_choice(life: &'static Life) {
    loop {
        let mut new = chosen().await;
        while let Ok(newer) = with_timeout(SETTLED, chosen()).await {
            new = new.with(newer);
        }
        let mut flash = life.flash.lock().await;
        let Some(flash) = flash.as_mut() else {
            continue;
        };
        match write_chosen(flash, new.clone()).await {
            Ok(true) => log!("card style and bar: wrote {new:?}"),
            Ok(false) => log!("card style and bar: no room in flash for {new:?}"),
            Err(fault) => log!("card style and bar: can't be written: {fault:?}"),
        }
    }
}

/// False if this flash has no room for it.
async fn write_chosen(flash: &mut FlashStorage<'_>, new: Chosen) -> Result<bool, Fault> {
    let Some(shelf) = Shelf::find(flash)? else {
        return Ok(false);
    };
    let text = choice(flash)?.with(new).to_text();
    if shelf.choice(flash)?.as_deref() != Some(text.as_bytes()) {
        let mut writing = shelf.write(flash, Kept::Choice, text.as_bytes(), None)?;
        while !fed::step(&mut writing, flash).await? {}
    }
    Ok(true)
}

/// Writes what comes.
#[embassy_executor::task]
pub(crate) async fn write(life: &'static Life) {
    loop {
        let save = SAVES.receive().await;
        let began = Instant::now();
        let (text, designs) = (save.text.as_bytes(), save.designs.as_deref());
        // The designs first, for the text to say which ones it is about.
        let mut written = match designs {
            Some(designs) => write_one(life, Kept::Long, designs, None).await,
            None => Ok(None),
        };
        if let Ok(about) = written {
            written = write_one(life, Kept::Short, text, about).await;
        }
        match written {
            Ok(_) => {
                let (text, designs) = (text.len(), designs.map_or(0, <[u8]>::len));
                let took = began.elapsed().as_millis();
                log!("saved pages: wrote {text} and {designs} bytes in {took} ms");
            }
            Err(fault) => {
                log!("saved pages: can't be written: {fault:?}");
                HAS_FAILED.store(true, Relaxed);
            }
        }
    }
}

/// Its number, if there is room in this flash for it.
async fn write_one(
    life: &Life,
    kept: Kept,
    bytes: &[u8],
    about: Option<u32>,
) -> Result<Option<u32>, Fault> {
    let fit: Option<Vec<u8>>;
    let mut writing = {
        let mut flash = life.flash.lock().await;
        let Some(flash) = flash.as_mut() else {
            return Ok(None);
        };
        let Some(shelf) = Shelf::find(flash)? else {
            return Ok(None);
        };
        let most = shelf.most(kept);
        // The designs that are too large may go: the other pages are still shown. Half a text is
        // nothing.
        fit = if kept == Kept::Long && bytes.len() > most {
            log!("saved pages: room for {most} of {} bytes", bytes.len());
            Some(memory::home(|| fitting(bytes, most)).unwrap_or_default())
        } else {
            None
        };
        shelf.write(flash, kept, fit.as_deref().unwrap_or(bytes), about)?
    };
    loop {
        while (Instant::now().as_secs() as u32) < UNTIL.load(Relaxed) {
            Timer::after(LOOK).await;
        }
        {
            let mut flash = life.flash.lock().await;
            let Some(flash) = flash.as_mut() else {
                return Ok(None);
            };
            if fed::step(&mut writing, flash).await? {
                return Ok(Some(writing.number()));
            }
        }
        Timer::after(PAUSE).await;
    }
}
