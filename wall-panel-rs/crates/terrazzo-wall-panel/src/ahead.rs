//! The screens beside the one that is shown, made ready while nothing else happens, so that turning to
//! one is no more than showing it.
use alloc::string::{String, ToString};
use alloc::vec::Vec;

use rc_player::{Fonts, NextFrame, PanelColor, ReadPixels, Time};
use terrazzo_wall_client::Value;

use crate::cover::{Cover, Holds};
use crate::drawn::{Drawn, Stop, Stopping};
use crate::overlay::BAR;
use crate::pictures::Step as Decoding;
use crate::{NEEDED, Playing, SPARE, SinceTurn, WallPanel, line_patch, note};

/// A screen that isn't shown yet.
pub(crate) struct Ahead<C> {
    pub(crate) sha: String,
    /// What the document has been given, to give it only what changes.
    pub(crate) values: Vec<(String, Value)>,
    /// `None` for a design that doesn't load, which turning to it is to say.
    pub(crate) playing: Option<Playing<C>>,
    /// The status line it was drawn with. `None` until it has been drawn.
    pub(crate) line: Option<String>,
    /// That line, in the frame it is drawn in.
    pub(crate) cover: Cover<C>,
    /// How many more frames it may have for what moves on it to be still.
    pub(crate) moves: u8,
    /// There may be one to decode yet.
    pub(crate) has_pictures: bool,
}

impl<C> Ahead<C> {
    /// Whether it is as it is to be shown with this line, but for pictures.
    fn is_drawn(&self, line: &str) -> bool {
        self.moves == 0 && self.line.as_deref() == Some(line)
    }
}

/// A screen that was drawn ahead, with the values that are new to it.
pub(crate) type Taken<C> = (Playing<C>, Vec<(String, Value)>);

/// The screen that was turned away from, to be ready for turning back.
pub(crate) struct Gone<C> {
    /// Which way back is.
    forward: bool,
    ahead: Ahead<C>,
    /// The frame it is in has left the glass.
    is_off: bool,
}

/// Something that never stops goes on once it is shown.
const MOVES: u8 = 8;

/// For how long a picture is decoded at a time. Something is on the glass meanwhile, and its rows come from
/// the same memory: so the host waits a while after each.
const PICTURE_MS: u64 = 8;

/// What [`WallPanel::prepare`] did.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Prepared {
    /// A step of it. There may be more to do.
    Some,
    /// Nothing: the screen is ready, or there is none that way.
    Nothing,
}

impl<C: PanelColor> WallPanel<C> {
    /// Does one step to have the screen that [`page`](Self::page) turns to ready in `target`: loads
    /// it, draws it, decodes a part of a picture, or draws what has changed on it. Each takes as long as
    /// a frame may. The host calls it when it has nothing else to do, with a target for each way that
    /// nothing else is drawn on.
    ///
    /// # Errors
    ///
    /// Whatever `target` fails with.
    pub fn prepare<D: ReadPixels<Color = C>, F: Fonts>(
        &mut self,
        forward: bool,
        time: Time,
        target: &mut D,
        fonts: &F,
    ) -> Result<Prepared, D::Error> {
        let done = self.prepare_one(forward, time, target, fonts);
        if !matches!(done, Ok(Prepared::Nothing)) {
            self.screen_busy();
        }
        done
    }

    fn prepare_one<D: ReadPixels<Color = C>, F: Fonts>(
        &mut self,
        forward: bool,
        time: Time,
        target: &mut D,
        fonts: &F,
    ) -> Result<Prepared, D::Error> {
        let side = usize::from(forward);
        let (now_ms, free, is_touched) = (self.now_ms, self.free, self.is_touched);
        if free() < NEEDED && !self.is_tight {
            // They are made ready again, without pictures.
            self.forget_ahead();
            self.left = None;
            self.is_tight = true;
        }
        let news = self.news;
        let scales = [self.scale, self.font_scale];
        let line = self.status().to_string();
        let (size, screen) = (self.document_size(), self.size);
        // One that stays is drawn once it is shown.
        let bar = if self.client.keeps_bar() { BAR } else { 0.0 };
        let Some((ahead, seen)) = self.ahead.get_mut(side).zip(self.prepared.get_mut(side)) else {
            return Ok(Prepared::Nothing);
        };
        let is_drawn = ahead
            .as_ref()
            .is_none_or(|a| a.playing.is_none() || a.is_drawn(&line) && !a.has_pictures);
        if *seen == Some(news) && is_drawn {
            return Ok(Prepared::Nothing);
        }
        *seen = Some(news);
        let Some((sha, values)) = self.client.beside(forward) else {
            *ahead = None;
            return Ok(Prepared::Nothing);
        };
        let old = ahead.take_if(|ahead| ahead.sha == sha);
        // Another one goes before there is need for its memory.
        *ahead = None;
        let Some(mut same) = old else {
            let values: Vec<_> = values.map(|(name, value)| (name, value.clone())).collect();
            let document = self.client.design(sha).unwrap_or_default();
            let mut playing = Playing::load((sha, document), size, scales, values.clone());
            note(&mut self.loaded, sha, &playing);
            if let Ok(Playing { live, pictures, .. }) = &mut playing
                && let Some((_, inside)) = self.left.take_if(|(of, _)| of == sha)
            {
                pictures.give(live, inside);
            }
            *ahead = Some(Ahead {
                sha: sha.into(),
                values,
                playing: playing.ok(),
                line: None,
                cover: Cover::default(),
                moves: MOVES,
                has_pictures: !self.is_tight,
            });
            return Ok(Prepared::Some);
        };
        let new = changed(&same.values, values);
        if !new.is_empty() {
            same.moves = MOVES;
        }
        let is_same = same.is_drawn(&line);
        if let Some(playing) = same.playing.as_mut().filter(|_| !is_same) {
            let (age, holds) = if same.line.is_some() {
                (1, Holds::Own)
            } else {
                playing.live.redraw();
                (0, Holds::Nothing)
            };
            playing.slots.push(&mut playing.live, new.clone());
            let mut drawn = Drawn::new(target, &mut same.cover, holds);
            let mut stopping = Stopping {
                on: &mut drawn,
                stops: is_touched,
            };
            let next = match playing.live.step_blending(time, &mut stopping, fonts, age) {
                Ok(next) => next,
                Err(Stop::Failed(error)) => return Err(error),
                Err(Stop::Touched) => {
                    // All of it again, once there is time.
                    same.line = None;
                    *ahead = Some(same);
                    return Ok(Prepared::Some);
                }
            };
            same.moves = match next {
                NextFrame::Now => same.moves.saturating_sub(1),
                _ => 0,
            };
            let wanted = line_patch(&line, scales, bar, screen, fonts);
            let (wanted, how) = (wanted.into_iter().collect(), (scales, false));
            (same.cover).paint_drawn(wanted, size.height, how, target, fonts)?;
            same.line = Some(line);
        }
        if is_same
            && same.has_pictures
            && let Some(Playing { live, pictures, .. }) = &mut same.playing
        {
            let has_room = pictures.room_for_next(live).saturating_add(SPARE) <= free();
            let done = if has_room {
                // A camera's would be fetched for nobody.
                pictures.add_one(live, None, now_ms, PICTURE_MS)
            } else {
                Decoding::Nothing
            };
            match done {
                Decoding::Nothing => {
                    same.has_pictures = false;
                    *ahead = Some(same);
                    return Ok(Prepared::Nothing);
                }
                Decoding::Some => {}
                Decoding::Shown => same.moves = MOVES,
            }
        }
        for (name, value) in new {
            match same.values.iter_mut().find(|(known, _)| *known == name) {
                Some(known) => known.1 = value,
                None => same.values.push((name, value)),
            }
        }
        *ahead = Some(same);
        Ok(Prepared::Some)
    }

    /// Whether the last turn was to a screen that is ready in a target of [`prepare`](Self::prepare),
    /// and which way that was. Draw on that one next, with an age of 1, and show it even if nothing
    /// is drawn. Says so once.
    pub fn take_turned(&mut self) -> Option<bool> {
        self.turned.take()
    }

    /// Lets the host keep the screen that was turned away from, as the one that is ready that way: it has
    /// its frame already. A host with two frames and targets for [`prepare`](Self::prepare) calls it
    /// each time after [`swapped`](Self::swapped). `keep` is called if there is one to keep, with the
    /// way back to it. It makes the frame that has left the glass the target for that way, and has the
    /// panel draw on another one from now on. False if it can't.
    pub fn keep_gone(&mut self, keep: impl FnOnce(bool) -> bool) {
        let Some(gone) = self.gone.take_if(|gone| gone.is_off) else {
            return;
        };
        let side = usize::from(gone.forward);
        let places = self.ahead.get_mut(side).zip(self.prepared.get_mut(side));
        if let Some((ahead, seen)) = places
            && keep(gone.forward)
        {
            *ahead = Some(gone.ahead);
            *seen = None;
            // Nobody knows what the next frame has.
            self.cover.forget_drawn();
            self.since_turn = SinceTurn::Shown;
        }
    }

    /// The frames have changed places, or the one to draw on is drawn on.
    pub(crate) fn gone_from_glass(&mut self, is_swapped: bool) {
        self.gone = self.gone.take().filter(|gone| !gone.is_off);
        if is_swapped && let Some(gone) = &mut self.gone {
            gone.is_off = true;
        }
    }

    /// Nothing that isn't shown is of use any more.
    pub(crate) fn forget_ahead(&mut self) {
        self.ahead = [None, None];
        self.prepared = [None; 2];
        self.gone = None;
    }

    /// Takes the document on the glass away for a turn to this design, to keep it if that is possible.
    pub(crate) fn turn_away(&mut self, sha: &str) -> Option<Gone<C>> {
        let (forward, values) = self.going.take()?;
        let is_whole = !self.is_stale
            && !self.is_unshown
            && self.since_turn != SinceTurn::Showing
            && self.shown_document == Some(self.documents);
        if !is_whole {
            return None;
        }
        let back = !forward;
        let ready = self.ready(sha);
        // The one it takes the place of goes first, unless that is the one to show.
        if ready != Some(usize::from(back))
            && let Some(ahead) = self.ahead.get_mut(usize::from(back))
        {
            *ahead = None;
        }
        // Another document that is to be loaded takes some too.
        let least = if ready.is_some() { NEEDED } else { SPARE };
        if (self.free)() < least {
            return None;
        }
        let playing = self.playing.take()?;
        Some(Gone {
            forward: back,
            ahead: Ahead {
                sha: playing.sha.clone(),
                values,
                playing: Some(playing),
                // What was on top of it was taken out as it left the glass.
                line: Some(String::new()),
                cover: Cover::default(),
                moves: MOVES,
                has_pictures: !self.is_tight,
            },
            is_off: false,
        })
    }

    /// On which side this design is ready.
    fn ready(&self, sha: &str) -> Option<usize> {
        self.ahead.iter().position(|ahead| {
            ahead.as_ref().is_some_and(|ahead| {
                ahead.sha == sha && ahead.playing.is_some() && ahead.line.is_some()
            })
        })
    }

    /// The screen for a design, if it was made ready, with what `values` has that is new to it.
    pub(crate) fn take_ahead(&mut self, sha: &str, values: &[(String, Value)]) -> Option<Taken<C>> {
        let side = self.ready(sha);
        let ahead = side.and_then(|side| self.ahead.get_mut(side)?.take());
        // What is beside this one is something else.
        self.prepared = [None; 2];
        let ahead = ahead?;
        let new = changed(
            &ahead.values,
            values.iter().map(|(name, value)| (name.clone(), value)),
        );
        self.turned = side.map(|side| side == 1);
        self.since_turn = SinceTurn::Showing;
        self.is_stale = false;
        self.cover.drawn = ahead.cover.drawn;
        Some((ahead.playing?, new))
    }
}

fn changed<'a>(
    known: &[(String, Value)],
    values: impl Iterator<Item = (String, &'a Value)>,
) -> Vec<(String, Value)> {
    let is_new = |(name, value): &(String, &Value)| {
        let same = known.iter().find(|(known, _)| known == name);
        !same.is_some_and(|(_, known)| known.is_same(value))
    };
    values
        .filter(is_new)
        .map(|(name, value)| (name, value.clone()))
        .collect()
}
