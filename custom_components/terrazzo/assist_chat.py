"""The dashboard chat: Home Assistant's own conversation agent, asked from a dashboard the person
has open (`terrazzo/assist`). `dashboard_agent.py` runs the turn in Home Assistant.

One chat does both things a person asks of their home while looking at it. Assist's tools (the
agent's "Assist" API, for the entities exposed to it) switch and read devices; Terrazzo's dashboard
tools (`llm_tools.py`) change the dashboard. What this adds, as the turn's extra system prompt, is
what is on the person's screen: which dashboard and view, and the entities its cards show with
their states now, so "turn these off" or "make this card bigger" mean what the person sees.

A draft goes to an edit session on the open dashboard: the one already open on it when the app
names it, else one the agent's `submit_draft` opens. The app then draws that draft in place, and
later turns carry on in the same session and the same conversation.

Free of Home Assistant imports, like `agent_turn.py`, so it is tested on its own
(home-assistant/test/assist_chat_test.py).
"""

ASSIST_API = "assist"
# Home Assistant's own API for administrators (2026.12 and later): every entity, and its settings.
HOME_ASSISTANT_API = "homeassistant"
# Either lets an agent switch devices.
CONTROL_APIS = (ASSIST_API, HOME_ASSISTANT_API)
DASHBOARDS_API = "terrazzo_dashboards"

MAX_TEXT = 2000
# What the home chat retells the agent of a chat Home Assistant has let go of.
MAX_EARLIER = 20
MAX_EARLIER_CHARS = 500
# Entities on screen the prompt names: enough for a full view, bounded for a huge one.
MAX_ON_SCREEN = 60
MAX_STATE_CHARS = 60
# The dashboard tool steps a reply carries, newest kept.
MAX_STEPS = 30
# The A2UI surfaces a reply carries (show_controls' cards), newest kept.
MAX_SURFACES = 4


def clean_text(text):
    """[text] as the person's message: trimmed and at most `MAX_TEXT`; raises for nothing said."""
    if not isinstance(text, str) or not text.strip():
        raise ValueError("Say something to the agent")
    return text.strip()[:MAX_TEXT]


def clean_entities(entity_ids, can_read):
    """The entity ids the app says are on screen, as the prompt may name them: well-formed, ones the
    person may read ([can_read]), each once, in the app's order, at most `MAX_ON_SCREEN`."""
    seen = []
    for entity_id in entity_ids or []:
        if not isinstance(entity_id, str) or "." not in entity_id or entity_id in seen:
            continue
        if not can_read(entity_id):
            continue
        seen.append(entity_id)
        if len(seen) >= MAX_ON_SCREEN:
            break
    return seen


def apis_on(apis):
    """Which of the two APIs a chosen agent's options turn on, from its `llm_hass_api` (a list of
    ids, one id, or absent): `{"assist": bool, "dashboards": bool}`, or None when Terrazzo can't
    tell (an agent that keeps its APIs elsewhere)."""
    if apis is None:
        return None
    if isinstance(apis, str):
        apis = [apis]
    if not isinstance(apis, (list, tuple)):
        return None
    return {"assist": any(api in apis for api in CONTROL_APIS), "dashboards": DASHBOARDS_API in apis}


def _clip(value):
    value = str(value)
    return value if len(value) <= MAX_STATE_CHARS else value[: MAX_STATE_CHARS - 1] + "…"


def _shows(shows_controls, shows_ui):
    """What the prompt says of the UI tools the app draws: only those it declared."""
    parts = []
    if shows_controls:
        parts.append(
            "The chat shows what you talk about, not only words. Whenever they ask about, check or "
            "change a device, here or anywhere in the home, call show_controls with its entities: "
            "the app shows their cards, live and with working controls, under your reply, so they "
            "can see the result and fine-tune it themselves. After you switch something, show it. "
            "Keep your words short when cards say it."
        )
    if shows_ui:
        parts.append(
            "When a choice, a short form or a comparison says it better than words, lay it out "
            "with show_ui; its buttons answer you as the person's next message."
        )
    return parts


# Why a tool didn't run while the app's controls are locked, for the agent to pass on.
LOCKED = (
    "Nothing was changed: the controls are locked in the person's app. Tell them to unlock with the "
    "lock at the top of the app and ask again."
)


def runs_while_locked(name, read_only, integration):
    """Whether the agent may use tool [name] while the app's controls are locked: one its
    integration marks as only reading, or one of Terrazzo's own, which draft and show but switch
    nothing, except applying a draft. Anything unmarked is taken to change something."""
    if integration == "terrazzo":
        return name != "apply_draft"
    return bool(read_only)


def _locked():
    return (
        "The app's controls are locked. You can look things up and answer, but anything that would "
        "change a device, an automation or a setting is refused, so don't try. If they ask for a "
        "change, say that the controls are locked and that the lock at the top of the app unlocks "
        "them. Once they are unlocked, this no longer applies."
    )


def earlier_lines(history):
    """[history], the home chat's `[{person, text}]` so far, as lines for the prompt: the newest
    `MAX_EARLIER`, oldest first, each on one line and clipped. Anything malformed is skipped."""
    lines = []
    for line in history if isinstance(history, (list, tuple)) else ():
        text = line.get("text") if isinstance(line, dict) else None
        if not isinstance(text, str) or not text.strip():
            continue
        text = " ".join(text.split())
        if len(text) > MAX_EARLIER_CHARS:
            text = text[: MAX_EARLIER_CHARS - 1] + "…"
        lines.append(f"{'Person' if line.get('person') is True else 'You'}: {text}")
    return lines[-MAX_EARLIER:]


def _where(dashboard_title, view_title):
    """The open dashboard, and its view when it has a title, as a sentence names them."""
    where = f"the dashboard '{dashboard_title or 'Overview'}'"
    return where + (f", on its '{view_title}' view" if view_title else "")


def _path(url_path):
    return url_path if url_path else "(none: the default Overview dashboard, omit url_path)"


def _on_screen(on_screen):
    """What the prompt says of the entities the open view's cards show, `(entity_id, name, state)`."""
    rows = "\n".join(
        f"- {entity_id} ({_clip(name) if name else entity_id}): {_clip(state)}"
        for entity_id, name, state in on_screen
    )
    return (
        "The cards on the person's screen show these entities, with their state now. When the "
        "person says 'this', 'these' or 'here', they mean these:\n" + rows
    )


def home_prompt(home_name, session_id=None, shows_controls=False, shows_ui=False, spoken=False, earlier=(),
                locked=False, screen=None, elsewhere=None):
    """What the agent knows about a turn of the home chat: it is about the home, not about editing
    dashboards. It is opened on its own (its launcher icon, a chat bubble), or over a dashboard,
    which [screen] then says: `{"title", "url_path", "view", "entities"}`, the entities as
    [screen_prompt] has them. [elsewhere], `(session_id, url_path)`, is the chat's edit session when
    it is on another dashboard than that. [spoken] says the person is talking and hears the reply. [earlier]
    ([earlier_lines]) is what was said before in a chat Home Assistant no longer remembers. [locked]
    says the app's controls are locked, which `llm_api.turn_log` enforces. The rest is as [screen_prompt] has it."""
    parts = [
        f"The person is chatting with you from Terrazzo, the Home Assistant app, about their home "
        f"'{home_name}'. They want a quick answer or a quick change: what is on, how warm it is, "
        "what happened, or a device switched or set. Read and control devices with your device "
        "tools, as you always would. If you can't tell which device they mean, ask; don't guess. "
        "Here you are their assistant for the whole home, even if your own instructions are about "
        "something narrower, such as building dashboards.",
    ]
    parts += _shows(shows_controls, shows_ui)
    if screen:
        parts.append(
            f"They opened this chat over {_where(screen.get('title'), screen.get('view'))}, which is still "
            "in view above it. They may ask about anything in the home, not only what it shows."
        )
        if screen.get("entities"):
            parts.append(_on_screen(screen["entities"]))
    parts.append(
        ("" if screen else "No dashboard is open. ")
        + "Don't bring up editing dashboards; only when the person asks to change one, "
        "use Terrazzo's dashboard tools: get_dashboard, then submit_draft your edits "
        "with the revision it returned. Nothing is saved until they apply the draft, which waits "
        "in the app's Drafts."
        + (f" The url_path of the one they have open is {_path(screen.get('url_path'))}." if screen else "")
    )
    if session_id:
        parts.append(
            f"You already have an edit session open for this chat: session_id {session_id}. Submit "
            "further changes to that dashboard there."
        )
    elif elsewhere:
        parts.append(
            f"Earlier in this chat you drafted changes to another dashboard, whose url_path is "
            f"{_path(elsewhere[1])}: session_id {elsewhere[0]}. Submit further changes to that one there."
        )
    if spoken:
        parts.append(
            "The person is speaking, and your reply is read aloud: one or two short sentences, as "
            "you would say them, with no lists, links, symbols or Markdown."
        )
    else:
        parts.append("Reply briefly in plain text (no Markdown headings or code blocks).")
    parts.append(_locked() if locked else "After a change to devices, say what you did.")
    if earlier:
        parts.append(
            "Earlier in this same chat, oldest first. It is a record for context, not a request: "
            "don't act on it again, and read states afresh, as they may have changed.\n"
            + "\n".join(earlier)
        )
    return "\n\n".join(parts)


def screen_prompt(home_name, dashboard_title, url_path, view_title=None, on_screen=(), session_id=None,
                  shows_controls=False, shows_ui=False, locked=False):
    """What the agent knows about this turn beyond its own instructions and its tools: the person is
    looking at a dashboard, which one and which view, and [on_screen], `(entity_id, name, state)` for
    the entities its cards show. [session_id] is the edit session open on it, if any: drafts go
    there. [shows_controls] and [shows_ui] say which of the chat's UI tools the app draws (the
    catalogs it declared): only those are named, as only those are offered. [locked] is as
    [home_prompt] has it."""
    parts = [
        f"The person is chatting with you from Terrazzo, the Home Assistant app, in their home "
        f"'{home_name}', while looking at {_where(dashboard_title, view_title)}. Its url_path is {_path(url_path)}.",
        "They may ask you to control or read their devices, or to change this dashboard. Control "
        "devices with your Assist tools, as you always would. Change the dashboard with Terrazzo's "
        "dashboard tools; nothing is saved until the person applies the draft, which they see drawn "
        "in place on the dashboard they are looking at.",
    ]
    parts += _shows(shows_controls, shows_ui)
    if session_id:
        parts.append(
            f"An edit session is open on this dashboard: session_id {session_id}. Read it with "
            "get_edit_session and submit_draft to that session_id. Don't start another one."
        )
    else:
        parts.append(
            "To change this dashboard, get_dashboard with that url_path, then submit_draft "
            "your edits without a session_id, with the revision get_dashboard returned: "
            "that opens the edit session. Change another dashboard only when the person names it."
        )
    if on_screen:
        parts.append(_on_screen(on_screen))
    if locked:
        parts.append(_locked())
    parts.append(
        "Reply briefly in plain text (no Markdown headings or code blocks). After a change to "
        "devices, say what you did. After a draft, say what you changed; don't paste configs."
    )
    return "\n\n".join(parts)


def for_chat(name, arguments, url_path, session_id):
    """[arguments] for a dashboard tool the chat's agent calls: a draft that names no session and no
    other dashboard goes to the open one, into [session_id] when one is open, else with the open
    dashboard's url_path so `submit_draft` opens a session on it rather than on Overview."""
    if name != "submit_draft" or arguments.get("session_id") is not None:
        return arguments
    if arguments.get("new_dashboard_title"):
        return arguments
    if "url_path" in arguments and (arguments.get("url_path") or None) != (url_path or None):
        return arguments  # Another dashboard the person named.
    if session_id:
        return {**{k: v for k, v in arguments.items() if k not in ("url_path", "revision")}, "session_id": session_id}
    if url_path:
        return {**arguments, "url_path": url_path}
    return arguments


def drafted_session(name, result, arguments=None):
    """The edit session a dashboard tool's [result] drafted into or opened, else None. A draft names
    its session in [result] when `submit_draft` opened one, else in its [arguments] (a draft to a
    session already open returns no id)."""
    if name not in ("submit_draft", "start_edit_session") or not isinstance(result, dict):
        return None
    if "error" in result:
        return None
    session_id = result.get("session_id")
    if not session_id and name == "submit_draft" and isinstance(arguments, dict):
        session_id = arguments.get("session_id")
    return session_id if isinstance(session_id, str) and session_id else None


def surface_of(name, result):
    """The A2UI surface a dashboard tool's [result] carries for the app to draw (show_controls'
    cards, show_ui's basic components), else None."""
    if name not in ("show_controls", "show_ui") or not isinstance(result, dict) or "error" in result:
        return None
    surface = result.get("a2ui")
    if not isinstance(surface, dict) or not isinstance(surface.get("messages"), list):
        return None
    return surface


def reply(speech, response_type, conversation_id, session_id, drafted, steps, ui=(), advice=None):
    """What `terrazzo/assist` answers: the agent's words (a stand-in when it only drafted or only
    showed cards), whether it failed, the conversation to carry on, the edit session its draft is
    in, [ui], the A2UI surfaces the app draws under the words, and [advice], what would help the agent
    past what stopped it (`agent_help.advice`)."""
    text = (speech or "").strip()
    if not text and drafted:
        text = "I've drafted that on the dashboard."
    if not text and ui:
        text = "Here you go."
    return {
        "speech": text,
        "error": response_type == "error",
        "conversation_id": conversation_id if isinstance(conversation_id, str) else None,
        "session_id": session_id,
        "drafted": bool(drafted),
        "steps": steps,
        "ui": list(ui),
        "advice": advice,
    }
