"""Which add-on is the private card design server, and what the app may ask it through Home Assistant.

Plain data in and out (nothing from HA), so the rules are tested without it; `design_server.py`
does the I/O. The add-on is design-server/addon in this repository.
"""
import re

# Installed from a repository the Supervisor names it `<repository hash>_card_designs`; installed
# as a local add-on, `local_card_designs`.
ADDON_SLUG = "card_designs"
# The add-on's ingress port, where its nginx splits the design server from UI Builder.
ADDON_PORT = 8099
# Where the app reaches the design server, signed in with its own Home Assistant token.
DESIGNS_URL = "/api/terrazzo/designs"

# The design server's app API: the library, resolving a card's design, Card Studio's drafts and the
# person's own designs. Never UI Builder and never a page: those are for a browser, through the
# admin-only ingress panel.
APP_PATHS = ("designs/v1/", "api/cards/resolve", "api/custom-cards/", "api/studio/", "api/my/")

# Where a one-time link (`terrazzo/design_server/open`) signs a browser in to the add-on's ingress.
OPEN_URL = "/api/terrazzo/designs-open"
# The pages such a link may open: a UI Builder design, a Card Studio handoff, the person's designs.
PAGE_PATHS = ("ui-builder/", "studio/", "my")

# Request headers the app's call carries on to the design server. The rest are Home Assistant's,
# or are set below.
FORWARDED_REQUEST = ("accept", "authorization", "content-type", "if-none-match", "if-modified-since")
# Response headers the app gets back.
FORWARDED_RESPONSE = (
    "cache-control",
    "content-type",
    "etag",
    "last-modified",
    "location",
)


def find_addon(addons):
    """The card design add-on among the Supervisor's `GET /addons` list, or None. Started ones
    first, since one copy may be installed from a repository and another locally."""
    candidates = [
        addon
        for addon in addons
        if addon.get("slug") == ADDON_SLUG or str(addon.get("slug", "")).endswith("_" + ADDON_SLUG)
    ]
    candidates.sort(key=lambda addon: addon.get("state") != "started")
    return candidates[0] if candidates else None


def app_path(path):
    """[path] (after DESIGNS_URL) when the app may ask for it, else None."""
    return _under(path, APP_PATHS)


# Endpoints that create/mutate designs, mint device tokens, or drive Card Studio require a Home
# Assistant administrator (matching the add-on's `panel_admin: true`). Read-only library fetches
# (`designs/v1/`) and card resolution (`POST api/cards/resolve`) stay available to signed-in users.
ADMIN_PATHS = ("api/custom-cards/", "api/studio/", "api/my/")


def requires_admin(path, method="GET"):
    """True when forwarding [method] [path] (already normalised by app_path) needs an HA admin."""
    if _under(path, ADMIN_PATHS) is not None:
        return True
    upper = (method or "GET").upper()
    if path == "api/cards/resolve" and upper == "POST":
        return False
    return upper not in ("GET", "HEAD")


def page_path(path):
    """[path] (a design server page, as its API names one: `/ui-builder/<id>`) when a one-time
    link may open it, else None."""
    return _under(path, PAGE_PATHS)


# The root ingress serves the add-on under: `/api/hassio_ingress/<token>`, a token_urlsafe.
_INGRESS_ROOT = re.compile(r"(/api/hassio_ingress/[A-Za-z0-9_-]+)(?:/|$)")


def ingress_root(info):
    """Where ingress serves the add-on's root (`/api/hassio_ingress/<token>`, no trailing slash),
    from its Supervisor info, or None when it has no ingress.

    Not `ingress_url`: that is the panel's entry page, the root plus the add-on's `ingress_entry`
    option (`/designs` for this add-on, the design server's front page), with a doubled slash
    between them. The Supervisor's `ingress_entry` field is the root itself."""
    for key in ("ingress_entry", "ingress_url"):
        found = _INGRESS_ROOT.match(str(info.get(key) or ""))
        if found:
            return found.group(1)
    return None


def page_url(info, path):
    """Where a browser opens the add-on's page [path] (as page_path returned it) through ingress,
    or None when the add-on has no ingress."""
    root = ingress_root(info)
    return None if root is None else f"{root}/{path}"


def _under(path, prefixes):
    """[path] without its leading slash when it is one of [prefixes] or under one. Dot segments,
    backslashes, percent-escapes (none of these paths has one), queries and fragments are refused,
    so a path can't climb out of the prefixes however it is decoded."""
    path = path.lstrip("/")
    segments = path.split("/")
    if any(c in path for c in "\\%?#") or any(segment in (".", "..") for segment in segments):
        return None
    if any(path == prefix.rstrip("/") or path.startswith(prefix) for prefix in prefixes):
        return path
    return None


def upstream_headers(headers, username, host):
    """The headers a call to the design server carries: the app's own (its token among them, which
    the add-on checks with Core), who the person is, and where the design server is reached, so its
    redirects and links come back under DESIGNS_URL. Whatever the app sent for those is replaced."""
    out = {name: value for name, value in headers.items() if name.lower() in FORWARDED_REQUEST}
    out["X-Ingress-Path"] = DESIGNS_URL
    out["X-Forwarded-Host"] = host
    if username:
        out["X-Remote-User-Name"] = username
    return out


def downstream_headers(headers):
    """The design server's response headers the app sees."""
    return {name: value for name, value in headers.items() if name.lower() in FORWARDED_RESPONSE}


# How Home Assistant itself reaches the add-on as one of its people, for an agent's tool call
# (`design_server.async_as_user`): through the Supervisor's ingress gateway, the admin-only panel's
# own way in, with an ingress session the Supervisor made for that person. The gateway names them
# (X-Remote-User-Name) and refuses anyone but an administrator for an admin-only panel; nginx trusts
# it as it trusts every ingress request. No Home Assistant token is made or sent.
INGRESS_COOKIE = "ingress_session"
_INGRESS_PREFIX = "/api/hassio_ingress/"


def ingress_token(info):
    """The add-on's ingress token from its Supervisor info (`ingress_entry`, else `ingress_url`:
    `/api/hassio_ingress/<token>/…`), or None when it has no ingress."""
    for field in ("ingress_entry", "ingress_url"):
        value = info.get(field) if isinstance(info, dict) else None
        if isinstance(value, str) and value.startswith(_INGRESS_PREFIX):
            token = value[len(_INGRESS_PREFIX):].split("/", 1)[0]
            if token and all(c.isalnum() or c in "-_" for c in token):
                return token
    return None


def ingress_request(info, session, path):
    """Where on the Supervisor a call to the add-on's [path] (one of APP_PATHS) goes through ingress
    in [session], and its headers: `(supervisor path, headers)`, or None when [path] isn't the app
    API or the add-on has no ingress. Only the session cookie is sent: who the person is, the
    gateway says itself."""
    path = app_path(path)
    token = ingress_token(info)
    if path is None or token is None or not session:
        return None
    return (
        f"/ingress/{token}/{path}",
        {
            "Cookie": f"{INGRESS_COOKIE}={session}",
            "X-Ingress-Path": _INGRESS_PREFIX + token,
            "Content-Type": "application/json",
            "Accept": "application/json",
        },
    )
