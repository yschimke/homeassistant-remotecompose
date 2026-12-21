"""This Home Assistant's link to a card design server account, and what its proxy may fetch.

A `user:` design (published from UI Builder to a person's account on ha.coo.ee) is private to that
account: the design server lists it in the manifest only for that account's device token. Rather
than every client (the phone, the web panel, the desktop app) signing in on its own, the phone,
already signed in, hands its device token to this Home Assistant once
(`terrazzo/design_account/link`), and every signed-in Home Assistant user's client then fetches the
account's designs through ACCOUNT_DESIGNS_URL with its Home Assistant session (`design_account.py`).

Plain data in and out (nothing from HA), so the rules are tested without it
(`home-assistant/test/design_account_route_test.py`).

Not an open proxy: the upstream is fixed (UPSTREAM), the only paths are a manifest built here from
the account's own design list and blobs that list names, every name is checked against a strict
pattern, and every answer has a size cap.
"""
import base64
import binascii
import hashlib
import json
import re

# The one design server this Home Assistant fetches account designs from. A token is only ever
# sent here, so a client configured with another design server never links its token.
UPSTREAM = "https://ha.coo.ee"
# The account's own designs (`UserDesignRoutes`: `GET /api/my/designs`), with its device token.
UPSTREAM_DESIGNS = UPSTREAM + "/api/my/designs"
# Content-addressed blobs; public on the design server (a hash is as good as a key), so no token.
UPSTREAM_BLOB = UPSTREAM + "/designs/v1/blobs/{sha}.rc"

# Where a client reaches the account's designs, signed in to Home Assistant: the design server's
# client protocol (`DesignRepository`): `manifest.json` and `blobs/<sha256>.rc`, plus `status`.
ACCOUNT_DESIGNS_URL = "/api/terrazzo/account-designs"

# Size caps: a person's design list is a few entries of metadata; a card document is well under a
# megabyte (RcWireLimits), and a blob is never read past its manifest entry's own size either.
MAX_LIST_BYTES = 2 * 1024 * 1024
MAX_BLOB_BYTES = 8 * 1024 * 1024
MAX_DESIGNS = 2000
# A device token is `base64url(device|<login>|<expiry ms>).<signature>`; generous, but bounded.
MAX_TOKEN_CHARS = 4096

# How long the served manifest says it is good for: a day, as the hosted design server's own
# (DesignManifest.DEFAULT_TTL_SECONDS), so a client whose clock runs ahead of this Home Assistant's
# still takes it. Each client refetches it anyway (`Cache-Control: no-store`), and a revocation
# reaches it with the next list read here.
MANIFEST_TTL_SECONDS = 24 * 60 * 60
# How often a client refreshes the manifest (its `ttlSeconds`), apart from how long it stays valid:
# the account's designs follow their UI Builder edits on the design server (LiveDesigns), so a
# client asks again after this, and gets a 304 when nothing changed. The design server's own
# signed-in manifest says the same (LiveDesigns.MANIFEST_TTL_SECONDS).
MANIFEST_REFRESH_SECONDS = 5 * 60
# The ETag changes every ETAG_WINDOW_SECONDS even while the designs don't, so revalidating a stored
# manifest answers 304 only while that copy is still within its own expiry (fetched in the same
# window, it expires at least MANIFEST_TTL_SECONDS - ETAG_WINDOW_SECONDS after the window ends),
# and a fresh 200 with a renewed expiry after. Must not exceed MANIFEST_TTL_SECONDS.
ETAG_WINDOW_SECONDS = 60 * 60
# How long the account's list is kept here.
LIST_FOR_SECONDS = 60

# What a client shows when the link is missing or refused (LibraryCard.kt `userDesignMiss`).
NOT_LINKED = (
    "Sign in to card designs in the Terrazzo app on your phone to link this Home Assistant"
)
REJECTED = (
    "The design server refused this Home Assistant's sign-in: sign in to card designs in the "
    "Terrazzo app on your phone again"
)

_TOKEN = re.compile(r"[A-Za-z0-9_\-]+={0,2}\.[A-Za-z0-9_\-]+={0,2}")
_SHA = re.compile(r"[0-9a-f]{64}")
_BLOB_NAME = re.compile(r"([0-9a-f]{64})\.rc")
_LOGIN = re.compile(r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})")


class BadToken(ValueError):
    """Not a design server device token: the message says why."""


def token_claims(token):
    """`(login, expiry ms)` from a design server device token's payload, or raises BadToken. Only
    its shape is checked here; the design server checks the signature when it is used."""
    if not isinstance(token, str) or not token or len(token) > MAX_TOKEN_CHARS:
        raise BadToken("not a device token")
    if not _TOKEN.fullmatch(token):
        raise BadToken("not a device token")
    payload = token.split(".", 1)[0]
    try:
        text = base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)).decode("utf-8")
    except (binascii.Error, UnicodeDecodeError, ValueError) as failure:
        raise BadToken("not a device token") from failure
    parts = text.split("|")
    if len(parts) != 3 or parts[0] != "device" or not _LOGIN.fullmatch(parts[1]):
        raise BadToken("not a device token")
    try:
        expiry = int(parts[2])
    except ValueError as failure:
        raise BadToken("not a device token") from failure
    return parts[1], expiry


def fingerprint(token):
    """A short digest of [token], so a client can tell whether Home Assistant holds the token it
    holds itself without the token being sent back."""
    return hashlib.sha256(token.encode("utf-8")).hexdigest()[:16]


def status(link, rejected, user_is_admin):
    """`terrazzo/design_account`'s answer, and the proxy's `status`: never the token."""
    if not link:
        return {"linked": False, "server": UPSTREAM, "can_link": bool(user_is_admin)}
    return {
        "linked": True,
        "server": UPSTREAM,
        "login": link.get("login"),
        "expires_at": link.get("expires_at"),
        "fingerprint": fingerprint(link["token"]),
        "rejected": bool(rejected),
        "can_link": bool(user_is_admin),
    }


def blob_sha(name):
    """The sha256 a blob request (`<sha256>.rc`) names, or None."""
    found = _BLOB_NAME.fullmatch(name or "")
    return found.group(1) if found else None


def account_entries(listing):
    """The manifest entries of the account's designs from `GET /api/my/designs` (a JSON list of
    `UserDesign`), each with its `user:` design id (`UserDesign.served`). Entries that aren't a
    `user:` design or name no valid blob are dropped. Raises ValueError for a listing that isn't
    one."""
    if not isinstance(listing, list) or len(listing) > MAX_DESIGNS:
        raise ValueError("not a design list")
    entries = []
    for design in listing:
        if not isinstance(design, dict) or not isinstance(design.get("entry"), dict):
            continue
        entry = dict(design["entry"])
        if not entry.get("designId") and isinstance(design.get("sourceDesignId"), str):
            entry["designId"] = "user:" + design["sourceDesignId"]
        design_id = entry.get("designId")
        sha = entry.get("sha256")
        size = entry.get("bytes")
        if not isinstance(design_id, str) or not design_id.startswith("user:"):
            continue
        if not isinstance(sha, str) or not _SHA.fullmatch(sha):
            continue
        if not isinstance(size, int) or isinstance(size, bool) or not 0 < size <= MAX_BLOB_BYTES:
            continue
        entries.append(entry)
    return entries


def account_refusals(listing):
    """Active live-publish refusals from `GET /api/my/designs`, keyed by `user:<designId>` to
    `r<revision>: <message>`."""
    if not isinstance(listing, list) or len(listing) > MAX_DESIGNS:
        return {}
    refusals = {}
    for design in listing:
        if not isinstance(design, dict) or not isinstance(design.get("entry"), dict):
            continue
        refusal = design.get("refusal")
        if not isinstance(refusal, dict):
            continue
        revision = refusal.get("revision")
        message = refusal.get("message")
        if not isinstance(revision, int) or isinstance(revision, bool):
            continue
        if not isinstance(message, str) or not message:
            continue
        entry = design["entry"]
        design_id = entry.get("designId")
        if not design_id and isinstance(design.get("sourceDesignId"), str):
            design_id = "user:" + design["sourceDesignId"]
        if isinstance(design_id, str) and design_id.startswith("user:"):
            refusals[design_id] = f"r{revision}: {message}"
    return refusals


def manifest(entries, now_ms, refusals=None):
    """The manifest a client's `DesignRepository` reads: the account's designs alone (the public
    library comes from the design server itself), unsigned. Returns `(bytes, etag)`; the ETag
    covers the designs, any active refusals, and the ETAG_WINDOW_SECONDS window [now_ms] falls in,
    so an unchanged list revalidates with a 304 only while the client's copy hasn't expired."""
    designs = sorted(entries, key=lambda entry: (entry.get("designId", ""), entry["sha256"]))
    clean_refusals = dict(sorted(refusals.items())) if refusals else {}
    window = int(now_ms) // (ETAG_WINDOW_SECONDS * 1000)
    digest_input = [window, designs, clean_refusals] if clean_refusals else [window, designs]
    digest = hashlib.sha256(
        json.dumps(digest_input, sort_keys=True, separators=(",", ":")).encode("utf-8")
    ).hexdigest()
    body = {
        "schema": 1,
        # Rises with time, so a client that keeps manifests never takes a newer one for a rollback.
        "serial": int(now_ms),
        "generatedAtEpochMs": int(now_ms),
        "expiresAtEpochMs": int(now_ms) + MANIFEST_TTL_SECONDS * 1000,
        "ttlSeconds": MANIFEST_REFRESH_SECONDS,
        "designs": designs,
    }
    if clean_refusals:
        body["refusals"] = clean_refusals
    return json.dumps(body, separators=(",", ":")).encode("utf-8"), f'"{digest}"'


def blob_entry(entries, sha):
    """The account's entry for blob [sha], or None: only blobs the account's list names are
    fetched."""
    return next((entry for entry in entries if entry["sha256"] == sha), None)


def blob_ok(entry, data):
    """Whether [data] is [entry]'s blob: its size and its hash."""
    return len(data) == entry["bytes"] and hashlib.sha256(data).hexdigest() == entry["sha256"]


class Rejected(Exception):
    """No link, or the design server refused the linked token (401/403)."""


class Unreachable(Exception):
    """The design server didn't answer usefully: the message says how."""


class AccountCache:
    """The link and the account's design list, kept for LIST_FOR_SECONDS. Each link has its own
    generation: a fetch begun under one link never fills the list, or marks it refused, for the
    next, so a re-link mid-fetch can't serve the previous account's designs."""

    def __init__(self, link=None):
        self.link = link or None
        self.generation = 0
        self.rejected = False
        self._listed = None  # (entries, refusals, time, generation)

    @property
    def refusals(self):
        listed = self._listed
        if listed is None or listed[3] != self.generation:
            return {}
        return listed[1]

    def relink(self, link):
        self.link = link
        self.generation += 1
        self.rejected = False
        self._listed = None

    def keep(self, generation, entries, now, refusals=None):
        """Holds [entries] fetched under link [generation], if that is still the link."""
        if generation == self.generation:
            self._listed = (entries, dict(refusals) if refusals else {}, now, generation)

    async def entries(self, fetch, now, fresh=False):
        """The current link's entries: kept ones while fresh, else `await fetch(token)`. A
        result for a link that changed meanwhile is dropped and the new link asked instead.
        Raises Rejected or Unreachable."""
        for _ in range(3):
            if self.link is None:
                raise Rejected(NOT_LINKED)
            generation, token = self.generation, self.link["token"]
            listed = self._listed
            if (
                not fresh
                and listed is not None
                and listed[3] == generation
                and now - listed[2] < LIST_FOR_SECONDS
            ):
                return listed[0]
            try:
                fetched = await fetch(token)
            except Rejected:
                if generation != self.generation:
                    continue
                self.rejected = True
                raise
            if generation != self.generation:
                continue
            if isinstance(fetched, tuple) and len(fetched) == 2:
                entries, refusals = fetched
            else:
                entries, refusals = fetched, {}
            self.rejected = False
            self.keep(generation, entries, now, refusals=refusals)
            return entries
        raise Unreachable("the linked account changed while its designs were read")
