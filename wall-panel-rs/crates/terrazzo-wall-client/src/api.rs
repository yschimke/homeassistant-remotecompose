//! The wall display API's JSON, as much of it as a panel reads.
use alloc::collections::BTreeMap;
use alloc::string::String;
use alloc::vec::Vec;

use serde::{Deserialize, Serialize};
use serde_json::Value as Json;

use crate::Value;

#[derive(Deserialize)]
pub(crate) struct Dashboards {
    pub(crate) dashboards: Vec<Dashboard>,
}

#[derive(Deserialize)]
pub(crate) struct Dashboard {
    pub(crate) url_path: String,
    pub(crate) title: Option<String>,
    #[serde(default)]
    pub(crate) default: bool,
}

#[derive(Deserialize)]
pub(crate) struct Layout {
    #[serde(default)]
    pub(crate) etag: String,
    pub(crate) views: Vec<View>,
}

#[derive(Deserialize)]
pub(crate) struct View {
    pub(crate) title: Option<String>,
    pub(crate) path: Option<String>,
    /// Reached by a tap, not by paging.
    #[serde(default)]
    pub(crate) subview: bool,
}

#[derive(Deserialize)]
pub(crate) struct Values {
    pub(crate) cursor: String,
    #[serde(default)]
    pub(crate) etag: String,
    pub(crate) screens: Option<Vec<String>>,
    /// With `screens`: the cards that are on none of them.
    #[serde(default)]
    pub(crate) left_out: Vec<LeftOut>,
    #[serde(default)]
    pub(crate) cards: BTreeMap<String, CardAnswer>,
}

#[derive(Deserialize)]
pub(crate) struct LeftOut {
    pub(crate) id: String,
    #[serde(rename = "type")]
    pub(crate) kind: String,
}

#[derive(Deserialize)]
pub(crate) struct CardAnswer {
    pub(crate) design: Option<String>,
    pub(crate) rc: Option<String>,
    pub(crate) error: Option<String>,
    #[serde(default)]
    pub(crate) hidden: bool,
    #[serde(default)]
    pub(crate) values: BTreeMap<String, Json>,
}

#[derive(Serialize)]
pub(crate) struct Action<'a> {
    pub(crate) action: &'a str,
}

/// Where a finger is held on a screen, and the action the document has there.
#[derive(Serialize)]
pub(crate) struct Held<'a> {
    #[serde(skip_serializing_if = "str::is_empty")]
    pub(crate) action: &'a str,
    pub(crate) x: u32,
    pub(crate) y: u32,
    pub(crate) width: u32,
    /// Only if it isn't 1, which the server takes it to be.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub(crate) font_scale: Option<f32>,
}

#[derive(Deserialize)]
pub(crate) struct HeldAnswer {
    /// The one with the details of what is there. None: nothing with any.
    pub(crate) dashboard: Option<String>,
}

#[derive(Deserialize)]
pub(crate) struct ActionAnswer {
    pub(crate) action: Option<Ran>,
}

#[derive(Deserialize)]
pub(crate) struct Ran {
    #[serde(default)]
    pub(crate) kind: String,
    pub(crate) path: Option<String>,
    /// With `MoreInfo`: the dashboard that has it. An older integration has none.
    pub(crate) dashboard: Option<String>,
}

#[derive(Deserialize)]
pub(crate) struct Message {
    pub(crate) message: String,
}

/// A slot's value. A list or an object isn't one.
pub(crate) fn value(json: Json) -> Option<Value> {
    Some(match json {
        Json::Null => Value::Float(f64::NAN),
        Json::Bool(b) => Value::Bool(b),
        Json::Number(n) => match n.as_i64() {
            Some(i) => Value::Int(i),
            None => Value::Float(n.as_f64()?),
        },
        Json::String(s) => Value::Text(s),
        Json::Array(_) | Json::Object(_) => return None,
    })
}
