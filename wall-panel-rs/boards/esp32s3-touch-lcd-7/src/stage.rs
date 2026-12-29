//! How far the firmware has got. Only a trial keeps it.

/// A stage that has begun. The numbers outlive the firmware, so new ones go at the end.
#[derive(Clone, Copy)]
pub(crate) enum Stage {
    Memory = 1,
    Scheduler,
    SecondCore,
    Join,
    Serve,
    Screen,
    Touch,
    Frames,
    Draw,
}

impl Stage {
    /// Notes it.
    pub(crate) fn begin(self) {
        #[cfg(feature = "trial-boot")]
        crate::trial::reached(self);
    }
}

#[cfg(feature = "trial-boot")]
impl Stage {
    /// The core whose stage it is.
    pub(crate) fn track(self) -> usize {
        match self {
            Self::Memory | Self::Scheduler | Self::SecondCore | Self::Join | Self::Serve => 0,
            Self::Screen | Self::Touch | Self::Frames | Self::Draw => 1,
        }
    }

    pub(crate) fn name(step: u32) -> Option<&'static str> {
        const NAMES: [&str; 9] = [
            "setting up memory",
            "starting the scheduler",
            "starting the second core",
            "joining Wi-Fi",
            "on the network",
            "turning the screen on",
            "starting touch",
            "allocating frames",
            "drawing",
        ];
        let index = usize::try_from(step).ok()?.checked_sub(1)?;
        NAMES.get(index).copied()
    }
}
