//! The wall display API's JSON, as much of it as a panel reads.
use alloc::collections::BTreeMap;
use alloc::string::String;
use alloc::vec::Vec;

use serde::{Deserialize, Deserializer, Serialize};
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
    /// What the panel itself is told. Only with something new, and from an integration that has it.
    #[serde(default, deserialize_with = "told")]
    pub(crate) panel: Option<Told>,
}

/// What Home Assistant tells the panel.
pub(crate) enum Told {
    /// It doesn't know this panel.
    Unknown,
    News(News),
}

/// `null` is an answer too, unlike no field at all.
fn told<'de, D: Deserializer<'de>>(from: D) -> Result<Option<Told>, D::Error> {
    let news = Option::<News>::deserialize(from)?;
    Ok(Some(news.map_or(Told::Unknown, Told::News)))
}

#[derive(Deserialize)]
pub(crate) struct Reported {
    pub(crate) panel: News,
}

#[derive(Deserialize)]
pub(crate) struct News {
    pub(crate) cursor: String,
    pub(crate) settings: Option<Settings>,
    #[serde(default)]
    pub(crate) commands: Vec<Command>,
    /// For how many seconds somebody watches the screen from afar. An older integration has none.
    pub(crate) watch: Option<u32>,
}

/// The answer to a posted frame.
#[derive(Deserialize)]
pub(crate) struct Posted {
    pub(crate) watch: u32,
}

/// What is set for this panel. What isn't is as the panel has it.
#[derive(Clone, Debug, Default, Deserialize)]
pub(crate) struct Settings {
    pub(crate) style: Option<String>,
    pub(crate) dark: Option<bool>,
    pub(crate) keeps_bar: Option<bool>,
    /// The dashboard to start on.
    pub(crate) start: Option<String>,
    pub(crate) scale: Option<f32>,
    pub(crate) font_scale: Option<f32>,
    pub(crate) layout: Option<String>,
}

/// Something to do. One of a kind this doesn't know is left.
#[derive(Deserialize)]
pub(crate) struct Command {
    pub(crate) kind: String,
    pub(crate) dashboard: Option<String>,
    pub(crate) view: Option<String>,
    /// How long to show it, from the last touch. 0: until something else is shown.
    #[serde(default)]
    pub(crate) seconds: u32,
}

/// Who the panel is, and what it shows.
#[derive(Serialize)]
pub(crate) struct Report<'a> {
    pub(crate) since: &'a str,
    pub(crate) name: &'a str,
    pub(crate) model: &'a str,
    pub(crate) version: &'a str,
    pub(crate) width: u32,
    pub(crate) height: u32,
    pub(crate) scale: f32,
    pub(crate) font_scale: f32,
    pub(crate) layout: &'a str,
    pub(crate) style: &'a str,
    pub(crate) dark: bool,
    pub(crate) keeps_bar: bool,
    /// None yet, as it starts.
    #[serde(skip_serializing_if = "str::is_empty")]
    pub(crate) dashboard: &'a str,
    pub(crate) view: usize,
    pub(crate) view_title: &'a str,
    #[serde(skip_serializing_if = "str::is_empty")]
    pub(crate) screen: &'a str,
    /// What was changed on the panel since the last one.
    pub(crate) picked: &'a Picked,
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize)]
pub(crate) struct Picked {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub(crate) style: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub(crate) keeps_bar: Option<bool>,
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
