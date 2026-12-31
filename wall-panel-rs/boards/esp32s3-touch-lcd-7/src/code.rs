//! Moves the program from flash to PSRAM, while it runs.
//!
//! The processor runs the program through a cache of 32 KB. What isn't there comes from flash over
//! two data lines, and takes some five times as long as from PSRAM, which has eight. Drawing goes
//! through far more code than fits, so it waits for that much of the time. ESP-IDF does the same
//! with `CONFIG_SPIRAM_XIP_FROM_PSRAM`.
//!
//! Addresses stay as they are: a table says which 64 KB of flash or of PSRAM is behind each 64 KB of
//! them, for code and constants alike.
#![expect(unsafe_code, reason = "the table and the caches have no other way in")]
use core::arch::asm;

/// What one entry of the table is for.
const PAGE: usize = 64 * 1024;
const WORDS: usize = PAGE / size_of::<u32>();
/// Where the data bus has what the first entry is for.
const DATA_BUS: usize = 0x3C00_0000;
const TABLE: *mut u32 = 0x600C_5000 as *mut u32;
/// In an entry: there is nothing, and it's in PSRAM. The rest is the number of the page.
const IS_NOTHING: u32 = 1 << 14;
const IS_PSRAM: u32 = 1 << 15;

unsafe extern "C" {
    fn Cache_WriteBack_All();
    fn Cache_Invalidate_ICache_All();
    fn Cache_Invalidate_DCache_All();
    fn rom_Cache_Suspend_ICache() -> u32;
    fn rom_Cache_Suspend_DCache() -> u32;
    fn Cache_Resume_ICache(autoload: u32);
    fn Cache_Resume_DCache(autoload: u32);
}

/// Copies the program to the end of PSRAM, which has `size` bytes from `start` on as the data bus
/// has it, and runs it from there. How many bytes are left.
///
/// # Safety
///
/// Only once, while the other core is off, before anything uses PSRAM.
pub(crate) unsafe fn move_to(start: usize, size: usize) -> usize {
    // The program comes before PSRAM in the table.
    let entries = start.saturating_sub(DATA_BUS) / PAGE;
    let Some(left) = size.checked_sub(entries.saturating_mul(PAGE)) else {
        return size;
    };
    let copy = start.saturating_add(left);
    let is_mapped = |entry: usize| {
        // SAFETY: the table has more entries than come before PSRAM.
        let is = unsafe { TABLE.add(entry).read_volatile() };
        is & (IS_NOTHING | IS_PSRAM) == 0
    };
    for entry in (0..entries).filter(|&entry| is_mapped(entry)) {
        let offset = entry.saturating_mul(PAGE);
        let from = core::ptr::with_exposed_provenance::<u32>(DATA_BUS.wrapping_add(offset));
        let to = core::ptr::with_exposed_provenance_mut::<u32>(copy.wrapping_add(offset));
        // SAFETY: flash is there to be read, and nothing else has this part of PSRAM.
        unsafe { core::ptr::copy_nonoverlapping(from, to, WORDS) };
    }
    let first_page = (left / PAGE) as u32;
    // SAFETY: the pages have just been filled with what the entries stand for.
    unsafe { switch(entries, first_page) };
    left
}

/// Has the first `count` entries that are for flash stand for PSRAM, from `first_page` on.
///
/// It is in internal memory, and calls only what is in ROM: the program is out of reach meanwhile.
///
/// # Safety
///
/// The pages have the same in them as flash does.
#[esp_hal::ram]
unsafe fn switch(count: usize, first_page: u32) {
    // SAFETY: interrupts are off, so nothing else needs the caches until they are back on.
    unsafe {
        let state: u32;
        asm!("rsil {0}, 15", out(reg) state);
        Cache_WriteBack_All();
        let code = rom_Cache_Suspend_ICache();
        let data = rom_Cache_Suspend_DCache();
        let mut entry = 0;
        while entry < count {
            let at = TABLE.wrapping_add(entry);
            if at.read_volatile() & (IS_NOTHING | IS_PSRAM) == 0 {
                at.write_volatile(IS_PSRAM | first_page.wrapping_add(entry as u32));
            }
            entry = entry.wrapping_add(1);
        }
        Cache_Invalidate_ICache_All();
        Cache_Invalidate_DCache_All();
        Cache_Resume_DCache(data);
        Cache_Resume_ICache(code);
        asm!("wsr.ps {0}", "rsync", in(reg) state);
    }
}
