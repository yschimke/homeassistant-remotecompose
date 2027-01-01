"""What a person's phone can do for an agent, as the Terrazzo app reports it, and the tools that
reach it (docs/architecture/phone-tools.md). Plain data and asyncio only, no Home Assistant imports:
`home-assistant/test/phone_tools_test.py` drives it; `phone_link.py` is the Home Assistant side.

The app finds out by itself what Android lets it reach (other apps' App Functions, AppSearch data
shared with the assistant) and says so in a report while it is connected. Nothing is kept: a phone
that disconnects is gone, with its report and any call still waiting for it. A phone belongs to the
user whose connection reported it, and only that user's conversations see or call it.
"""
import asyncio
import json
import secrets

API_ID = "terrazzo_phone"
API_NAME = "Terrazzo phone"

# How long a tool waits for the phone to answer, inside Home Assistant's own time for a tool call.
CALL_TIMEOUT = 25

# Bounds on a report, which is the app's word: a large phone lists a few hundred functions.
MAX_DEVICES_PER_USER = 8
MAX_FUNCTIONS = 500
MAX_KINDS = 200
MAX_TEXT = 500
MAX_ID = 300
MAX_PARAMETERS = 4000  # one function's parameters, as JSON text
MAX_RESULT = 20000  # one call's result, as JSON text
FOUND = 30  # functions one find_phone_functions answers

# The Android permissions a report may name: what decides whether the phone's functions and
# indexed data are open to the app.
PERMISSIONS = (
    "EXECUTE_APP_FUNCTIONS",
    "EXECUTE_APP_FUNCTIONS_SYSTEM",
    "DISCOVER_APP_FUNCTIONS",
    "READ_ASSISTANT_APP_SEARCH_DATA",
    "READ_GLOBAL_APP_SEARCH_DATA",
    "EXECUTE_APP_ACTION",
)

# How far the app got with one function, as it found out (never guessed here):
CALLABLE = "callable"  # Android answered for it: a call is worth trying
LISTED = "listed"  # the app can see it, but Android refused when asked about it
ACCESS = (CALLABLE, LISTED)

ABILITIES = "phone_abilities"
FIND = "find_phone_functions"
CALL = "call_phone_function"
SEARCH = "search_phone"

_DEVICE = {
    "type": "string",
    "description": "Which phone, by its `device` from phone_abilities. Leave out when there is one.",
}

TOOL_SPECS = (
    {
        "name": ABILITIES,
        "description": (
            "The person's phones connected through the Terrazzo app right now, and what each lets "
            "an agent reach: other apps' functions (Android App Functions) and data apps share "
            "with the assistant (AppSearch). Says what is closed and why. Call this first."
        ),
        "inputSchema": {"type": "object", "properties": {}},
        "annotations": {"readOnlyHint": True, "openWorldHint": False},
    },
    {
        "name": FIND,
        "description": (
            "Functions other apps on the phone offer, with their parameters. Filter by words "
            "(`query`) or by app (`package`). `access` says whether a call can work: `callable`, "
            "or `listed` when Android shows the function but refuses the app."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "query": {"type": "string", "description": "Words to look for in names and descriptions."},
                "package": {"type": "string", "description": "One app's package name."},
                "device": _DEVICE,
            },
        },
        "annotations": {"readOnlyHint": True, "openWorldHint": False},
    },
    {
        "name": CALL,
        "description": (
            "Runs one function of an app on the phone and returns its result. Use `package` and "
            "`function` exactly as find_phone_functions gives them. The phone decides: it runs "
            "functions that only read, and refuses one that changes something unless the person "
            "allowed it there."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "package": {"type": "string", "description": "The app's package name."},
                "function": {"type": "string", "description": "The function's id."},
                "arguments": {"type": "object", "description": "The function's parameters, by name."},
                "device": _DEVICE,
            },
            "required": ["package", "function"],
        },
        "annotations": {"readOnlyHint": False, "destructiveHint": False, "openWorldHint": True},
    },
    {
        "name": SEARCH,
        "description": (
            "Searches what apps on the phone have indexed and shared with the assistant "
            "(AppSearch): notes, events, messages, whatever each app chose to share. Empty when "
            "no app shares anything, which phone_abilities says."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "query": {"type": "string", "description": "Words to search for."},
                "device": _DEVICE,
            },
            "required": ["query"],
        },
        "annotations": {"readOnlyHint": True, "openWorldHint": False},
    },
)

TOOL_NAMES = tuple(spec["name"] for spec in TOOL_SPECS)

API_PROMPT = (
    "These tools reach the person's own phone through the Terrazzo app while it is connected. "
    "Call phone_abilities first: most phones let an app see little, and it says what is open. "
    "Say plainly when something is closed rather than trying again."
)


def _text(value, limit=MAX_TEXT):
    return value.strip()[:limit] if isinstance(value, str) else ""


def _count(value):
    return value if isinstance(value, int) and not isinstance(value, bool) and value >= 0 else 0


def _function(raw):
    """One reported function, or None for one without a package and id."""
    if not isinstance(raw, dict):
        return None
    package, function = _text(raw.get("package"), MAX_ID), _text(raw.get("id"), MAX_ID)
    if not package or not function:
        return None
    cleaned = {
        "package": package,
        "id": function,
        "access": raw.get("access") if raw.get("access") in ACCESS else LISTED,
        # Whether it only reads, as far as the phone can tell; unknown counts as a change.
        "reads": raw.get("reads") is True,
    }
    if description := _text(raw.get("description")):
        cleaned["description"] = description
    if reason := _text(raw.get("refused")):
        cleaned["refused"] = reason
    parameters = raw.get("parameters")
    if isinstance(parameters, (dict, list)) and parameters:
        try:
            if len(json.dumps(parameters)) <= MAX_PARAMETERS:
                cleaned["parameters"] = parameters
        except (TypeError, ValueError):
            pass
    return cleaned


def _kind(raw):
    if not isinstance(raw, dict):
        return None
    package, kind = _text(raw.get("package"), MAX_ID), _text(raw.get("type"), MAX_ID)
    if not package or not kind:
        return None
    return {"package": package, "type": kind, "count": _count(raw.get("count"))}


def clean_report(raw):
    """[raw], the app's report, as the fields this module knows, each bounded. Anything else in it
    is dropped; a field that is missing or of the wrong type reads as closed."""
    raw = raw if isinstance(raw, dict) else {}
    permissions = raw.get("permissions") if isinstance(raw.get("permissions"), dict) else {}
    functions = raw.get("app_functions") if isinstance(raw.get("app_functions"), dict) else {}
    search = raw.get("app_search") if isinstance(raw.get("app_search"), dict) else {}
    listed, seen = [], set()
    for one in functions.get("functions") if isinstance(functions.get("functions"), list) else []:
        cleaned = _function(one)
        if cleaned is None or (cleaned["package"], cleaned["id"]) in seen:
            continue
        seen.add((cleaned["package"], cleaned["id"]))
        listed.append(cleaned)
        if len(listed) == MAX_FUNCTIONS:
            break
    kinds = [k for k in map(_kind, search.get("kinds") if isinstance(search.get("kinds"), list) else []) if k]
    return {
        "platform": _text(raw.get("platform"), 32) or "android",
        "sdk": _count(raw.get("sdk")),
        "assistant_role": raw.get("assistant_role") is True,
        # Whether the app could be made the default assistant at all (Android's own rule).
        "assistant_eligible": raw.get("assistant_eligible") is True,
        "permissions": {name: permissions.get(name) is True for name in PERMISSIONS},
        "app_functions": {
            "supported": functions.get("supported") is True,
            "allowed_here": functions.get("allowed_here") is True,
            "functions": listed,
        },
        "app_search": {
            "supported": search.get("supported") is True,
            "kinds": kinds[:MAX_KINDS],
        },
    }


def closed(report):
    """Why parts of [report]'s phone are closed to the app, in words an agent can pass on."""
    notes = []
    functions = report["app_functions"]
    callable_ = [f for f in functions["functions"] if f["access"] == CALLABLE]
    if not functions["supported"]:
        notes.append("This phone has no App Functions (they need Android 16 or later).")
    elif not functions["allowed_here"]:
        notes.append("Sharing other apps' functions is switched off in Terrazzo's settings on this phone.")
    elif not functions["functions"]:
        notes.append(
            "Android shows Terrazzo no other app's functions: listing them is kept for the "
            "system's own assistant."
        )
    elif not callable_:
        notes.append(
            "Android lists other apps' functions but refuses to run them for Terrazzo: only "
            "agents on the phone maker's allowlist may."
        )
    search = report["app_search"]
    if not search["supported"]:
        notes.append("This phone has no AppSearch.")
    elif not report["permissions"]["READ_ASSISTANT_APP_SEARCH_DATA"]:
        notes.append(
            "Data apps share with the assistant is closed: Terrazzo is not this phone's default "
            "assistant"
            + ("." if report["assistant_eligible"] else ", and this version can't be chosen as one.")
        )
    elif not search["kinds"]:
        notes.append("Terrazzo may read what apps share with the assistant, but no app shares anything.")
    return notes


class PhoneError(Exception):
    """A refusal a tool answers as `{"error": …}`."""


class Link:
    """One connected phone: whose it is, its report, and how to reach it."""

    def __init__(self, user_id, device_id, name, report, send):
        self.user_id = user_id
        self.device_id = device_id
        self.name = name
        self.report = report
        self.send = send


class Phones:
    """The phones connected now, and the calls waiting for one to answer."""

    def __init__(self, timeout=CALL_TIMEOUT):
        self._links = {}  # (user_id, device_id) -> Link
        self._waiting = {}  # call_id -> (Link, Future)
        self._timeout = timeout

    def connect(self, user_id, device_id, name, report, send):
        """A phone of [user_id]'s, with its [report] and [send] (one event to the app). Takes the
        place of an earlier connection of the same device, whose calls fail."""
        key = (user_id, device_id)
        if key not in self._links and len(self.of(user_id)) >= MAX_DEVICES_PER_USER:
            raise PhoneError("Too many phones connected for this user")
        if earlier := self._links.get(key):
            self._drop(earlier)
        link = Link(user_id, device_id, _text(name, 80) or "Phone", clean_report(report), send)
        self._links[key] = link
        return link

    def disconnect(self, link):
        """[link]'s connection ended. A newer connection of the same device stays."""
        if self._links.get((link.user_id, link.device_id)) is link:
            del self._links[(link.user_id, link.device_id)]
        self._drop(link)

    def _drop(self, link):
        for call_id, (waiting_on, future) in list(self._waiting.items()):
            if waiting_on is link:
                del self._waiting[call_id]
                if not future.done():
                    future.set_exception(PhoneError("The phone disconnected before it answered"))

    def of(self, user_id):
        return [link for (owner, _), link in self._links.items() if owner == user_id]

    def _pick(self, user_id, device):
        links = self.of(user_id)
        if not links:
            raise PhoneError(
                "No phone is connected: the Terrazzo app must be open on it, signed in as this "
                "user, with phone tools on in its settings"
            )
        device = _text(device, MAX_ID)
        if device:
            for link in links:
                if link.device_id == device:
                    return link
            raise PhoneError(f"No connected phone {device}; see phone_abilities")
        if len(links) > 1:
            raise PhoneError("More than one phone is connected: name one with `device`")
        return links[0]

    def abilities(self, user_id):
        """`phone_abilities`: each connected phone, in counts rather than lists."""
        phones = []
        for link in self.of(user_id):
            report = link.report
            functions = report["app_functions"]["functions"]
            apps = {}
            for function in functions:
                app = apps.setdefault(function["package"], {"package": function["package"], "functions": 0, "callable": 0})
                app["functions"] += 1
                app["callable"] += function["access"] == CALLABLE
            phones.append(
                {
                    "device": link.device_id,
                    "name": link.name,
                    "platform": report["platform"],
                    "sdk": report["sdk"],
                    "default_assistant": report["assistant_role"],
                    "app_functions": {
                        "supported": report["app_functions"]["supported"],
                        "functions": len(functions),
                        "callable": sum(f["access"] == CALLABLE for f in functions),
                        "apps": sorted(apps.values(), key=lambda a: a["package"]),
                    },
                    "app_search": {
                        "readable": report["permissions"]["READ_ASSISTANT_APP_SEARCH_DATA"],
                        "kinds": report["app_search"]["kinds"],
                    },
                    "closed": closed(report),
                }
            )
        if not phones:
            return {
                "phones": [],
                "note": "No phone is connected. The Terrazzo app must be open on it, signed in as "
                "this user, with phone tools on in its settings.",
            }
        return {"phones": phones}

    def find(self, user_id, arguments):
        """`find_phone_functions`: the functions matching every word of `query`, callable first."""
        link = self._pick(user_id, arguments.get("device"))
        words = _text(arguments.get("query")).casefold().split()
        package = _text(arguments.get("package"), MAX_ID)
        matches = []
        for function in link.report["app_functions"]["functions"]:
            if package and function["package"] != package:
                continue
            text = " ".join((function["package"], function["id"], function.get("description", ""))).casefold()
            if all(word in text for word in words):
                matches.append(function)
        matches.sort(key=lambda f: (f["access"] != CALLABLE, f["package"], f["id"]))
        answer = {"device": link.device_id, "functions": matches[:FOUND]}
        if len(matches) > FOUND:
            answer["more"] = len(matches) - FOUND
        if not matches and (notes := closed(link.report)):
            answer["closed"] = notes
        return answer

    async def call(self, user_id, arguments):
        """`call_phone_function`: asks the phone to run it and waits for its answer."""
        link = self._pick(user_id, arguments.get("device"))
        package, function = _text(arguments.get("package"), MAX_ID), _text(arguments.get("function"), MAX_ID)
        known = next(
            (f for f in link.report["app_functions"]["functions"] if f["package"] == package and f["id"] == function),
            None,
        )
        if known is None:
            raise PhoneError(f"The phone lists no function {function} in {package}; use find_phone_functions")
        if known["access"] != CALLABLE:
            raise PhoneError(
                known.get("refused")
                or "Android lists this function but refuses to run it for Terrazzo (it is not on the phone's allowlist of agents)"
            )
        parameters = arguments.get("arguments")
        return await self._ask(
            link,
            {
                "kind": "function",
                "package": package,
                "function": function,
                "arguments": parameters if isinstance(parameters, dict) else {},
            },
        )

    async def search(self, user_id, arguments):
        """`search_phone`: an AppSearch query on the phone, over what apps share with the assistant."""
        link = self._pick(user_id, arguments.get("device"))
        query = _text(arguments.get("query"))
        if not query:
            raise PhoneError("search_phone needs a query")
        if not link.report["permissions"]["READ_ASSISTANT_APP_SEARCH_DATA"]:
            raise PhoneError(
                next(
                    (n for n in closed(link.report) if "assistant" in n or "AppSearch" in n),
                    "Data apps share with the assistant is closed on this phone",
                )
            )
        return await self._ask(link, {"kind": "search", "query": query})

    async def _ask(self, link, request):
        call_id = secrets.token_urlsafe(12)
        future = asyncio.get_running_loop().create_future()
        self._waiting[call_id] = (link, future)
        try:
            link.send({"type": "call", "call_id": call_id, **request})
            return await asyncio.wait_for(future, self._timeout)
        except asyncio.TimeoutError:
            raise PhoneError("The phone didn't answer in time") from None
        finally:
            self._waiting.pop(call_id, None)

    def answer(self, user_id, device_id, call_id, result=None, error=None):
        """The phone's answer to [call_id]; False when nothing waits for it from that phone."""
        link, future = self._waiting.get(call_id, (None, None))
        if link is None or link.user_id != user_id or link.device_id != device_id or future.done():
            return False
        if error:
            future.set_exception(PhoneError(_text(error) or "The phone refused"))
            return True
        try:
            text = json.dumps(result, ensure_ascii=False, separators=(",", ":"))
            too_long = len(text) > MAX_RESULT
        except (TypeError, ValueError):
            future.set_exception(PhoneError("The phone's answer wasn't JSON"))
            return True
        if too_long:
            future.set_exception(PhoneError("The function's result is too long to pass on"))
        else:
            future.set_result(result)
        return True


async def call(phones, user_id, name, arguments):
    """Runs tool [name] for [user_id]: its result, or `{"error": …}` for a refusal, which goes back
    to the model as text so it can say why or correct itself."""
    arguments = arguments if isinstance(arguments, dict) else {}
    try:
        if name == ABILITIES:
            return phones.abilities(user_id)
        if name == FIND:
            return phones.find(user_id, arguments)
        if name == CALL:
            return {"result": await phones.call(user_id, arguments)}
        if name == SEARCH:
            return await phones.search(user_id, arguments)
    except PhoneError as refused:
        return {"error": str(refused)}
    return {"error": f"No tool {name}"}
