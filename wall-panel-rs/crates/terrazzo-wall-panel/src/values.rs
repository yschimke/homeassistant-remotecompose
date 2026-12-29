//! Pushed values, in the types a document declares.
use alloc::collections::BTreeMap;
use alloc::string::String;
use alloc::vec::Vec;

use rc_codec::{Op, Walk};
use rc_player::{LiveDocument, PanelColor, Update, UpdateValue};
use terrazzo_wall_client::Value;

/// Each named slot of a document, and the type code it is declared with.
pub(crate) struct Slots(BTreeMap<Vec<u8>, i32>);

impl Slots {
    /// Those of a document that loads.
    pub(crate) fn of(document: &[u8]) -> Self {
        let mut slots = BTreeMap::new();
        for step in Walk::new(document).into_iter().flatten().flatten() {
            if let Op::NamedVariable(slot) = step.op {
                slots.insert(slot.name.to_vec(), slot.var_type);
            }
        }
        Self(slots)
    }

    /// The first by name that is like that.
    #[cfg(feature = "bench")]
    pub(crate) fn first(&self, is_it: impl Fn(&str) -> bool) -> Option<String> {
        let mut names = self
            .0
            .keys()
            .filter_map(|name| core::str::from_utf8(name).ok());
        names.find(|name| is_it(name)).map(String::from)
    }

    /// Pushes values into the document these slots are of. One it has no slot for, or that can't be
    /// what its slot is, is left out: the server sends every value a card could use.
    pub(crate) fn push<C: PanelColor>(
        &self,
        live: &mut LiveDocument<C>,
        values: Vec<(String, Value)>,
    ) {
        let mut values: Vec<_> = values
            .into_iter()
            .filter_map(|(name, value)| {
                let value = typed(value, *self.0.get(name.as_bytes())?)?;
                Some((name, value))
            })
            .collect();
        // An update is applied whole or not at all, so one the player refuses goes and the rest try
        // again.
        while !values.is_empty() {
            let batch = values.iter().map(|(name, value)| Update {
                name: name.as_bytes(),
                value: value.clone(),
            });
            match live.update(batch.collect()) {
                Ok(()) => return,
                Err(refused) if refused.entry < values.len() => {
                    values.remove(refused.entry);
                }
                Err(_) => return,
            }
        }
    }
}

/// The text without its emoji, which the panel's fonts would draw as boxes: names in Home Assistant
/// often start with one. The space after an emoji goes with it. A text of emoji alone stays.
fn without_emoji(text: String) -> String {
    let is_emoji = |c: char| {
        // Pictures with the marks that vary and join them, and the older symbols and dingbats.
        matches!(c, '\u{1F000}'..='\u{1FAFF}' | '\u{2600}'..='\u{27BF}' | '\u{2B00}'..='\u{2BFF}'
            | '\u{231A}'..='\u{23FF}' | '\u{FE0F}' | '\u{200D}' | '\u{20E3}')
    };
    if !text.contains(is_emoji) {
        return text;
    }
    let mut kept = String::with_capacity(text.len());
    let mut is_after_emoji = false;
    for c in text.chars() {
        if is_emoji(c) {
            is_after_emoji = true;
        } else if c != ' ' || !is_after_emoji {
            kept.push(c);
            is_after_emoji = false;
        }
    }
    if kept.trim().is_empty() { text } else { kept }
}

/// The value as a slot of this type code takes it. JSON has one kind of number, and a document
/// declares a boolean as an integer.
fn typed(value: Value, code: i32) -> Option<UpdateValue> {
    Some(match (code, value) {
        (0, Value::Text(text)) => UpdateValue::String(without_emoji(text).into_bytes()),
        (1, Value::Bool(on)) => UpdateValue::Float(f32::from(u8::from(on))),
        (1, Value::Int(n)) => UpdateValue::Float(n as f32),
        (1, Value::Float(n)) => UpdateValue::Float(n as f32),
        (4, Value::Bool(on)) => UpdateValue::Int(i32::from(on)),
        (4, Value::Int(n)) => UpdateValue::Int(i32::try_from(n).ok()?),
        (4, Value::Float(n)) if !n.is_nan() => UpdateValue::Int(n as i32),
        (5, Value::Bool(on)) => UpdateValue::Long(i64::from(on)),
        (5, Value::Int(n)) => UpdateValue::Long(n),
        (5, Value::Float(n)) if !n.is_nan() => UpdateValue::Long(n as i64),
        _ => return None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn emoji_go_and_other_characters_stay() {
        for (text, wanted) in [
            ("Kitchen", "Kitchen"),
            ("\u{2600}\u{FE0F} Sun", "Sun"),
            ("Timings \u{1F305} today", "Timings today"),
            (
                "a\n\u{1F9ED} b \u{B7} 5\u{B0} \u{2192} c",
                "a\nb \u{B7} 5\u{B0} \u{2192} c",
            ),
            ("\u{1F600}", "\u{1F600}"),
        ] {
            assert_eq!(without_emoji(text.into()), wanted);
        }
    }
}
