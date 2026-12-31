//! How many cycles instructions and the external memories take. The same on a board and in the
//! simulator says how far apart the two are.
#![no_std]
#![no_main]
#![feature(asm_experimental_arch)]
use core::arch::asm;
use core::hint::black_box;
use esp_backtrace as _;
use esp_hal::psram::{Psram, PsramConfig, PsramMode, SpiRamFreq};
use esp_hal::time::Instant;
use esp_println::println;
esp_bootloader_esp_idf::esp_app_desc!();

#[path = "../code_cache.rs"]
mod code_cache;

#[inline(always)]
fn ccount() -> u32 {
    let v: u32;
    unsafe { asm!("rsr.ccount {}", out(reg) v) };
    v
}

macro_rules! timed {
    ($name:literal, $per:expr, $body:block) => {
        timed!($name, $per, {}, $body)
    };
    // `$before` is before each time, and not in it.
    ($name:literal, $per:expr, $before:block, $body:block) => {{
        let mut best = u32::MAX;
        for _ in 0..5 {
            $before;
            let a = ccount();
            $body;
            let b = ccount();
            best = best.min(b.wrapping_sub(a));
        }
        println!(
            "timing: {:<34} {:>9} cycles {:>5}.{:02} each",
            $name,
            best,
            best / $per,
            (best % $per) * 100 / $per
        );
    }};
}
/// Runs a few instructions 1000 times, from internal memory, 8 times a round of a loop without cost.
macro_rules! pipe {
    ($fn:ident, $name:literal, $($insn:literal),+) => {
        #[esp_hal::ram]
        fn $fn(p: *mut u32) {
            timed!($name, 1000, { unsafe { asm!(
                "# {p} {a} {b} {c}", "movi {n}, 125", "loop {n}, 9f",
                $($insn,)+ $($insn,)+ $($insn,)+ $($insn,)+ $($insn,)+ $($insn,)+ $($insn,)+ $($insn,)+
                "9:", "nop",
                n = out(reg) _, p = in(reg) p, a = inout(reg) 3 => _, b = inout(reg) 7 => _, c = out(reg) _,
                out("f0") _, out("f1") _, out("f2") _, out("f3") _, options(nostack)) } });
        }
    };
}
pipe!(nop, "nop", "nop");
pipe!(add, "add", "add {a}, {a}, {b}");
pipe!(load, "load, unused", "l32i {c}, {p}, 0");
pipe!(
    load_use,
    "load, then used",
    "l32i {c}, {p}, 0",
    "add {c}, {c}, {c}"
);
pipe!(store, "store", "s32i {a}, {p}, 0");
pipe!(
    byte,
    "store and load a byte",
    "s8i {a}, {p}, 0",
    "l8ui {c}, {p}, 0"
);
pipe!(mul, "mull, unused", "mull {c}, {a}, {b}");
pipe!(
    mul_use,
    "mull, then used",
    "mull {c}, {a}, {b}",
    "add {c}, {c}, {c}"
);
pipe!(
    muluh,
    "muluh, then used",
    "muluh {c}, {a}, {b}",
    "add {c}, {c}, {c}"
);
pipe!(quou, "quou small", "quou {c}, {b}, {a}");
pipe!(fadd, "add.s, unused", "add.s f1, f2, f3");
pipe!(fadd_use, "add.s, a chain", "add.s f1, f1, f3");
pipe!(fmadd_use, "madd.s, a chain", "madd.s f1, f2, f3");
pipe!(
    ffloat,
    "float.s and trunc.s",
    "float.s f1, {b}, 0",
    "trunc.s {c}, f1, 0"
);
pipe!(wfr, "wfr and rfr", "wfr f1, {b}", "rfr {c}, f1");
pipe!(memw, "memw", "memw");
pipe!(
    taken,
    "a branch that is taken, nop",
    "bnez {b}, 1f",
    "nop",
    "1:",
    "nop"
);
pipe!(
    not_taken,
    "a branch that isn't, 2 nops",
    "beqz {b}, 1f",
    "nop",
    "1:",
    "nop"
);
pipe!(jump, "j, nop", "j 1f", "nop", "1:", "nop");

#[esp_hal::ram]
fn leaf(x: u32) -> u32 {
    black_box(x)
}
#[esp_hal::ram]
fn calls() {
    timed!("call and return", 1000, {
        for i in 0..1000 {
            leaf(i);
        }
    });
}
#[inline(never)]
fn deep(n: u32) -> u32 {
    if n == 0 {
        0
    } else {
        black_box(deep(n - 1)) + 1
    }
}

const BIG: usize = 768_000;

#[esp_hal::main]
fn main() -> ! {
    let p =
        esp_hal::init(esp_hal::Config::default().with_cpu_clock(esp_hal::clock::CpuClock::max()));
    println!("timing: begin");
    static mut WORD: u32 = 5;
    let w = &raw mut WORD;
    for us in [1_000u64, 10_000, 50_000] {
        let (a, t) = (ccount(), Instant::now());
        while t.elapsed().as_micros() < us {}
        println!(
            "timing: {us} us of the system timer is {} cycles",
            ccount().wrapping_sub(a)
        );
    }
    for f in [
        nop, add, load, load_use, store, byte, mul, mul_use, muluh, quou, fadd, fadd_use,
        fmadd_use, ffloat, wfr, memw, taken, not_taken, jump,
    ] {
        f(w);
    }
    calls();
    timed!("32 calls deep", 32, {
        black_box(deep(32));
    });
    timed!("read a peripheral", 100, {
        for _ in 0..100 {
            unsafe {
                (0x6000_403c as *const u32).read_volatile();
            }
        }
    });
    timed!("write a peripheral", 100, {
        for _ in 0..100 {
            unsafe {
                (0x6000_4008 as *mut u32).write_volatile(0);
            }
        }
    });

    let config = PsramConfig {
        mode: PsramMode::OctalSpi,
        ram_frequency: SpiRamFreq::Freq80m,
        ..Default::default()
    };
    let psram = Psram::new(p.PSRAM, config);
    let (start, size) = psram.raw_parts();
    println!("timing: PSRAM {size} bytes at {start:p}");
    let words = start as *mut u32;
    let n = BIG / 4;
    timed!("PSRAM fill, a byte", BIG as u32, {
        unsafe { core::ptr::write_bytes(start, 0x5a, BIG) }
    });
    timed!("PSRAM fill, volatile words", n as u32, {
        for i in 0..n {
            unsafe { words.add(i).write_volatile(i as u32) }
        }
    });
    timed!("PSRAM read, a word", n as u32, {
        for i in 0..n {
            unsafe { words.add(i).read_volatile() };
        }
    });
    timed!("PSRAM read, 1 word of 64 bytes", (BIG / 64) as u32, {
        for i in 0..BIG / 64 {
            unsafe { words.add(i * 16).read_volatile() };
        }
    });
    timed!("PSRAM read, cached 8 KB", 2048, {
        for i in 0..2048 {
            unsafe { words.add(i).read_volatile() };
        }
    });
    timed!("PSRAM copy, a byte", (BIG / 2) as u32, {
        unsafe { core::ptr::copy_nonoverlapping(start, start.add(BIG), BIG / 2) }
    });
    let flash = 0x3c00_0000 as *const u32;
    // All of it fits in the cache, so that has to have something else first.
    let forget = || (0..BIG / 64).for_each(|i| unsafe { _ = words.add(i * 16).read_volatile() });
    timed!("flash read, 1 word of 64 bytes", 1024, { forget() }, {
        for i in 0..1024 {
            unsafe { flash.add(i * 16).read_volatile() };
        }
    });
    let [all, outside] = counted(|| {
        spin(1000);
        critical_section(|| spin(3000));
    });
    println!("timing: counted {all} cycles, {outside} of them with interrupts on");
    code_cache::time(|line| println!("timing: {line}"));
    println!("timing: end");
    loop {}
}

/// About 1 cycle for each.
fn spin(cycles: u32) {
    for _ in 0..cycles / 8 {
        unsafe { core::arch::asm!("nop", "nop", "nop", "nop") };
    }
}

/// With interrupts up to level 5 held back.
fn critical_section(what: impl FnOnce()) {
    let was: u32;
    unsafe { core::arch::asm!("rsil {}, 5", out(reg) was) };
    what();
    unsafe { core::arch::asm!("wsr.ps {}", "rsync", in(reg) was) };
}

/// The cycles that the performance counters make of it, at any interrupt level and at level 0.
fn counted(what: impl FnOnce()) -> [u32; 2] {
    let write = |register: u32, value: u32| unsafe {
        core::arch::asm!("wer {}, {}", in(reg) value, in(reg) register)
    };
    let read = |register: u32| {
        let value: u32;
        unsafe { core::arch::asm!("rer {}, {}", out(reg) value, in(reg) register) };
        value
    };
    write(0x10_1000, 0);
    write(0x10_1100, 1 << 16 | 15 << 4);
    write(0x10_1104, 1 << 16);
    write(0x10_1080, 0);
    write(0x10_1084, 0);
    write(0x10_1000, 1);
    what();
    write(0x10_1000, 0);
    [read(0x10_1080), read(0x10_1084)]
}
