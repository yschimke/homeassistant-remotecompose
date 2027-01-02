//! What is on the glass, and since when: a finger aims at what was there as it came down, which may
//! be gone by the time the touch is taken.
use crate::overlay::BAR;

/// What can be touched, but for what the document itself changes.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub(crate) struct Face {
    /// Counts the documents.
    pub(crate) document: u32,
    /// The revision and the page of the list of styles or dashboards, while one is open.
    pub(crate) picker: Option<(u32, usize)>,
    pub(crate) has_bar: bool,
}

#[derive(Debug, Default)]
pub(crate) struct Glass {
    /// `None` until something is on it.
    face: Option<Face>,
    /// Since when it has been the same above where the bar is, and there, in milliseconds.
    above: u64,
    bar: u64,
}

impl Glass {
    /// Takes what is on it from `at` on, which may be what was there before.
    pub(crate) fn shows(&mut self, face: Face, at: u64) {
        let was = self.face.replace(face);
        if was.is_none_or(|was| !is_same_above(was, face)) {
            self.above = at;
        }
        if was.is_none_or(|was| !is_same_bar(was, face)) {
            self.bar = at;
        }
    }

    /// Whether a finger that came down at `y` of `height`, in dp, aimed at something else than `face`,
    /// which is what it would touch now.
    pub(crate) fn is_late(&self, face: Face, y: f32, height: f32, at: u64) -> bool {
        let Some(was) = self.face else {
            return true;
        };
        let (is_same, since) = if y >= height - BAR {
            (is_same_bar(was, face), self.bar)
        } else {
            (is_same_above(was, face), self.above)
        };
        !is_same || at < since
    }
}

fn is_same_above(a: Face, b: Face) -> bool {
    (a.document, a.picker) == (b.document, b.picker)
}

/// The bar's buttons stay where they are as the page above turns. Without a bar, the document goes on
/// there.
fn is_same_bar(a: Face, b: Face) -> bool {
    let bar = |face: Face| (face.picker.is_some(), face.has_bar);
    let has_one = a.picker.is_some() || a.has_bar;
    bar(a) == bar(b) && (has_one || a.document == b.document)
}
