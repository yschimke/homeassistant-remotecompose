//! The second core: as another firmware leaves it, and how much of its stack it uses.
#![expect(unsafe_code, reason = "a stack can't be looked at without")]
use esp_hal::peripherals::SYSTEM;
use esp_hal::system::{Cpu, Stack, is_running};
use portable_atomic::{AtomicUsize, Ordering::Relaxed};
use terrazzo_wall_remote::StackUse;

/// What the stack is filled with before it's used. No address or small number looks like it.
const UNUSED: u32 = 0xa5c3_96e1;
/// The words at the end of the stack that stay out of this. A guard is among them, which is
/// written before any use.
const GUARDED: usize = 32;
/// Where the stack ends, as it grows down, and how many words it has. 0 until there is one.
static BOTTOM: AtomicUsize = AtomicUsize::new(0);
static WORDS: AtomicUsize = AtomicUsize::new(0);

/// Fills the stack, which nothing uses yet, so that [`stack`] can tell what has been.
pub(crate) fn fill<const SIZE: usize>(stack: &'static mut Stack<SIZE>) -> &'static mut Stack<SIZE> {
    let bottom = stack.bottom();
    let words = const { SIZE / size_of::<u32>() };
    for word in 0..words {
        // SAFETY: it's within the stack, which is aligned for this and borrowed for good.
        unsafe { bottom.add(word).write_volatile(UNUSED) };
    }
    BOTTOM.store(bottom.expose_provenance(), Relaxed);
    WORDS.store(words, Relaxed);
    stack
}

/// The size of the stack, and the most that was ever used of it. `None` in safe mode, where the
/// core is off.
pub(crate) fn stack() -> Option<StackUse> {
    let words = WORDS.load(Relaxed);
    if words == 0 {
        return None;
    }
    let bottom = core::ptr::with_exposed_provenance::<u32>(BOTTOM.load(Relaxed));
    let unused = (GUARDED..words)
        // SAFETY: it's within the stack, which is there for good. The core may write to it
        // meanwhile, and either value will do.
        .take_while(|word| unsafe { bottom.add(*word).read_volatile() } == UNUSED)
        .count();
    let used = words.saturating_sub(GUARDED).saturating_sub(unused);
    Some(StackUse {
        size: words.saturating_mul(size_of::<u32>()),
        most_used: used.saturating_mul(size_of::<u32>()),
    })
}

/// Turns the second core off, as a power cut leaves it, and returns whether it was on.
///
/// ESPHome restarts from that core after an update, which leaves it on and waiting in the chip's
/// ROM. Then the flash can't be written, as the core might need it, and starting the core fails.
pub(crate) fn stop() -> bool {
    let was_on = is_running(Cpu::AppCpu);
    if was_on {
        let control = SYSTEM::regs().core_1_control_0();
        // In reset first: a core stopped during an atomic access holds on to the memory.
        control.modify(|_, w| w.control_core_1_reseting().set_bit());
        control.modify(|_, w| w.control_core_1_runstall().set_bit());
        control.modify(|_, w| w.control_core_1_clkgate_en().clear_bit());
        control.modify(|_, w| w.control_core_1_reseting().clear_bit());
    }
    was_on
}
