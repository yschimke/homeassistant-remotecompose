//! Unpacking an update as it comes: zlib's format, in 43 KB of memory.
use alloc::vec::Vec;

use miniz_oxide::inflate::TINFLStatus;
use miniz_oxide::inflate::core::{DecompressorOxide, decompress, inflate_flags};

use crate::Fault;

/// As far as the format looks back.
const WINDOW: usize = 32 * 1024;
const FLAGS: u32 =
    inflate_flags::TINFL_FLAG_PARSE_ZLIB_HEADER | inflate_flags::TINFL_FLAG_HAS_MORE_INPUT;

/// Something packed, on its way in.
pub struct Inflate {
    /// One, in a `Vec` as only that tells when there is no memory for it.
    state: Vec<DecompressorOxide>,
    window: Vec<u8>,
    at: usize,
    is_done: bool,
}

impl Inflate {
    /// `None` without enough memory in one piece.
    pub fn new() -> Option<Self> {
        let (mut state, mut window) = (Vec::new(), Vec::new());
        state.try_reserve_exact(1).ok()?;
        window.try_reserve_exact(WINDOW).ok()?;
        state.push(DecompressorOxide::new());
        window.resize(WINDOW, 0);
        Some(Self {
            state,
            window,
            at: 0,
            is_done: false,
        })
    }

    /// Unpacks the next bytes, and hands `take` what comes out of them.
    ///
    /// # Errors
    ///
    /// If they aren't packed right, or `take` fails.
    pub fn write(
        &mut self,
        mut bytes: &[u8],
        mut take: impl FnMut(&[u8]) -> Result<(), Fault>,
    ) -> Result<(), Fault> {
        let state = self.state.first_mut().ok_or(Fault::WrongPacking)?;
        while !self.is_done {
            let (status, read, written) =
                decompress(state, bytes, &mut self.window, self.at, FLAGS);
            bytes = bytes.get(read..).unwrap_or_default();
            let end = self.at.saturating_add(written);
            take(self.window.get(self.at..end).unwrap_or_default())?;
            self.at = end % WINDOW;
            match status {
                TINFLStatus::Done => self.is_done = true,
                TINFLStatus::HasMoreOutput => {}
                TINFLStatus::NeedsMoreInput => return Ok(()),
                _ => return Err(Fault::WrongPacking),
            }
        }
        // Nothing may follow.
        if bytes.is_empty() {
            Ok(())
        } else {
            Err(Fault::WrongPacking)
        }
    }
}
