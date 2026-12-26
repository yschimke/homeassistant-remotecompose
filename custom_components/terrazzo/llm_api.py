"""The dashboard tools as a Home Assistant LLM API ("Terrazzo dashboards"), so a conversation agent
the person already uses, or Home Assistant's MCP Server, can edit dashboards: see `llm_tools.py`.

Each tool runs as the conversation's own user (its context), through the same `HassHome` the MCP
server uses: that user's permissions decide what it reads, and only an administrator can apply a
draft, in Terrazzo. While the agent answers an edit session (`dashboard_agent.py`), each call is
also a step in that session's chat ([TURN]).
"""
import contextlib
import contextvars
import dataclasses
import inspect

import voluptuous as vol
from homeassistant.auth.permissions.const import POLICY_READ
from homeassistant.components import conversation
from homeassistant.core import callback
from homeassistant.helpers import area_registry as ar
from homeassistant.helpers import device_registry as dr
from homeassistant.helpers import entity_registry as er
from homeassistant.helpers import llm
from homeassistant.helpers.chat_session import async_get_chat_session

from . import agent_help, assist_chat, edit_sessions, home_past, llm_tools, past_reader
from .mcp_view import HassHome

# What home_overview lists: enough to plan a dashboard, bounded for a large home.
OVERVIEW_PER_AREA = 60
OVERVIEW_UNASSIGNED = 80

# The edit session turn the current task runs, if any (`dashboard_agent.Turn`): set around the
# agent's `async_converse`, so the tools it calls, in that task or ones it starts, report to it.
TURN = contextvars.ContextVar("terrazzo_dashboard_turn", default=None)


class DashboardHome(HassHome):
    """The MCP server's home for one person, plus `home_overview`."""

    # Only these tools are on this path, so the `next` hints name only them (no await_feedback).
    offered_tools = frozenset(llm_tools.MCP_TOOL_NAMES)

    async def past(self, arguments):
        """`get_history`, for an entity the person may read."""
        entity_id = str(arguments.get("entity_id") or "").strip()
        state = self._hass.states.get(entity_id) if self._can(entity_id, POLICY_READ) else None
        if state is None:
            return {"error": f"No entity {entity_id}; use find_entities"}
        return await past_reader.async_history(
            self._hass, self._user, state, home_past.hours_of(arguments), lambda one: self._can(one, POLICY_READ)
        )

    def automations(self, arguments):
        """`get_automations`, for an administrator: they show how the whole home works."""
        if not self._user.is_admin:
            return {"error": "Only an administrator may see the home's automations"}
        entity_id = str(arguments.get("entity_id") or "").strip() or None
        return past_reader.automations(self._hass, entity_id, arguments.get("query"))

    def overview(self):
        """This home's areas with their entities, and entity counts per domain: what the person
        could put on a dashboard."""
        hass = self._hass
        areas = ar.async_get(hass)
        devices = dr.async_get(hass)
        entities = er.async_get(hass)
        by_area, unassigned, domains = {}, [], {}
        for state in hass.states.async_all():
            entity_id = state.entity_id
            if not self._can(entity_id, POLICY_READ):
                continue
            domain = entity_id.split(".", 1)[0]
            domains[domain] = domains.get(domain, 0) + 1
            entry = entities.async_get(entity_id)
            if entry is not None and (entry.hidden_by or entry.entity_category):
                continue  # Diagnostic and hidden entities rarely belong on a dashboard.
            area_id = entry.area_id if entry is not None else None
            if area_id is None and entry is not None and entry.device_id:
                device = devices.async_get(entry.device_id)
                area_id = device.area_id if device is not None else None
            name = state.attributes.get("friendly_name") or entity_id
            row = f"{entity_id} ({name}): {state.state}"
            if area_id is None:
                unassigned.append(row)
            else:
                by_area.setdefault(area_id, []).append(row)
        listed = []
        for area_id, rows in by_area.items():
            area = areas.async_get_area(area_id)
            listed.append(
                {
                    "area": area.name if area is not None else area_id,
                    "entities": sorted(rows)[:OVERVIEW_PER_AREA],
                    "more": max(0, len(rows) - OVERVIEW_PER_AREA),
                }
            )
        return {
            "areas": sorted(listed, key=lambda a: a["area"].casefold()),
            "not_in_an_area": sorted(unassigned)[:OVERVIEW_UNASSIGNED],
            "not_in_an_area_more": max(0, len(unassigned) - OVERVIEW_UNASSIGNED),
            "entities_per_domain": dict(sorted(domains.items())),
        }


def base_url(hass):
    """This instance's URL for links in tool results (a session's `terrazzo_url`), else empty."""
    try:
        from homeassistant.helpers.network import NoURLAvailableError, get_url

        try:
            return get_url(hass, prefer_external=True)
        except NoURLAvailableError:
            return ""
    except ImportError:
        return ""


def _annotations(spec):
    """[spec]'s annotations, on a Home Assistant that has them (2026.11 and later)."""
    kind = getattr(llm, "ToolAnnotations", None)
    return kind(**llm_tools.annotations(spec)) if kind is not None else None


# What a tool returns (2026.11 and later); None on a Home Assistant from before it.
_TOOL_RESULT = getattr(llm, "ToolResult", None)


class _DashboardTool(llm.Tool):
    """One of `llm_tools.tool_specs()`, run by `llm_tools.call`."""

    integration = "terrazzo"

    def __init__(self, spec):
        self.name = spec["name"]
        self.description = spec["description"]
        self.parameters = vol.Schema(
            {
                (vol.Required if required else vol.Optional)(name, description=description): kind
                for name, kind, required, description in llm_tools.schema_fields(spec["inputSchema"])
            }
        )
        annotations = _annotations(spec)
        if annotations is not None:
            self.annotations = annotations

    async def async_call(self, hass, tool_input, llm_context):
        user_id = llm_context.context.user_id if llm_context.context else None
        user = await hass.auth.async_get_user(user_id) if user_id else None
        if user is None or not user.is_active:
            return llm_tools.tool_result(
                {"error": "Terrazzo's dashboard tools need a signed-in Home Assistant user"},
                _TOOL_RESULT,
            )
        turn = TURN.get()
        arguments = dict(tool_input.tool_args or {})
        if turn is not None and turn.user_id == user.id:
            arguments = turn.prepare(self.name, arguments)
            turn.calling(self.name, arguments)
        in_turn = turn is not None and turn.user_id == user.id
        refused = llm_tools.turn_refusal(turn, self.name) if in_turn else None
        if refused is not None:
            result = {"error": refused}
        else:
            # Which agent this is, for the sessions it touches: the dashboard agent in a turn, else
            # whichever of Home Assistant's conversation agents has the API on (by its integration).
            client = (
                turn.client
                if in_turn
                else edit_sessions.agent_client(
                    edit_sessions.HOME_ASSISTANT, name=getattr(llm_context, "platform", None)
                )
            )
            result = await llm_tools.call(
                DashboardHome(hass, user, base_url(hass), client), self.name, arguments
            )
        if turn is not None and turn.user_id == user.id:
            turn.called(self.name, arguments, result)
        return llm_tools.tool_result(result, _TOOL_RESULT)


class _HelpTool(_DashboardTool):
    """`hand_over` or `explain_limit` (`agent_help.py`), answered by the running turn itself."""

    async def async_call(self, hass, tool_input, llm_context):
        turn = TURN.get()
        if turn is None:
            return llm_tools.tool_result({"error": "Only in Terrazzo's own chat"}, _TOOL_RESULT)
        return llm_tools.tool_result(turn.helped(self.name, dict(tool_input.tool_args or {})), _TOOL_RESULT)


class _LockedTool(llm.Tool):
    """Another integration's tool while the app's controls are locked: offered as usual, so the agent
    can say what it would do, but it only answers that they are locked."""

    def __init__(self, tool):
        self.name = tool.name
        self.title = getattr(tool, "title", None)
        self.description = tool.description
        self.parameters = tool.parameters
        for field in ("annotations", "integration"):
            if hasattr(tool, field):
                setattr(self, field, getattr(tool, field))

    async def async_call(self, hass, tool_input, llm_context):
        return llm_tools.tool_result({"error": assist_chat.LOCKED}, _TOOL_RESULT)


def _held(tool):
    """[tool] as a turn with the controls locked may call it."""
    # Two APIs with a tool of the same name: Home Assistant wraps each, prefixing its name.
    own = getattr(tool, "tool", tool)
    integration = "terrazzo" if isinstance(own, _DashboardTool) else None
    read_only = getattr(getattr(tool, "annotations", None), "read_only", False)
    return tool if assist_chat.runs_while_locked(own.name, read_only, integration) else _LockedTool(tool)


def _drop_thinking(log):
    """Takes the signed thinking out of [log]'s earlier replies; their words and tool calls stay.
    Claude refuses a thinking block sent back under other instructions or tools than it was written
    with ("Invalid `signature` in `thinking` block"), which ends every later turn of the chat."""
    for content in log.content:
        native = getattr(content, "native", None)
        for field in ("thinking_signature", "redacted_thinking"):
            if getattr(native, field, None) is not None:
                setattr(native, field, None)


def _drop_another_agents_thinking(log, agent_id):
    """Takes every reply's thinking, and what else its service keeps with it, out of [log] when some of
    it is another agent's than [agent_id]: a model can't read another's, and Claude refuses its own
    once what came before it changed. The words, tool calls and results stay."""
    replies = [i for i, content in enumerate(log.content) if content.role == "assistant"]
    if all(log.content[i].agent_id == agent_id or log.content[i].native is None for i in replies):
        return
    for i in replies:
        log.content[i] = dataclasses.replace(log.content[i], native=None, thinking_content=None)


class _Rounds:
    """The rounds of tool calls of one turn, read from its chat [log]: the agent is told as it nears
    Home Assistant's cap (`agent_help.round_note`), in its tools' results."""

    def __init__(self, log):
        self._log = log
        self._start = len(log.content)

    @property
    def used(self):
        return sum(
            1 for content in self._log.content[self._start:]
            if content.role == "assistant" and any(
                not getattr(call, "external", False) for call in content.tool_calls or ()
            )
        )

    def watch(self, api, answer_only):
        """Has [api], the turn's tools, tell the agent; with [answer_only] they all refuse."""
        call_tool = type(api).async_call_tool

        async def async_call_tool(tool_input):
            if answer_only:
                return llm_tools.tool_result({"error": "No more tools: reply in words now."}, _TOOL_RESULT)
            # The reply that asks for this call joins the log once all its calls are read.
            asked = any(
                call.id == tool_input.id
                for content in self._log.content[self._start:]
                for call in getattr(content, "tool_calls", None) or ()
            )
            note = agent_help.round_note(self.used + (0 if asked else 1))
            result = await call_tool(api, tool_input)
            data = getattr(result, "data", result)
            if note and isinstance(data, dict):
                data["terrazzo_rounds"] = note
            return result

        api.async_call_tool = async_call_tool


@contextlib.contextmanager
def turn_log(hass, conversation_id, context, agent_id, locked=False, answer_only=False):
    """One turn of [agent_id] in [conversation_id] (None starts one): yields the conversation id to run
    it with, and its [_Rounds]. The agent gets its instructions and tools from the conversation's chat
    log, which is opened here first, for four things.

    Its rounds of tool calls are counted. A conversation another agent had a part in loses its thinking
    ([_drop_another_agents_thinking]).

    Terrazzo's part of the instructions says what is on screen now, so they differ from turn to turn.
    When Home Assistant writes them anew, the thinking tied to the old ones goes ([_drop_thinking]).

    While the app's controls are [locked], every tool that changes something is replaced by one that
    refuses ([_LockedTool]), whichever integration it is from. It holds for agents that keep Home
    Assistant's chat log, as every AI integration's does; one that runs tools of its own is only told
    ([assist_chat.home_prompt])."""
    # Older versions of Home Assistant don't take a context.
    takes = inspect.signature(async_get_chat_session).parameters
    kwargs = {"context": context} if "context" in takes else {}
    with (
        async_get_chat_session(hass, conversation_id, **kwargs) as session,
        conversation.async_get_chat_log(hass, session) as log,
    ):
        provide = log.async_provide_llm_data
        _drop_another_agents_thinking(log, agent_id)
        rounds = _Rounds(log)

        async def provide_for_turn(*args, **kwargs):
            instructions = log.content[0]
            await provide(*args, **kwargs)
            # The same object when Home Assistant kept the last turn's instructions and tools.
            if log.content[0] is not instructions:
                _drop_thinking(log)
            if locked and log.llm_api is not None:
                log.llm_api.tools = [_held(tool) for tool in log.llm_api.tools]
            if log.llm_api is not None:
                rounds.watch(log.llm_api, answer_only)

        # The log keeps its tools for the next turn: neither turn may see the other's.
        if locked:
            log.llm_api = None
        log.async_provide_llm_data = provide_for_turn
        try:
            yield session.conversation_id, rounds
        finally:
            del log.async_provide_llm_data
            if log.llm_api is not None:
                vars(log.llm_api).pop("async_call_tool", None)
            if locked:
                log.llm_api = None


class TerrazzoDashboardsApi(llm.API):
    """Terrazzo's dashboard editing tools, for any LLM integration's conversation agent."""

    def __init__(self, hass):
        super().__init__(hass=hass, id=llm_tools.API_ID, name=llm_tools.API_NAME)

    async def async_get_api_instance(self, llm_context):
        # Terrazzo's own chat also lets the agent pass a request on, and ask what would help it.
        turn = TURN.get()
        hands_over = getattr(turn, "stronger", None) is not None
        helps = [] if turn is None else (
            ([agent_help.HAND_OVER_SPEC] if hands_over else []) + [agent_help.EXPLAIN_LIMIT_SPEC]
        )
        context = llm_context.context
        user = await self.hass.auth.async_get_user(context.user_id) if context and context.user_id else None
        admin = user is not None and user.is_admin and "automation" in self.hass.config.components
        return llm.APIInstance(
            api=self,
            api_prompt=llm_tools.API_PROMPT
            + ("\n" + home_past.AUTOMATIONS_PROMPT if admin else "")
            + ("\n" + agent_help.tools_prompt(hands_over) if helps else ""),
            llm_context=llm_context,
            # Terrazzo's chat draws show_controls' cards; a turn anywhere else isn't offered it.
            tools=[
                _DashboardTool(spec)
                for spec in llm_tools.tool_specs(
                    with_controls=getattr(TURN.get(), "shows_controls", False),
                    with_ui=getattr(TURN.get(), "shows_ui", False),
                    with_automations=admin,
                )
            ]
            + [_HelpTool(spec) for spec in helps],
        )


@callback
def async_register(hass):
    """Registers the API for this Home Assistant run; returns its unregister callback."""
    return llm.async_register_api(hass, TerrazzoDashboardsApi(hass))
