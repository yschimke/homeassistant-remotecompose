//! The second core, as another firmware leaves it.
use esp_hal::peripherals::SYSTEM;
use esp_hal::system::{Cpu, is_running};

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
