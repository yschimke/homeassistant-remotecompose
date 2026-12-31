//! Writes flash without the screen noticing.
//!
//! The chip has one bus for flash and PSRAM. The driver keeps both cores from it while a sector is
//! erased, which takes some 45 ms. The screen has no memory, and the picture is in PSRAM: for that
//! long it repeats a few rows all over.
//!
//! But only the flash is busy then, and PSRAM can be read. So here, the second core goes on sending
//! rows, in interrupts, and nothing else. All that runs meanwhile, on either core, has to be in
//! internal memory, with what it reads: the flash would answer with anything. ESP-IDF counts on the
//! same with `CONFIG_SPIRAM_XIP_FROM_PSRAM`.
#![expect(unsafe_code, reason = "the driver has no way to leave PSRAM on")]
use core::arch::asm;

use embassy_time::{Duration, Instant};
use esp_bootloader_esp_idf::partitions::{Error, FlashStorage};
use esp_hal::ram;
use portable_atomic::{AtomicU8, Ordering::AcqRel, Ordering::Acquire, Ordering::Release};
use terrazzo_wall_slots::shelf::{Sector, Writing};
use terrazzo_wall_slots::{Fault, SECTOR};

use crate::log;
use crate::remote::{Ask, have};

/// What the flash takes at once.
const PAGE: usize = 256;
/// How long the drawing may take to end, and then the second core to get to [`send`].
const DRAWING: Duration = Duration::from_secs(2);
const START: Duration = Duration::from_millis(20);

/// What the second core is to do.
static SENDING: AtomicU8 = AtomicU8::new(NOT);
const NOT: u8 = 0;
/// It should begin.
const ASKED: u8 = 1;
/// It does nothing else, until this is [`NOT`].
const YES: u8 = 2;

unsafe extern "C" {
    // In the chip's ROM.
    fn esp_rom_spiflash_erase_sector(sector: u32) -> i32;
    fn esp_rom_spiflash_write(at: u32, from: *const u32, bytes: u32) -> i32;
    fn Cache_Suspend_ICache() -> u32;
    fn Cache_Resume_ICache(autoload: u32);
    fn Cache_Suspend_DCache_Autoload() -> u32;
    fn Cache_Resume_DCache_Autoload(autoload: u32);
}

/// Has the next sector written. True once that was the last.
pub(crate) async fn step(
    writing: &mut Writing<'_>,
    flash: &mut FlashStorage<'_>,
) -> Result<bool, Fault> {
    // From PSRAM, the program runs on anyway.
    if cfg!(feature = "code-in-psram") || !begin().await {
        return writing.step(flash);
    }
    let result = writing.step_with(write);
    SENDING.store(NOT, Release);
    result
}

/// Whether the second core does nothing but send the picture now.
async fn begin() -> bool {
    SENDING.store(ASKED, Release);
    if have(Ask::Send, DRAWING).await.is_some() {
        let began = Instant::now();
        while SENDING.load(Acquire) == ASKED && began.elapsed() < START {
            core::hint::spin_loop();
        }
    }
    // It may begin just now, and not after this.
    let is_late = SENDING.compare_exchange(ASKED, NOT, AcqRel, Acquire);
    if is_late.is_ok() {
        log!("flash: the screen is busy, and has to wait for it");
    }
    is_late.is_err()
}

/// Sends the screen its picture until [`step`] is done, if that still waits for it. For the second
/// core, which made the panel and so gets its interrupts.
#[ram]
pub(crate) fn send() {
    let state: u32;
    // The panel's interrupts have priority 3. Others may lead to code in flash.
    // SAFETY: it only holds interrupts off, until the state is put back below.
    unsafe { asm!("rsil {0}, 2", out(reg) state) };
    let asked = SENDING.compare_exchange(ASKED, YES, AcqRel, Acquire);
    while asked.is_ok() && SENDING.load(Acquire) == YES {
        core::hint::spin_loop();
    }
    // SAFETY: as it was.
    unsafe { asm!("wsr.ps {0}", "rsync", in(reg) state) };
}

/// Erases the sector and writes it, while the second core is in [`send`].
fn write(sector: &Sector) -> Result<(), Error> {
    let done = |status| {
        if status == 0 {
            Ok(())
        } else {
            Err(Error::StorageError)
        }
    };
    done(erase(sector.at.div_euclid(SECTOR as u32)))?;
    let (pages, _) = sector.bytes.as_chunks::<PAGE>();
    for (page, at) in pages.iter().zip((sector.at..).step_by(PAGE)) {
        // As it is after erasing.
        if page.iter().any(|byte| *byte != 0xFF) {
            done(program(at, page))?;
        }
    }
    Ok(())
}

#[ram]
fn erase(sector: u32) -> i32 {
    let before = leave_flash();
    // SAFETY: nothing uses the flash, and the sector is in the partition for settings, which isn't
    // mapped.
    let status = unsafe { esp_rom_spiflash_erase_sector(sector) };
    use_flash(before);
    status
}

#[ram]
fn program(at: u32, page: &[u8; PAGE]) -> i32 {
    let before = leave_flash();
    // SAFETY: as above. The page is part of a sector, so it's aligned, and on the stack, which is in
    // internal memory.
    let status = unsafe { esp_rom_spiflash_write(at, page.as_ptr().cast(), PAGE as u32) };
    use_flash(before);
    status
}

/// The processor's state, and what the two caches did ahead.
type Before = (u32, [u32; 2]);

/// Nothing on this core gets to the flash from here on, nor does the code's cache. The data's goes on
/// for PSRAM, but no longer reads ahead.
#[inline(always)]
fn leave_flash() -> Before {
    let state: u32;
    // SAFETY: `use_flash` puts all of it back. The code from here to there is in internal memory, and
    // so is what the second core runs.
    unsafe {
        asm!("rsil {0}, 5", out(reg) state);
        (
            state,
            [Cache_Suspend_ICache(), Cache_Suspend_DCache_Autoload()],
        )
    }
}

#[inline(always)]
fn use_flash((state, [code, data]): Before) {
    // SAFETY: it's what `leave_flash` found.
    unsafe {
        Cache_Resume_DCache_Autoload(data);
        Cache_Resume_ICache(code);
        asm!("wsr.ps {0}", "rsync", in(reg) state);
    }
}
