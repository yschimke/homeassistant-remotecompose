//! The pictures a screen's document leaves for the device to fetch, such as a camera's: as many
//! bytes as they come in, at the size they are drawn.
use alloc::collections::BTreeMap;
use alloc::format;
use alloc::string::String;
use alloc::vec::Vec;

/// What a document calls a slot's picture: `rc-slot://camera.s0/entity_picture`.
const SCHEME: &str = "rc-slot://";
/// How old a picture on screen may get. Home Assistant asks a camera no more often either.
const REFRESH_MS: u64 = 60_000;
/// When to ask again for one that didn't come.
const RETRY_MS: u64 = 20_000;
/// The most memory pictures may take, besides those on screen.
const KEPT_BYTES: usize = 512 * 1024;
/// The largest side the server scales a picture to.
const LARGEST: u32 = 2048;

/// Which picture, and for how large a box.
#[derive(Clone, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub(crate) struct Key {
    pub(crate) screen: String,
    pub(crate) slot: String,
    pub(crate) width: u32,
    pub(crate) height: u32,
}

#[derive(Default)]
struct Picture {
    bytes: Vec<u8>,
    version: u32,
    /// Where it came from. Another address is another picture.
    path: String,
    /// When it came, or last didn't.
    asked_at: Option<u64>,
    is_failed: bool,
    seen_at: u64,
}

impl Picture {
    fn is_due(&self, path: &str, now: u64) -> bool {
        let Some(asked_at) = self.asked_at else {
            return true;
        };
        let age = now.saturating_sub(asked_at);
        if self.is_failed {
            age >= RETRY_MS
        } else {
            self.path != path || age >= REFRESH_MS
        }
    }
}

#[derive(Default)]
pub(crate) struct Pictures {
    kept: BTreeMap<Key, Picture>,
    versions: u32,
}

/// The slot in a picture's address in a document.
pub(crate) fn slot(url: &str) -> Option<&str> {
    let (slot, _) = url.strip_prefix(SCHEME)?.split_once('/')?;
    Some(slot)
}

/// Where to fetch a picture that fills a box of this many pixels.
pub(crate) fn path(address: &str, width: u32, height: u32) -> String {
    let and = if address.contains('?') { '&' } else { '?' };
    format!("{address}{and}w={width}&h={height}&fit=cover&format=jpeg")
}

impl Pictures {
    pub(crate) fn clear(&mut self) {
        self.kept.clear();
    }

    /// The picture as it last came. From now on it is asked for, for as long as its screen is on.
    pub(crate) fn see(&mut self, key: Key, now: u64) -> Option<(u32, &[u8])> {
        if !(1..=LARGEST).contains(&key.width) || !(1..=LARGEST).contains(&key.height) {
            return None;
        }
        if !self.kept.contains_key(&key) {
            // Another size of it that wasn't asked for just now isn't drawn any more.
            self.kept.retain(|k, picture| {
                k.screen != key.screen || k.slot != key.slot || picture.seen_at >= now
            });
        }
        let picture = self.kept.entry(key).or_default();
        picture.seen_at = now;
        (picture.version > 0).then_some((picture.version, &picture.bytes))
    }

    /// The first picture of this screen to ask for now. One that isn't there yet goes first.
    pub(crate) fn due<'a>(
        &self,
        screen: &str,
        now: u64,
        address: impl Fn(&str) -> Option<&'a str>,
    ) -> Option<(&Key, &'a str)> {
        let of_screen = self.kept.iter().filter(|(key, _)| key.screen == screen);
        let due = of_screen.filter_map(|(key, picture)| {
            let path = address(&key.slot)?;
            picture
                .is_due(path, now)
                .then_some((picture.version > 0, key, path))
        });
        due.min_by_key(|(is_there, ..)| *is_there)
            .map(|(_, key, path)| (key, path))
    }

    /// Whether one of this screen's has yet to be asked for.
    pub(crate) fn is_missing<'a>(
        &self,
        screen: &str,
        now: u64,
        address: impl Fn(&str) -> Option<&'a str>,
    ) -> bool {
        self.due(screen, now, address)
            .is_some_and(|(key, _)| self.kept.get(key).is_some_and(|p| p.version == 0))
    }

    /// What came for it. True if it looks different now.
    pub(crate) fn take(
        &mut self,
        key: &Key,
        address: &str,
        now: u64,
        bytes: Option<&[u8]>,
    ) -> bool {
        // It may have gone meanwhile.
        let Some(picture) = self.kept.get_mut(key) else {
            return false;
        };
        picture.asked_at = Some(now);
        picture.is_failed = bytes.is_none();
        let Some(bytes) = bytes else { return false };
        picture.path = address.into();
        if picture.version > 0 && picture.bytes == bytes {
            return false;
        }
        self.versions = self.versions.wrapping_add(1).max(1);
        picture.version = self.versions;
        picture.bytes = bytes.to_vec();
        self.make_room(&key.screen);
        true
    }

    /// Over the limit, those of other screens go, the one seen longest ago first.
    fn make_room(&mut self, screen: &str) {
        while self.kept.values().map(|p| p.bytes.len()).sum::<usize>() > KEPT_BYTES {
            let others = self.kept.iter().filter(|(key, _)| key.screen != screen);
            let Some(oldest) = others
                .min_by_key(|(_, p)| p.seen_at)
                .map(|(key, _)| key.clone())
            else {
                return;
            };
            self.kept.remove(&oldest);
        }
    }
}
