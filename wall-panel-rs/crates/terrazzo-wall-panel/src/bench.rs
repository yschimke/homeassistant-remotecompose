//! Changes a host can make to what is on the screen, to time how it is drawn. Home Assistant is
//! asked for nothing, and the next design shown has its own values again.
use alloc::format;
use alloc::string::{String, ToString};
use alloc::vec;

use rc_player::PanelColor;
use terrazzo_wall_client::Value;

use crate::{Playing, WallPanel};

/// What changes.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Change {
    /// The first number a gauge or a row shows.
    Number,
    /// The first light goes on or off.
    Light,
}

impl<C: PanelColor> WallPanel<C> {
    /// Has all of the screen drawn next time, laid out anew.
    pub fn redraw(&mut self) {
        self.is_stale = true;
    }

    /// Whether there is a design on the screen, or about to be.
    pub fn is_playing(&self) -> bool {
        self.playing.is_some()
    }

    /// Changes a value on the screen to one of two, by turns. The entity's slots, or `None` if the
    /// screen shows none like it.
    pub fn change(&mut self, what: Change, is_first: bool) -> Option<String> {
        let Playing { live, slots, .. } = self.playing.as_mut()?;
        let (found, end) = match what {
            Change::Number => slots
                .first(|name| name.ends_with(".numeric_state"))
                .map(|name| (name, ".numeric_state"))
                .or_else(|| {
                    let is_sensor =
                        |name: &str| name.contains("sensor.") && !name.contains("binary_");
                    slots
                        .first(|name| is_sensor(name) && name.ends_with(".state"))
                        .map(|name| (name, ".state"))
                })?,
            Change::Light => {
                let is_light = |name: &str| name.contains("light.") && name.ends_with(".is_on");
                (slots.first(is_light)?, ".is_on")
            }
        };
        let entity = found.strip_suffix(end)?.to_string();
        let (value, text) = match what {
            Change::Number if is_first => (Value::Int(30), "30"),
            Change::Number => (Value::Int(70), "70"),
            Change::Light => (Value::Bool(is_first), if is_first { "On" } else { "Off" }),
        };
        // One that is only text, or that the design has no slot for, is left out.
        let state = (format!("{entity}.state"), Value::Text(text.into()));
        slots.push(live, vec![(found, value), state]);
        Some(entity)
    }
}
