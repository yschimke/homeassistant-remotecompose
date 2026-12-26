"""The conversation agent that answers edit sessions: one of Home Assistant's own, chosen in the
integration's options (`agent`), with the "Terrazzo dashboards" LLM API on in its own options.

Every edit session then gets an answer from it: a new session a first turn, each note the person
leaves another. A turn is one `conversation.async_converse` call as the person who started the
session (their context, so the dashboard tools run with their permissions only), told which session
it answers and the exchange so far (`agent_turn.py`). What it says is posted as the agent's message,
and each dashboard tool it calls is a step in the chat (`llm_api.TURN`). Like any agent it only
drafts: a person applies. Clients learn whether an agent answers, and its name, from
`terrazzo/agent/info`; the provider and its key stay in that agent's own integration.
"""
import asyncio
import copy
import logging
import time
from dataclasses import dataclass

import voluptuous as vol
from homeassistant.auth.permissions.const import POLICY_READ
from homeassistant.components import conversation, websocket_api
from homeassistant.config_entries import ConfigEntryState
from homeassistant.core import Context, callback
from homeassistant.exceptions import HomeAssistantError
from homeassistant.helpers import entity_registry as er
from homeassistant.helpers import intent
from homeassistant.helpers import issue_registry as ir
from homeassistant.helpers import llm
from homeassistant.helpers.chat_session import DATA_CHAT_SESSION
from homeassistant.helpers.dispatcher import async_dispatcher_connect

from . import (
    agent_help,
    agent_memory,
    agent_turn,
    ai_agents,
    assist_chat,
    chat_basic_ui,
    chat_ui,
    edit_sessions,
    edits,
    llm_api,
    llm_tools,
    onboarding,
)
from .const import CONF_AGENT, CONF_STRONG_AGENT, DOMAIN

_LOGGER = logging.getLogger(__name__)


def agent_id(hass, setting_up=None):
    """The chosen agent's id while the entry is loaded and the agent exists, else None. [setting_up]
    is an entry in `async_setup_entry`, read before Home Assistant marks it loaded."""
    for entry in hass.config_entries.async_entries(DOMAIN):
        if entry.state is ConfigEntryState.LOADED or entry is setting_up:
            chosen = entry.options.get(CONF_AGENT) or None
            if chosen and conversation.async_get_agent_info(hass, chosen) is not None:
                return chosen
    return None


def strong_agent_id(hass, chosen):
    """The agent that takes what [chosen] finds too hard, while there is one to talk to; else None."""
    entry = next(iter(hass.config_entries.async_loaded_entries(DOMAIN)), None)
    wanted = entry.options.get(CONF_STRONG_AGENT) if entry is not None else None
    found = next((a for a in ai_agents.async_list(hass) if a.subentry.subentry_id == wanted), None) if wanted else None
    if found is None or found.entity_id == chosen or conversation.async_get_agent_info(hass, found.entity_id) is None:
        return None
    return found.entity_id


def agent_setup(hass, chosen):
    """How [chosen] is set up, as `agent_help.advice` reads it."""
    agent = next((a for a in ai_agents.async_list(hass) if a.entity_id == chosen), None)
    apis = onboarding.api_list(agent.apis) if agent is not None else []
    stronger = agent.stronger if agent is not None else None
    return {
        "name": _agent_name(hass, chosen) or "The agent",
        "model": _agent_model(hass, chosen),
        "path": f"/config/integrations/integration/{agent.entry.domain}" if agent is not None else TERRAZZO_URL,
        "short_answers": agent is not None and agent.short_answers,
        "control": assist_state(hass, chosen),
        "home_tools": assist_chat.HOME_ASSISTANT_API in apis,
        "has_home_tools": agent is not None
        and any(api.id == assist_chat.HOME_ASSISTANT_API for api in llm.async_get_apis(hass)),
        "stronger": stronger[1] if stronger else None,
        "has_stronger": strong_agent_id(hass, chosen) is not None,
    }


# Repairs that walk an administrator through setting the agent up.
ISSUE_MOVED = "agent_moved"  # The built-in agent was on before 0.1.101 and no agent is chosen yet.
ISSUE_NO_TOOLS = "agent_no_tools"  # The chosen agent doesn't have the dashboard tools turned on.
TERRAZZO_URL = "/config/integrations/integration/" + DOMAIN
MY_URL = "https://my.home-assistant.io/redirect/integration/?domain="


def _agent_entry(hass, chosen):
    """The chosen agent's (config entry, its options or its subentry's data, whether that is an AI
    integration's conversation agent), or None for an agent without a config entry."""
    entity = er.async_get(hass).async_get(chosen)
    if entity is None or not entity.config_entry_id:
        return None
    entry = hass.config_entries.async_get_entry(entity.config_entry_id)
    if entry is None:
        return None
    subentry = (getattr(entry, "subentries", None) or {}).get(getattr(entity, "config_subentry_id", None))
    if subentry is not None:
        return entry, subentry.data, subentry.subentry_type == "conversation"
    return entry, entry.options, False


def tools_state(hass, chosen):
    """Whether [chosen] can reach the dashboard tools: True, False, or None when Terrazzo can't tell
    (an agent that keeps its APIs elsewhere, or none at all), which it then leaves to the agent."""
    found = _agent_entry(hass, chosen)
    if found is None:
        return None
    _, options, definite = found
    return agent_turn.tools_on(options.get("llm_hass_api"), definite)


def assist_state(hass, chosen):
    """Whether [chosen] has Assist's tools on too, so the dashboard chat can switch devices: True,
    False, or None when Terrazzo can't tell."""
    found = _agent_entry(hass, chosen)
    if found is None:
        return None
    _, options, definite = found
    apis = options.get("llm_hass_api")
    if apis is None:
        return False if definite else None
    on = assist_chat.apis_on(apis)
    return None if on is None else on["assist"]


def _agent_name(hass, chosen):
    found = conversation.async_get_agent_info(hass, chosen)
    state = hass.states.get(chosen)
    friendly = state.attributes.get("friendly_name") if state is not None else None
    return friendly or (found.name if found is not None else None)


def info(hass, user=None):
    """What a client may know: whether an agent answers edit sessions, which one, its name, and, for
    an administrator, what setting it up still needs (`setup`: "agent" while none is chosen, "tools"
    while the chosen one can't reach the dashboard tools, else None) and where they do that
    (`setup_path`, a path on this Home Assistant). Anyone else gets None for both: they can't change
    it, and the chat itself tells them when the tools are off."""
    admin = user is not None and user.is_admin
    chosen = agent_id(hass)
    found = conversation.async_get_agent_info(hass, chosen) if chosen else None
    if found is None:
        setup = ("agent", TERRAZZO_URL) if admin else (None, None)
        return {"enabled": False, "agent_id": None, "name": None, "setup": setup[0], "setup_path": setup[1]}
    # An agent entity named after its device (most AI integrations) reports its entity id as its
    # name; its state's friendly name is what Home Assistant shows.
    answer = {
        "enabled": True,
        "agent_id": found.id,
        "name": _agent_name(hass, found.id),
        "setup": None,
        "setup_path": None,
        # The dashboard chat (`terrazzo/assist`) is there whenever an agent is; whether it can also
        # switch devices (Assist's tools on the agent) is told to everyone: it changes what the
        # chat offers, not what they may do.
        "chat": True,
        # `terrazzo/assist` takes `home` (a chat about the home with no dashboard open) and
        # `controls_locked`.
        "home_chat": True,
        "assist": assist_state(hass, found.id),
        # What to put right before it gets in the way (`terrazzo/agent/fix`), for an administrator.
        "advice": agent_help.ahead(agent_setup(hass, found.id)) if admin else None,
    }
    if admin and tools_state(hass, found.id) is False:
        entry, _, _ = _agent_entry(hass, found.id)
        answer.update(setup="tools", setup_path="/config/integrations/integration/" + entry.domain)
    return answer


@callback
def async_check(hass, setting_up=None):
    """Raises or clears the setup repairs for how things stand now. Run when the entry loads (with
    [setting_up], the entry not yet marked loaded), when a client asks for the agent, and before each
    turn, so turning the tools on clears the repair the next time anything looks."""
    chosen = agent_id(hass, setting_up)
    if chosen is not None:
        ir.async_delete_issue(hass, DOMAIN, ISSUE_MOVED)
    found = _agent_entry(hass, chosen) if chosen is not None else None
    if found is None or tools_state(hass, chosen) is not False:
        ir.async_delete_issue(hass, DOMAIN, ISSUE_NO_TOOLS)
        return
    entry = found[0]
    ir.async_create_issue(
        hass,
        DOMAIN,
        ISSUE_NO_TOOLS,
        is_fixable=False,
        is_persistent=False,
        severity=ir.IssueSeverity.WARNING,
        translation_key=ISSUE_NO_TOOLS,
        translation_placeholders={"agent": _agent_name(hass, chosen) or chosen, "integration": entry.title},
        learn_more_url=MY_URL + entry.domain,
    )


@callback
def async_moved(hass, provider):
    """From the 1.2 migration: the built-in agent that was on is gone, so a repair says what replaces
    it. It stays until an agent is chosen (`async_check`)."""
    placeholders = agent_turn.moved_placeholders(provider)
    if placeholders is None:
        return
    ir.async_create_issue(
        hass,
        DOMAIN,
        ISSUE_MOVED,
        is_fixable=False,
        is_persistent=True,
        severity=ir.IssueSeverity.WARNING,
        translation_key=ISSUE_MOVED,
        translation_placeholders=placeholders,
        learn_more_url=MY_URL + DOMAIN,
    )


def _agent_model(hass, chosen):
    """The model [chosen] is set to, as its integration stores it (`chat_model`, or Ollama's
    `model`), or None when it doesn't say: an agent on its integration's recommended settings
    keeps no model of its own."""
    found = _agent_entry(hass, chosen)
    if found is None:
        return None
    _, options, _ = found
    model = options.get("chat_model") or options.get("model")
    return model if isinstance(model, str) else None


def client(hass, chosen=None):
    """The dashboard agent as `edit_sessions.agent_client` records it on a session it answers."""
    chosen = chosen or agent_id(hass)
    return edit_sessions.agent_client(
        edit_sessions.HOME_ASSISTANT,
        name=_agent_name(hass, chosen) if chosen else None,
        model=_agent_model(hass, chosen) if chosen else None,
    )


class Turn:
    """One turn's link from the dashboard tools to its session (`llm_api.TURN`): the chat's status
    line before each call, and a step after it."""

    def __init__(self, hass, user, session_id):
        self.hass = hass
        self.user_id = user.id
        self._user = user
        self.session_id = session_id
        self.drafted = False
        # Which agent this is, on the session's presence: the dashboard agent and its model.
        self.client = client(hass)
        # Why this turn may not apply a draft (`agent_turn.apply_refusal`), or None.
        self.apply_refusal = None
        # The agent that takes what this one finds too hard, while this one may pass it on.
        self.stronger = strong_agent_id(hass, agent_id(hass))
        # Why it passed this turn on (`hand_over`), and what it was short of (`explain_limit`).
        self.handed_over = None
        self.need = None

    def helped(self, tool, arguments):
        """The answer to one of `agent_help`'s tools."""
        if tool == agent_help.HAND_OVER:
            if self.stronger is None:
                return {"error": "There is no stronger model to pass this to: finish it yourself."}
            self.handed_over = str(arguments.get("reason") or "").strip()[:500]
            self._status("Passing this to a stronger model")
            return {"handed_over": True, "next": "Reply with just: OK. The stronger model carries on from here."}
        need = arguments.get("need")
        self.need = need if need in agent_help.NEEDS else "other"
        return agent_help.explained(self.need, agent_setup(self.hass, agent_id(self.hass)), self._user.is_admin)

    def prepare(self, tool, arguments):
        """[arguments] as the tool runs them in this turn (`llm_tools.for_turn`)."""
        return llm_tools.for_turn(tool, arguments, self.session_id)

    def _status(self, status):
        try:
            edits.agent_seen(self.hass, self._user, self.session_id, status, self.client)
        except edit_sessions.SessionError:
            pass

    def calling(self, tool, arguments=None):
        if tool in agent_turn.STATUS:
            self._status(agent_turn.STATUS[tool])
        entity_id = (arguments or {}).get("entity_id")
        self.progress(tool=tool, status=agent_turn.STATUS.get(tool), entity_id=entity_id)

    def progress(self, **change):
        """The running turn's `active_turn` (edit_sessions.turn_progress), as the app overlays it."""
        store = edits.edits_of(self.hass)
        try:
            store.changed(store.sessions.turn_progress(self.session_id, edits._now(), **change))
        except edit_sessions.SessionError:
            pass

    def called(self, tool, arguments, result):
        if tool == "submit_draft" and isinstance(result, dict) and "error" not in result:
            self.drafted = True
        store = edits.edits_of(self.hass)
        try:
            store.sessions.agent_step(
                self.session_id, tool, *agent_turn.describe_step(tool, arguments, result), edits._now()
            )
            store.changed(store.sessions.get(self.session_id, edits._now()))
        except edit_sessions.SessionError:
            pass


class ChatTurn(Turn):
    """One turn of the dashboard chat (`terrazzo/assist`): drafts go to the open dashboard's edit
    session ([session_id], or the one the agent's `submit_draft` opens), and each dashboard tool is
    a step both in the chat's reply and, once there is a session, in that session."""

    def __init__(self, hass, user, url_path, session_id=None, catalogs=frozenset()):
        super().__init__(hass, user, session_id)
        # The UI tools the agent is offered (llm_api.py): only those whose catalogs the app said it
        # draws (`a2uiClientCapabilities`, chat_ui.catalogs_of). Saying nothing is text only.
        self.shows_controls = chat_ui.CATALOG_ID in catalogs
        self.shows_ui = chat_basic_ui.BASIC_CATALOG_ID in catalogs
        self.url_path = url_path
        self.steps = []
        # The A2UI surfaces this turn's tools returned, in order: the reply's `ui`.
        self.ui = []

    def prepare(self, tool, arguments):
        return assist_chat.for_chat(tool, arguments, self.url_path, self.session_id)

    def _status(self, status):
        if self.session_id:
            super()._status(status)

    def progress(self, **change):
        if self.session_id:
            super().progress(**change)

    def called(self, tool, arguments, result):
        opened = assist_chat.drafted_session(tool, result, arguments)
        # A draft moves the chat to the session it landed in (another dashboard the person named,
        # a new one); a session merely opened is taken only while the chat has none.
        if opened and (tool == "submit_draft" or self.session_id is None):
            self.session_id = opened
        surface = assist_chat.surface_of(tool, result)
        if surface is not None:
            self.ui.append(surface)
            del self.ui[: -assist_chat.MAX_SURFACES]
        asked, output, ok = agent_turn.describe_step(tool, arguments, result)
        self.steps.append({"tool": tool, "input": asked, "output": output, "ok": ok})
        del self.steps[: -assist_chat.MAX_STEPS]
        if self.session_id:
            super().called(tool, arguments, result)
        elif tool == "submit_draft" and isinstance(result, dict) and "error" not in result:
            self.drafted = True


@dataclass(frozen=True)
class Said:
    """What a turn came to: the agent's words, or why there are none in words the person reads."""

    speech: str
    failed: bool
    conversation_id: str | None
    advice: dict | None = None


async def _ask(hass, turn, agent, user, text, conversation_id, prompt, locked, busy, answer_only=False):
    """One message to [agent]: `(speech, error, conversation id, rounds of tool calls)`, [error] being its
    own words and None when it answered. A service that is only [busy] is asked again."""
    retries = iter(agent_turn.RETRY_DELAYS)
    while True:
        token = llm_api.TURN.set(turn)
        context = Context(user_id=user.id)
        used, result, error = 0, None, None
        try:
            with llm_api.turn_log(hass, conversation_id, context, agent, locked, answer_only) as (talking_in, rounds):
                try:
                    result = await conversation.async_converse(
                        hass,
                        text,
                        talking_in,
                        context,
                        language=hass.config.language,
                        agent_id=agent,
                        extra_system_prompt=prompt,
                    )
                finally:
                    used = rounds.used
        except (HomeAssistantError, ValueError) as failure:
            error = str(failure) or type(failure).__name__
        finally:
            llm_api.TURN.reset(token)
        speech = ""
        if result is not None:
            speech = ((result.response.speech or {}).get("plain") or {}).get("speech") or ""
            conversation_id = getattr(result, "conversation_id", None) or conversation_id
            if result.response.response_type == intent.IntentResponseType.ERROR:
                error = speech or "Unable to get response."
        if error is not None:
            # Never once it drafted, so a retry can't submit a second draft.
            if not turn.drafted and agent_turn.transient(error) and (delay := next(retries, None)) is not None:
                _LOGGER.info("Terrazzo's chat agent %s is busy (%s); trying again in %s s", agent, error, delay)
                busy()
                await asyncio.sleep(delay)
                continue
            _LOGGER.warning("Terrazzo's chat agent %s couldn't answer: %s", agent, error)
        return speech, error, conversation_id, used


async def _talk(hass, turn, chosen, user, text, conversation_id, prompt, locked=False, busy=lambda: None):
    """The person's [text] to the [chosen] agent, seen through to an answer: in parts when it takes more
    rounds of tool calls than Home Assistant allows one message, by the stronger agent when the chosen one
    passes it on or fails at it, and explained by the agent itself when it still fails."""
    prompt += "\n\n" + agent_help.steps_prompt()
    started = time.monotonic()
    agent, asking, part = chosen, text, 1
    while True:
        speech, error, conversation_id, used = await _ask(
            hass, turn, agent, user, asking, conversation_id, prompt, locked, busy
        )
        in_time = time.monotonic() - started < agent_help.MAX_SECONDS
        why = agent_help.cause(error, used) if error is not None else None
        speech, more = agent_help.split_reply(speech)
        handed_over, turn.handed_over = turn.handed_over, None
        if agent == chosen and turn.stronger is not None and (
            handed_over is not None or (in_time and why in agent_help.WORTH_A_STRONGER_MODEL)
        ):
            reason = handed_over or f"it stopped: {agent_help.told(why, agent_turn.plain_failure(error))}"
            agent, turn.stronger = turn.stronger, None
            turn.client = client(hass, agent)
            turn._status("A stronger model is on it")
            asking, part = agent_help.take_over_text(text, reason), 1
            continue
        if (why == agent_help.STEPS or (error is None and more)) and part < agent_help.MAX_PARTS and in_time:
            part += 1
            asking = agent_help.carry_on_text(part)
            continue
        break
    admin = user.is_admin
    setup = agent_setup(hass, chosen)
    if error is None:
        found = agent_help.advice(turn.need, setup) if turn.need else None
        if more:
            speech += "\n\nThere is more to do: say “carry on” and I will."
        return Said(speech, False, conversation_id, agent_help.shown(found, admin) if found and found["label"] else None)
    found = agent_help.shown(agent_help.advice(why, setup), admin)
    speech = agent_help.told(why, agent_turn.plain_failure(error))
    option = found["text"] if found else ""
    explained = ""
    if why not in agent_help.CANT_ASK and in_time:
        explained, failure, conversation_id, _ = await _ask(
            hass, turn, chosen, user, agent_help.explain_text(speech, option), conversation_id, prompt, locked, busy,
            answer_only=True,
        )
        explained = "" if failure is not None else agent_help.split_reply(explained)[0].strip()
    speech = "\n\n".join(words for words in (speech, explained or option) if words)
    return Said(speech, True, conversation_id, found if found and found["label"] else None)


class DashboardAgent:
    """Runs the agent's turns: at most one at a time per session, and again while the person has
    said something the last turn didn't see."""

    def __init__(self, hass):
        self.hass = hass
        self.running = {}
        # Sessions whose running turn the person cancelled: its task ends without a reply.
        self.cancelled = set()

    def cancel(self, user, session_id):
        """Stops [session_id]'s running turn (`terrazzo/edit/cancel`): the overlay goes at once,
        and the notes it was answering count as answered, so it doesn't start again on them."""
        store = edits.edits_of(self.hass)
        edits._visible_session(self.hass, user, session_id)
        session = store.sessions.cancel_turn(session_id, user.id, edits._now())
        running = self.running.get(session_id)
        if running is not None and not running.done():
            self.cancelled.add(session_id)
            running.cancel()
        store.changed(session)
        return session

    @callback
    def changed(self, session_id):
        if agent_id(self.hass) is None:
            return
        running = self.running.get(session_id)
        if running is not None and not running.done():
            return  # The running turn checks again when it ends.
        try:
            session = edits.edits_of(self.hass).sessions.get(session_id, edits._now())
        except edit_sessions.SessionError:
            return
        if not edit_sessions.EditSessions.assistant_pending(session):
            return
        self.running[session_id] = self.hass.async_create_background_task(
            self._run(session_id), f"terrazzo_dashboard_agent_{session_id}"
        )

    async def _run(self, session_id):
        hass = self.hass
        store = edits.edits_of(hass)
        try:
            while True:
                chosen = agent_id(hass)
                if chosen is None:
                    return
                try:
                    session = store.sessions.get(session_id, edits._now())
                except edit_sessions.SessionError:
                    return
                if not edit_sessions.EditSessions.assistant_pending(session):
                    return
                user = await hass.auth.async_get_user(session["created_by"])
                if user is None or not user.is_active:
                    return
                # The turn's text and recap are read before the notes are marked taken.
                session = copy.deepcopy(session)
                store.changed(store.sessions.assistant_started(session_id, edits._now()))
                about = edit_sessions.note_entities(session)
                store.changed(store.sessions.turn_started(session_id, edits._now(), about))
                try:
                    await self._turn(chosen, user, session)
                finally:
                    self._ended(session_id)
        except asyncio.CancelledError:
            if session_id not in self.cancelled:
                raise  # Home Assistant is stopping, not the person.
        finally:
            self.cancelled.discard(session_id)
            # No await between the last check above and this: a note can't slip in unanswered.
            self.running.pop(session_id, None)

    async def _turn(self, chosen, user, session):
        hass = self.hass
        session_id = session["id"]
        async_check(hass)
        if tools_state(hass, chosen) is False:
            # Without the tools a turn could only fail: say how to turn them on instead.
            reply = agent_turn.no_tools_reply(_agent_name(hass, chosen))
            self._failed(session_id, reply)
            self._post(user, session_id, reply)
            return
        turn = Turn(hass, user, session_id)
        # A turn answering someone else's note must not apply as this session's starter.
        turn.apply_refusal = agent_turn.apply_refusal(session)
        turn._status("Thinking")
        # Carry on the last turn's conversation while Home Assistant keeps it (the provider can
        # reuse its prompt cache); after that, a new one, with the recap as its memory.
        warm = edit_sessions.warm_conversation(session, edits._now())
        house_notes = await agent_memory.async_notes(hass, session.get("url_path"))

        def busy():
            turn._status("The assistant is busy; trying again")
            turn.progress(phase=edit_sessions.RETRYING, status="Provider busy, retrying")

        said = await _talk(
            hass,
            turn,
            chosen,
            user,
            agent_turn.turn_text(session),
            warm,
            agent_turn.extra_system_prompt(
                session, hass.config.location_name, warm=warm is not None, house_notes=house_notes
            ),
            busy=busy,
        )
        self._remember(session_id, said.conversation_id)
        if said.failed:
            self._failed(session_id, said.speech)
        self._post(user, session_id, agent_turn.reply_text(said.speech, turn.drafted))

    def _remember(self, session_id, conversation_id):
        store = edits.edits_of(self.hass)
        try:
            store.sessions.remember_conversation(session_id, conversation_id, edits._now())
        except edit_sessions.SessionError:
            pass

    def _ended(self, session_id):
        store = edits.edits_of(self.hass)
        try:
            store.changed(store.sessions.turn_ended(session_id, edits._now()))
        except edit_sessions.SessionError:
            pass

    def _post(self, user, session_id, reply):
        try:
            if reply:
                edits.agent_message(self.hass, user, session_id, reply)
            edits.agent_seen(self.hass, user, session_id, "Waiting for you", client(self.hass))
        except edit_sessions.SessionError:
            pass

    def _failed(self, session_id, error):
        store = edits.edits_of(self.hass)
        try:
            store.changed(store.sessions.assistant_failed(session_id, error, edits._now()))
        except edit_sessions.SessionError:
            pass


@websocket_api.websocket_command({vol.Required("type"): "terrazzo/agent/info"})
@callback
def ws_info(hass, connection, msg):
    """Whether a conversation agent answers edit sessions, and its name: clients then open a chat
    with it as the way to edit a dashboard, or what setting one up still needs."""
    async_check(hass)
    connection.send_result(msg["id"], info(hass, connection.user))


@websocket_api.websocket_command(
    {vol.Required("type"): "terrazzo/edit/cancel", vol.Required("session_id"): str}
)
@callback
def ws_cancel(hass, connection, msg):
    """Stops the agent's running turn on a session: the person's Cancel on the overlay."""
    runner = hass.data.get(DOMAIN, {}).get("dashboard_agent")
    try:
        if runner is None:
            raise edit_sessions.SessionError("No agent answers edit sessions here")
        session = runner.cancel(connection.user, msg["session_id"])
    except edit_sessions.SessionError as failure:
        edits._send_failure(connection, msg, failure)
        return
    connection.send_result(msg["id"], edits._session_reply(hass, session, user=connection.user))


@websocket_api.websocket_command({vol.Required("type"): "terrazzo/agent/options"})
@websocket_api.require_admin
@callback
def ws_options(hass, connection, msg):
    """The AI integrations' conversation agents an administrator can choose from in the apps' guided
    setup, each with what it can do now. An empty list means an AI integration is still to be
    added."""
    chosen = agent_id(hass)
    # The one harder requests go to isn't one to choose: it is the chosen one's helper.
    strong = strong_agent_id(hass, chosen)
    agents = [agent for agent in ai_agents.async_list(hass) if agent.entity_id != strong]
    names = [agent.subentry.title for agent in agents]
    connection.send_result(
        msg["id"],
        {
            "agents": [
                {
                    "agent_id": agent.entity_id,
                    # Its integration's entry too, only when two agents share a name.
                    "name": name if names.count(name) == 1 else agent.label,
                    "integration": agent.entry.domain,
                    "model": _agent_model(hass, agent.entity_id),
                    "chosen": agent.entity_id == chosen,
                    "control": bool((assist_chat.apis_on(agent.apis) or {}).get("assist")),
                    "short_answers": agent.short_answers,
                    # The bigger model harder requests could go to, by name, and whether they do.
                    "stronger": agent.stronger[1] if agent.stronger else None,
                    "uses_stronger": agent.entity_id == chosen and strong is not None,
                }
                for agent, name in zip(agents, names)
            ]
        },
    )


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/agent/choose",
        vol.Required("agent_id"): str,
        # Also turn on Home Assistant's device control for it, when it has none.
        vol.Optional("control", default=False): bool,
        # Also let it write longer replies, when its options say `short_answers`.
        vol.Optional("longer_answers", default=False): bool,
        # Whether harder requests go to its service's bigger model; left as it is when not said.
        vol.Optional("stronger"): bool,
    }
)
@websocket_api.require_admin
@callback
def ws_choose(hass, connection, msg):
    """Makes one of `terrazzo/agent/options` the agent Terrazzo's chats use, as Terrazzo's own setup
    form does: its dashboard tools on, and device control, longer replies and a bigger model for harder
    requests when asked for. The AI integration may
    reload the agent, so a client reads `terrazzo/agent/info` until it is there."""
    agent = next((a for a in ai_agents.async_list(hass) if a.entity_id == msg["agent_id"]), None)
    entry = next(iter(hass.config_entries.async_loaded_entries(DOMAIN)), None)
    if agent is None or entry is None:
        connection.send_error(msg["id"], websocket_api.ERR_NOT_FOUND, "That agent isn't there any more")
        return
    async_choose(hass, entry, agent, msg["control"], msg["longer_answers"], msg.get("stronger"))
    connection.send_result(msg["id"])


@callback
def async_choose(hass, entry, agent, control=False, longer_answers=False, stronger=None):
    """Has Terrazzo's chats use [agent] (`ws_choose` says how). With [stronger] its service's bigger model
    is added beside it for harder requests, False stops using one, and None leaves that as it is."""
    ai_agents.async_change(
        hass,
        agent,
        onboarding.chosen_apis(
            agent.apis,
            control,
            dashboards_api=llm_tools.API_ID,
            control_api=assist_chat.ASSIST_API,
            control_apis=assist_chat.CONTROL_APIS,
        ),
        longer_answers=longer_answers,
    )
    options = {**entry.options, CONF_AGENT: agent.entity_id}
    if stronger is False:
        options[CONF_STRONG_AGENT] = ""
    elif stronger and agent.stronger:
        options[CONF_STRONG_AGENT] = ai_agents.async_add_stronger(hass, agent)
    elif entry.options.get(CONF_AGENT) != agent.entity_id:
        options[CONF_STRONG_AGENT] = ""  # It was the other agent's helper.
    hass.config_entries.async_update_entry(entry, options=options)
    if options.get(CONF_STRONG_AGENT):
        ai_agents.async_match(hass, agent, options[CONF_STRONG_AGENT])


# How long `terrazzo/agent/fix` waits for the AI integration to start again with the change.
FIX_WAIT = 15


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/agent/fix",
        vol.Required("fix"): vol.In([agent_help.FIX_LONGER, agent_help.FIX_STRONGER, agent_help.FIX_CONTROL]),
    }
)
@websocket_api.require_admin
@websocket_api.async_response
async def ws_fix(hass, connection, msg):
    """Makes the change an advice named (`fix` in `agent_help.advice`) to the agent Terrazzo's chats use,
    and answers once it can be talked to again."""
    chosen = agent_id(hass)
    agent = next((a for a in ai_agents.async_list(hass) if a.entity_id == chosen), None)
    entry = next(iter(hass.config_entries.async_loaded_entries(DOMAIN)), None)
    if agent is None or entry is None:
        connection.send_error(msg["id"], websocket_api.ERR_NOT_FOUND, "Terrazzo's chat has no agent it can change")
        return
    fix = msg["fix"]
    async_choose(
        hass,
        entry,
        agent,
        control=fix == agent_help.FIX_CONTROL,
        longer_answers=fix == agent_help.FIX_LONGER,
        stronger=True if fix == agent_help.FIX_STRONGER else None,
    )
    for _ in range(FIX_WAIT * 2):
        await asyncio.sleep(0.5)
        if agent_id(hass) == chosen and (
            fix != agent_help.FIX_STRONGER or strong_agent_id(hass, chosen) is not None
        ):
            break
    connection.send_result(msg["id"], info(hass, connection.user))


def _on_screen(hass, user, entity_ids):
    """The entities the app says its cards show, as `(entity_id, name, state)` the prompt names:
    only ones [user] may read and Home Assistant has."""
    def can_read(entity_id):
        return user.permissions.check_entity(entity_id, POLICY_READ) and hass.states.get(entity_id) is not None

    rows = []
    for entity_id in assist_chat.clean_entities(entity_ids, can_read):
        state = hass.states.get(entity_id)
        unit = state.attributes.get("unit_of_measurement")
        rows.append(
            (entity_id, state.attributes.get("friendly_name"), f"{state.state} {unit}" if unit else state.state)
        )
    return rows


def _dashboard_title(hass, user, url_path):
    """The open dashboard's title as the person sees it; raises when they can't see it."""
    found = edits.visible_dashboards(hass, user).get(url_path)
    if found is None:
        raise edit_sessions.SessionError(f"No dashboard {url_path or 'Overview'}")
    _, config = found
    title = config.get("title") if isinstance(config, dict) else None
    return title or ("Overview" if not url_path else url_path)


def _remembers(hass, conversation_id):
    """Whether Home Assistant still has the conversation [conversation_id]."""
    return conversation_id is not None and conversation_id in (hass.data.get(DATA_CHAT_SESSION) or {})


async def async_chat(
    hass,
    user,
    text,
    url_path=None,
    view=None,
    entity_ids=(),
    conversation_id=None,
    session_id=None,
    catalogs=frozenset(),
    home=False,
    spoken=False,
    history=(),
    locked=False,
):
    """One turn of the dashboard chat, as [user], from the dashboard [url_path] they have open, or,
    with [home], of the home chat, which has one only when it was opened over it ([spoken] when they talk and hear the reply;
    [history] is that chat so far, told to the agent once Home Assistant has forgotten it, which it
    does five minutes after the last turn): `assist_chat.reply`. While the app's controls are
    [locked] nothing the agent calls changes the home (`llm_api.turn_log`). The chosen agent answers with its own tools (Assist's, when it has them on)
    and Terrazzo's dashboard tools; a draft lands in [session_id], or in the session its
    `submit_draft` opens on the open dashboard. When there is a session, the exchange is kept on it
    too, so its panel and a later note carry on the same conversation."""
    chosen = agent_id(hass)
    if chosen is None:
        raise edit_sessions.SessionError("No chat agent is set up for Terrazzo")
    text = assist_chat.clean_text(text)
    url_path = edits.dashboard_key(url_path)
    view = (view or "").strip()[:80] or None
    # The home chat's launcher icon and bubble have no dashboard behind them.
    on_dashboard = not home or bool(url_path or view or entity_ids)
    title = _dashboard_title(hass, user, url_path) if on_dashboard else None
    store = edits.edits_of(hass)
    elsewhere = None
    if session_id:
        _, session = edits._visible_session(hass, user, session_id)
        if session["status"] != edit_sessions.OPEN:
            session_id = None
        elif home and on_dashboard and (session.get("url_path") or None) != url_path:
            # The one home chat goes from dashboard to dashboard: its draft on another one is named to
            # the agent, but isn't where a change to this one goes.
            elsewhere = (session_id, session.get("url_path"))
            session_id = None
        elif conversation_id is None:
            conversation_id = edit_sessions.warm_conversation(session, edits._now())
    turn = ChatTurn(hass, user, url_path, session_id or None, catalogs)
    if home:
        house_notes = None  # They are about dashboards.
        prompt = assist_chat.home_prompt(
            hass.config.location_name,
            turn.session_id,
            shows_controls=turn.shows_controls,
            shows_ui=turn.shows_ui,
            spoken=spoken,
            earlier=() if _remembers(hass, conversation_id) else assist_chat.earlier_lines(history),
            locked=locked,
            elsewhere=elsewhere,
            screen={
                "title": title,
                "url_path": url_path,
                "view": view,
                "entities": _on_screen(hass, user, entity_ids),
            }
            if on_dashboard
            else None,
        )
    else:
        house_notes = await agent_memory.async_notes(hass, url_path)
        prompt = assist_chat.screen_prompt(
            hass.config.location_name,
            title,
            url_path,
            view,
            _on_screen(hass, user, entity_ids),
            turn.session_id,
            shows_controls=turn.shows_controls,
            shows_ui=turn.shows_ui,
            locked=locked,
        )
    if house_notes:
        prompt += "\n\nThe household's standing notes for dashboard edits (their preferences):\n" + house_notes
    said = await _talk(hass, turn, chosen, user, text, conversation_id, prompt, locked)
    if turn.session_id:
        _keep_on_session(
            hass, user, store, turn.session_id, text, said.speech, turn.drafted, said.conversation_id, turn.client
        )
    return assist_chat.reply(
        said.speech,
        "error" if said.failed else "answer",
        said.conversation_id,
        turn.session_id,
        turn.drafted,
        turn.steps,
        turn.ui,
        said.advice,
    )


def _keep_on_session(hass, user, store, session_id, text, speech, drafted, conversation_id, answered_by):
    """The chat's exchange on the edit session it drafted into: the person's words as a note the
    agent has already answered (so the session's own agent doesn't answer it again), the reply as
    the agent's message, and the conversation, so a note left on the draft later carries on in it."""
    now = edits._now()
    try:
        store.sessions.note(session_id, text, user.id, now)
        store.sessions.assistant_started(session_id, now)
        store.sessions.remember_conversation(session_id, conversation_id, now)
        # One change for all three: the session's agent sees the note already answered.
        store.changed(store.sessions.get(session_id, now))
        reply = agent_turn.reply_text(speech, drafted)
        if reply:
            edits.agent_message(hass, user, session_id, reply)
        edits.agent_seen(hass, user, session_id, "Waiting for you", answered_by)
    except edit_sessions.SessionError:
        pass


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/assist",
        vol.Required("text"): str,
        vol.Optional("url_path"): vol.Any(None, str),
        # The open view's title, as the person sees it.
        vol.Optional("view"): vol.Any(None, str),
        # The entities the open view's cards show, in screen order.
        vol.Optional("entities"): [str],
        vol.Optional("conversation_id"): vol.Any(None, str),
        # The edit session open on this dashboard, whose draft the app draws in place.
        vol.Optional("session_id"): vol.Any(None, str),
        # The A2UI catalogs the app draws, as A2UI declares them: `{"v0.9": {"supportedCatalogIds":
        # [...]}}`. The agent is offered only the UI tools whose catalogs are named here.
        vol.Optional("a2uiClientCapabilities"): dict,
        # The home chat. One opened over a dashboard names it as the dashboard chat does.
        vol.Optional("home"): bool,
        # The person is talking and hears the reply.
        vol.Optional("spoken"): bool,
        # The home chat so far, `[{person, text}]`, for an agent whose conversation has expired.
        vol.Optional("history"): [dict],
        # The app's controls are locked: the agent may look, not change anything.
        vol.Optional("controls_locked"): bool,
    }
)
@websocket_api.async_response
async def ws_assist(hass, connection, msg):
    """The dashboard chat: Home Assistant's conversation agent, asked from an open dashboard."""
    try:
        answer = await async_chat(
            hass,
            connection.user,
            msg["text"],
            url_path=msg.get("url_path"),
            view=msg.get("view"),
            entity_ids=msg.get("entities") or (),
            conversation_id=msg.get("conversation_id"),
            session_id=msg.get("session_id"),
            catalogs=chat_ui.catalogs_of(msg.get("a2uiClientCapabilities")),
            home=msg.get("home", False),
            spoken=msg.get("spoken", False),
            history=msg.get("history") or (),
            locked=msg.get("controls_locked", False),
        )
    except (edit_sessions.SessionError, ValueError) as failure:
        edits._send_failure(connection, msg, failure)
        return
    connection.send_result(msg["id"], answer)


@callback
def async_register(hass):
    """Answer edit sessions as they change; registered once, like the edit session commands."""
    runner = DashboardAgent(hass)
    websocket_api.async_register_command(hass, ws_info)
    websocket_api.async_register_command(hass, ws_options)
    websocket_api.async_register_command(hass, ws_choose)
    websocket_api.async_register_command(hass, ws_fix)
    websocket_api.async_register_command(hass, ws_cancel)
    websocket_api.async_register_command(hass, ws_assist)
    agent_memory.async_register(hass)
    async_dispatcher_connect(hass, edits.SIGNAL_SESSION, runner.changed)
    return runner

