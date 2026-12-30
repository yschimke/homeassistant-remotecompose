//! Draws on the panel, and a square where it is touched: the screen, the DMA that feeds it, both
//! interrupts and the touch controller, used the way the wall panel's firmware uses them.
#![no_std]
#![no_main]

use core::cell::UnsafeCell;
use core::sync::atomic::{AtomicU32, AtomicUsize, Ordering::Relaxed};

use esp_backtrace as _;
use esp_hal::dma::{CHUNK_SIZE, DmaDescriptor, Owner};
use esp_hal::i2c::master::{Config as I2cConfig, I2c};
use esp_hal::interrupt::{self, Priority};
use esp_hal::peripherals::{DMA, Interrupt, LCD_CAM};
use esp_hal::psram::{Psram, PsramConfig, PsramMode, SpiRamFreq};
use esp_hal::time::{Duration, Instant, Rate};
use esp_println::println;

esp_bootloader_esp_idf::esp_app_desc!();

const WIDTH: usize = 800;
const HEIGHT: usize = 480;
const SLOTS: usize = 4;
const SLOT: usize = WIDTH * 2 * 5;
const CHUNKS: usize = WIDTH * HEIGHT * 2 / SLOT;

struct Shared<T>(UnsafeCell<T>);
// SAFETY: written before the interrupts are on, and by the one interrupt that uses it after that.
unsafe impl<T> Sync for Shared<T> {}

#[repr(align(4))]
struct Ring([[u8; SLOT]; SLOTS]);
static RING: Shared<Ring> = Shared(UnsafeCell::new(Ring([[0; SLOT]; SLOTS])));
static LINKS: Shared<[DmaDescriptor; SLOTS * 2]> =
    Shared(UnsafeCell::new([DmaDescriptor::EMPTY; SLOTS * 2]));
static FRAME: AtomicUsize = AtomicUsize::new(0);
static NEXT: AtomicUsize = AtomicUsize::new(0);
static FRAMES: AtomicU32 = AtomicU32::new(0);
static RESYNCS: AtomicU32 = AtomicU32::new(0);

#[esp_hal::ram]
fn refill(slot: usize, chunk: usize) {
    let from = (FRAME.load(Relaxed) + chunk * SLOT) as *const u32;
    unsafe {
        let to = (&raw mut (*RING.0.get()).0[slot]).cast::<u32>();
        core::ptr::copy_nonoverlapping(from, to, SLOT / 4);
    }
}

#[esp_hal::ram]
fn sending() -> usize {
    let first = LINKS.0.get() as usize;
    let sent = DMA::regs().ch(0).out_eof_des_addr().read().bits() as usize;
    ((sent - first) / size_of::<DmaDescriptor>() / 2 + 1) % SLOTS
}

#[esp_hal::ram]
extern "C" fn on_sent() {
    let ints = DMA::regs().ch(0).out_int();
    if ints.raw().read().out_eof().bit_is_clear() {
        return;
    }
    ints.clr().write(|w| w.out_eof().clear_bit_by_one());
    let chunk = NEXT.load(Relaxed);
    refill((sending() + SLOTS - 1) % SLOTS, chunk);
    NEXT.store((chunk + 1) % CHUNKS, Relaxed);
}

#[esp_hal::ram]
extern "C" fn on_vsync() {
    LCD_CAM::regs()
        .lc_dma_int_clr()
        .write(|w| w.lcd_vsync_int_clr().set_bit());
    on_sent();
    // The first chunk of the frame is the one that waits, and the three after it are ready too.
    if NEXT.load(Relaxed) != SLOTS {
        RESYNCS.fetch_add(1, Relaxed);
        let now = sending();
        for i in 0..SLOTS {
            refill((now + i) % SLOTS, i);
        }
        NEXT.store(SLOTS, Relaxed);
    }
    FRAMES.fetch_add(1, Relaxed);
}

fn wait(ms: u64) {
    let start = Instant::now();
    while start.elapsed() < Duration::from_millis(ms) {}
}

fn rectangle(frame: *mut u16, x: usize, y: usize, w: usize, h: usize, color: u16) {
    for row in y..(y + h).min(HEIGHT) {
        for column in x..(x + w).min(WIDTH) {
            unsafe { frame.add(row * WIDTH + column).write(color) };
        }
    }
}

#[esp_hal::main]
fn main() -> ! {
    let config = esp_hal::Config::default().with_cpu_clock(esp_hal::clock::CpuClock::max());
    let p = esp_hal::init(config);
    println!("check: begin");
    let psram = Psram::new(
        p.PSRAM,
        PsramConfig {
            mode: PsramMode::OctalSpi,
            ram_frequency: SpiRamFreq::Freq80m,
            ..Default::default()
        },
    );
    let frame = psram.raw_parts().0.cast::<u16>();
    FRAME.store(frame as usize, Relaxed);
    let start = Instant::now();
    rectangle(frame, 0, 0, WIDTH, HEIGHT, 0x18e3);
    println!("check: filling it takes {} us", start.elapsed().as_micros());
    for (i, color) in [0xf800, 0x07e0, 0x001f, 0xffe0, 0x07ff, 0xf81f, 0xffff]
        .into_iter()
        .enumerate()
    {
        rectangle(frame, 40 + i * 104, 60, 96, 160, color);
    }
    for x in 0..WIDTH {
        rectangle(frame, x, 300, 1, 40, ((x * 31 / WIDTH) as u16) << 11);
    }

    let mut i2c = I2c::new(
        p.I2C0,
        I2cConfig::default().with_frequency(Rate::from_khz(400)),
    )
    .unwrap()
    .with_sda(p.GPIO8)
    .with_scl(p.GPIO9);
    for (address, byte, ms) in [
        (0x38, 0xd1, 0),
        (0x24, 0x01, 0),
        (0x38, 0xd1, 10),
        (0x38, 0xd9, 100),
    ] {
        i2c.write(address as u8, &[byte]).unwrap();
        wait(ms);
    }

    // The peripherals' clocks, as esp-hal's own drivers would turn them on.
    let _dma_on = esp_hal::lcd_cam::LcdCam::new(p.LCD_CAM);
    start_screen(p.DMA_CH0, _dma_on);

    i2c.write(0x38u8, &[0xdd]).unwrap();
    wait(20);
    i2c.write(0x38u8, &[0xdf]).unwrap();
    wait(60);
    let mut id = [0; 4];
    let began = Instant::now();
    i2c.write_read(0x5du8, &[0x81, 0x40], &mut id).unwrap();
    println!(
        "check: touch controller {:?} in {} us",
        id,
        began.elapsed().as_micros()
    );
    println!(
        "check: nobody at 0x5c: {:?}",
        i2c.write(0x5cu8, &[0]).is_err()
    );

    let (mut told, mut was_down) = (Instant::now(), false);
    loop {
        wait(10);
        let mut status = [0];
        i2c.write_read(0x5du8, &[0x81, 0x4e], &mut status).unwrap();
        if status[0] & 0x80 != 0 {
            let fingers = status[0] & 0xf;
            if fingers > 0 {
                let mut point = [0; 8];
                i2c.write_read(0x5du8, &[0x81, 0x4f], &mut point).unwrap();
                let x = u16::from_le_bytes([point[1], point[2]]) as usize;
                let y = u16::from_le_bytes([point[3], point[4]]) as usize;
                if !was_down {
                    println!("check: touched at {x}, {y}");
                }
                rectangle(
                    frame,
                    x.saturating_sub(10),
                    y.saturating_sub(10),
                    20,
                    20,
                    0xffff,
                );
            }
            was_down = fingers > 0;
            i2c.write(0x5du8, &[0x81, 0x4e, 0]).unwrap();
        }
        if told.elapsed() >= Duration::from_secs(1) {
            let ms = told.elapsed().as_millis() as u32;
            told = Instant::now();
            let frames = FRAMES.swap(0, Relaxed);
            println!(
                "check: {}.{:02} frames a second, {} resyncs",
                frames * 1000 / ms,
                frames * 100_000 / ms % 100,
                RESYNCS.load(Relaxed)
            );
        }
    }
}

fn start_screen(
    _dma: esp_hal::peripherals::DMA_CH0<'static>,
    _lcd: esp_hal::lcd_cam::LcdCam<'static, esp_hal::Blocking>,
) {
    unsafe {
        let links = LINKS.0.get().cast::<DmaDescriptor>();
        for i in 0..SLOTS * 2 {
            let link = &mut *links.add(i);
            const { assert!(SLOT / 2 <= CHUNK_SIZE) };
            link.set_owner(Owner::Dma);
            link.set_size(SLOT / 2);
            link.set_length(SLOT / 2);
            link.set_suc_eof(i % 2 == 1);
            link.buffer = (*RING.0.get()).0[i / 2].as_mut_ptr().add(i % 2 * SLOT / 2);
            link.next = links.add((i + 1) % (SLOTS * 2));
        }
        for slot in 0..SLOTS {
            refill(slot, slot);
        }
        NEXT.store(SLOTS, Relaxed);
        esp_hal::peripherals::SYSTEM::regs()
            .perip_clk_en1()
            .modify(|_, w| w.dma_clk_en().set_bit());
        esp_hal::peripherals::SYSTEM::regs()
            .perip_rst_en1()
            .modify(|_, w| w.dma_rst().clear_bit());
        let channel = DMA::regs().ch(0);
        channel.out_peri_sel().write(|w| w.peri_out_sel().bits(5));
        channel.out_int().ena().write(|w| w.out_eof().set_bit());
        channel.out_link().write(|w| {
            w.outlink_addr().bits(links as u32 & 0xf_ffff);
            w.outlink_start().set_bit()
        });
        let lcd = LCD_CAM::regs();
        // 160 MHz / 5 / 2: 16 MHz.
        lcd.lcd_clock().write(|w| {
            w.lcd_clk_sel().bits(3);
            w.lcd_clkm_div_num().bits(5);
            w.lcd_clk_equ_sysclk().clear_bit();
            w.lcd_clkcnt_n().bits(1)
        });
        lcd.lcd_ctrl().write(|w| {
            w.lcd_rgb_mode_en().set_bit();
            w.lcd_hb_front().bits(11);
            w.lcd_va_height().bits(HEIGHT as u16 - 1);
            w.lcd_vt_height().bits(499)
        });
        lcd.lcd_ctrl1().write(|w| {
            w.lcd_vb_front().bits(11);
            w.lcd_ha_width().bits(WIDTH as u16 - 1);
            w.lcd_ht_width().bits(819)
        });
        lcd.lcd_misc()
            .write(|w| w.lcd_next_frame_en().set_bit().lcd_bk_en().set_bit());
        lcd.lc_dma_int_ena()
            .write(|w| w.lcd_vsync_int_ena().set_bit());
        interrupt::bind_handler(
            Interrupt::DMA_OUT_CH0,
            interrupt::InterruptHandler::new(on_sent, Priority::Priority3),
        );
        interrupt::bind_handler(
            Interrupt::LCD_CAM,
            interrupt::InterruptHandler::new(on_vsync, Priority::Priority3),
        );
        lcd.lcd_user().write(|w| {
            w.lcd_2byte_en().set_bit();
            w.lcd_dout().set_bit();
            w.lcd_update().set_bit();
            w.lcd_start().set_bit()
        });
    }
}
