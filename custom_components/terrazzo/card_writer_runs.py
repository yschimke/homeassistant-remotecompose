"""Has an agent write the adapter of a custom card Terrazzo has no drawing for: `terrazzo/custom_cards/
write`, `writing` and `forget` (what the agent sees and does: `card_writer.py`).

It runs as a Home Assistant AI Task on the AI the home already has, with tools of its own and no
others, once an administrator asks for it. What it writes is kept here, in the home's storage, and
drawn by the Card Designs add-on (`custom_card_builds.py`). It changes no dashboard: each person
approves the design on the card first.
"""
import asyncio
import inspect
import json
import logging
import time
from pathlib import Path

import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.core import Context, callback
from homeassistant.exceptions import HomeAssistantError
from homeassistant.helpers import entity_registry as er
from homeassistant.helpers import llm
from homeassistant.helpers.json import json_bytes
from homeassistant.helpers.storage import Store
from homeassistant.loader import (
    IntegrationNotFound,
    async_get_custom_components,
    async_get_integration,
)

from . import addon_designs, agent_turn, card_writer, custom_cards, design_server, edits, llm_tools
from .const import DOMAIN
from .edit_sessions import SessionError

_LOGGER = logging.getLogger(__name__)

TASK_NAME = "Terrazzo custom card design"
CHECK_PATH = "api/custom-cards/check"
# A run past this is given up; one that is cut off sooner (a reply limit, a cap on rounds) is
# started again with what it has, this many times in all.
MAX_SECONDS = 1200
MAX_PARTS = 4
MAX_ADAPTERS = 50

# A card's own JavaScript, wherever a home keeps one.
MAX_FILES = 400
MAX_SOURCE_BYTES = 40_000_000

STEPS = {
    card_writer.SEARCH: "Reading how the card works",
    card_writer.READ: "Reading how the card works",
    card_writer.DATA: "Looking at what data it uses",
    card_writer.EDIT: "Drawing it",
    card_writer.SHOW: "Drawing it",
}

NO_ADDON = "This needs the Terrazzo Card Designs add-on running."


class CantWrite(Exception):
    """Why no adapter came of it, for the person."""


class Adapters:
    """The adapters written in this home, by card type."""

    def __init__(self, store, held):
        self._store = store
        self.held = held

    @classmethod
    async def async_load(cls, hass):
        store = Store(hass, 1, f"{DOMAIN}.card_adapters")
        held = await store.async_load()
        return cls(store, held if isinstance(held, dict) else {})

    def entry(self, card):
        """The entry for [card] as `custom_cards.adapter_for` gives one, with the adapter's `text`."""
        kind = card.get("type")
        return self.held.get(kind) if isinstance(kind, str) else None

    async def async_put(self, card_type, entry):
        self.held.pop(card_type, None)
        self.held[card_type] = entry
        while len(self.held) > MAX_ADAPTERS:
            del self.held[next(iter(self.held))]
        await self._store.async_save(self.held)

    async def async_forget(self, card_type):
        if self.held.pop(card_type, None) is not None:
            await self._store.async_save(self.held)


def find_source(config_dir, card_type):
    """The JavaScript that makes [card_type], from this Home Assistant's own files, or None. Reads
    files, so not in the event loop.

    A card is a file in `www`, a folder of `www/community` (HACS), or part of a custom integration.
    The files beside the one that defines it are its source too."""
    config = Path(config_dir)
    roots = [p for p in (config / "custom_components").glob("*") if p.name != DOMAIN]
    roots += list((config / "www" / "community").glob("*"))
    loose = [p for p in (config / "www").glob("**/*.js") if "community" not in p.parts]
    for root in [*roots, *loose]:
        paths = [root] if root.is_file() else sorted(root.glob("**/*.js"))
        files, size = {}, 0
        for path in paths[:MAX_FILES]:
            # A link could lead out of the folder, to a file that isn't the card's.
            if path.is_symlink() or not path.is_file():
                continue
            size += path.stat().st_size
            if size > MAX_SOURCE_BYTES:
                break
            name = path.name if path == root else str(path.relative_to(root))
            files[name] = path.read_text("utf-8", "replace")
        main = [name for name, text in files.items() if card_writer.defines(text, card_type)]
        if main:
            # The file that defines the card says its name most often; an editor names it too.
            main.sort(key=lambda name: -files[name].count(card_type.removeprefix("custom:")))
            first = {name: files.pop(name) for name in main}
            return card_writer.Source({**first, **files})
    return None


def ai_task(hass):
    """The AI Task entity to run on. Raises [CantWrite] when there is none, or its own tools could
    take what it reads out of the home."""
    try:
        from homeassistant.components import ai_task as component
        from homeassistant.components.ai_task import const
    except ImportError as failure:
        raise CantWrite("This needs a newer Home Assistant.") from failure
    if "llm_api" not in inspect.signature(component.async_generate_data).parameters:
        raise CantWrite("This needs a newer Home Assistant.")
    entities = hass.data.get(const.DATA_COMPONENT)
    preferences = hass.data.get(const.DATA_PREFERENCES)
    able = [
        entity.entity_id for entity in (entities.entities if entities else ())
        if const.AITaskEntityFeature.GENERATE_DATA in (entity.supported_features or 0)
    ]
    chosen = getattr(preferences, "gen_data_entity_id", None)
    entity_id = chosen if chosen in able else next(iter(sorted(able)), None)
    if entity_id is None:
        raise CantWrite(
            "This needs an AI in Home Assistant: add one, such as Anthropic, Google Gemini or OpenAI, "
            "in Settings, Devices & services."
        )
    entry = er.async_get(hass).async_get(entity_id)
    config = hass.config_entries.async_get_entry(entry.config_entry_id) if entry else None
    subentry = (getattr(config, "subentries", None) or {}).get(
        getattr(entry, "config_subentry_id", None)
    )
    if config is not None:
        options = subentry.data if subentry else {**config.data, **config.options}
        if card_writer.reaches_out(options):
            name = subentry.title if subentry else config.title
            raise CantWrite(
                f"{name} can search the web or run code by itself, and this reads a stranger's code. "
                "Turn that off in its settings, or choose another AI Task."
            )
    return entity_id


class _Tool(llm.Tool):
    """One of `card_writer.TOOLS`, answered by the run it belongs to."""

    integration = DOMAIN

    def __init__(self, run, spec):
        self._run = run
        self.name = spec["name"]
        self.description = spec["description"]
        self.parameters = vol.Schema({
            (vol.Required if required else vol.Optional)(name, description=description): kind
            for name, kind, required, description in spec["fields"]
        })

    async def async_call(self, hass, tool_input, llm_context):
        result = await self._run.async_call(self.name, dict(tool_input.tool_args or {}))
        return llm_tools.tool_result(result, getattr(llm, "ToolResult", None))


class _Api(llm.API):
    """The run's tools, given to its AI Task alone: never registered, so no other agent has them."""

    def __init__(self, hass, run):
        super().__init__(hass=hass, id=f"{DOMAIN}_card_writer", name="Terrazzo card writer")
        self._run = run

    async def async_get_api_instance(self, llm_context):
        return llm.APIInstance(
            api=self,
            api_prompt="You write a card adapter with the tools you are given.",
            llm_context=llm_context,
            tools=[_Tool(self._run, spec) for spec in card_writer.TOOLS],
        )


class Run:
    """One card's adapter being written, for the administrator who asked."""

    def __init__(self, hass, user, card, home):
        self._hass = hass
        self._user = user
        self._card = card
        self._home = home
        self.card_type = card["type"]
        self.adapter = {"v": 1, "card": self.card_type}
        self.answers = {}
        self.step = "Finding the card's code"
        self.calls = 0
        self.failure = None
        self.done = False
        self.summary = None
        self._gave_up = None
        self._asked = {}
        self._check = None
        self._source = None
        self._known = None
        self._drawing = asyncio.Lock()

    def status(self):
        if self.failure is not None:
            return {"state": "failed", "error": self.failure}
        if self.done:
            return {"state": "done", "summary": self.summary}
        return {"state": "writing", "step": self.step}

    async def async_run(self):
        """Writes the adapter and answers its entry for [Adapters]. Raises [CantWrite]."""
        entity_id = ai_task(self._hass)
        self._source = await self._hass.async_add_executor_job(
            find_source, self._hass.config.config_dir, self.card_type
        )
        if self._source is None:
            raise CantWrite("This card's code isn't in this Home Assistant's files, so it can't be read.")
        entities, devices = self._home(self._hass, self._user)
        self._known = card_writer.Known(
            await self._hass.async_add_executor_job(lambda: self._source.words),
            (e["entity_id"] for e in entities),
            (d["id"] for d in devices),
            (d["area_id"] for d in (*entities, *devices) if d["area_id"]),
        )
        asked = card_writer.instructions(
            self.card_type,
            self._source,
            card_writer.shape_text({k: v for k, v in self._card.items() if k != "type"}, self._known),
            [
                domain for domain in sorted(await async_get_custom_components(self._hass))
                if domain in self._hass.config.components and self._source.talks_to(domain)
            ],
        )
        self.step = STEPS[card_writer.SEARCH]
        for part in range(MAX_PARTS):
            before = self.calls
            try:
                await self._async_ask(entity_id, asked if part == 0 else f"{asked}\n\n{card_writer.CARRY_ON}")
            except HomeAssistantError as failure:
                # Cut off by a limit on its reply, say: what it wrote is kept, so it can go on. One
                # that got nowhere would fail again.
                if self.calls == before and not self._ended:
                    raise CantWrite(agent_turn.plain_failure(failure)) from failure
                _LOGGER.info("The card writer was cut off: %s", failure)
            if self._ended or self.calls == before:
                break
        if self._gave_up:
            raise CantWrite(self._gave_up)
        if not self.summary or not card_writer.draws(self._check or {}):
            raise CantWrite("The AI couldn't work out how to draw this card.")
        text = card_writer.adapter_text(self.adapter)
        return {
            "card_type": self.card_type,
            "integration": self.adapter.get("integration"),
            "adapter": custom_cards.adapter_version(text),
            "reads": card_writer.reads(self.adapter),
            "text": text,
            "summary": self.summary,
            "written_at": int(time.time()),
        }

    @property
    def _ended(self):
        return self.summary is not None or self._gave_up is not None

    async def _async_ask(self, entity_id, instructions):
        from homeassistant.components import ai_task as component

        takes = inspect.signature(component.async_generate_data).parameters
        context = {"context": Context(user_id=self._user.id)} if "context" in takes else {}
        await component.async_generate_data(
            self._hass,
            task_name=TASK_NAME,
            entity_id=entity_id,
            instructions=instructions,
            llm_api=_Api(self._hass, self),
            **context,
        )

    async def async_call(self, name, arguments):
        """One tool call of the agent's."""
        if self._ended:
            return {"error": "You have finished. Reply with one word."}
        self.calls += 1
        if self.calls > card_writer.MAX_CALLS and name not in (card_writer.FINISH, card_writer.GIVE_UP):
            return {"error": "No more calls: finish if your adapter draws the card, else give_up."}
        if name in (card_writer.SEARCH, card_writer.READ) and not card_writer.may_read(self.calls, self.adapter):
            return {
                "error": "Draw a layer with edit_adapter before you read more.",
                **card_writer.pace(self.calls, self.adapter),
            }
        self.step = STEPS.get(name, self.step)
        try:
            result = await self._async_call(name, arguments)
        except (card_writer.BadEdit, custom_cards.Unreadable, SessionError, TimeoutError) as failure:
            result = {"error": str(failure)[:600] or "Timed out"}
        except CantWrite as failure:
            # Nothing the agent can put right, so it is told to stop and the person hears why.
            self._gave_up = str(failure)
            result = {"error": "Stop now: this can't be done here. Reply with one word."}
        except addon_designs.NoAddon:
            self._gave_up = NO_ADDON
            result = {"error": "Stop now: this can't be done here. Reply with one word."}
        return {**result, **card_writer.pace(self.calls, self.adapter)}

    async def _async_call(self, name, arguments):
        if name == card_writer.SEARCH:
            return self._source.search(
                arguments.get("text"), arguments.get("file") or None, max(0, arguments.get("start") or 0)
            )
        if name == card_writer.READ:
            return self._source.read(arguments.get("file"), arguments.get("at") or 0)
        if name == card_writer.SHOW:
            return {"adapter": card_writer.adapter_text(self.adapter)}
        if name == card_writer.GIVE_UP:
            self._gave_up = f"The AI couldn't draw this card: {_line(arguments.get('reason'))}"
            return {"ok": True}
        # One change of the adapter at a time, as an agent may call several tools at once.
        async with self._drawing:
            if name == card_writer.DATA:
                return await self._async_data(arguments)
            if name == card_writer.EDIT:
                return await self._async_edit(arguments)
            if name == card_writer.FINISH:
                return await self._async_finish(arguments)
        return {"error": f"No tool {name}"}

    async def _async_data(self, arguments):
        name, command = arguments.get("name"), arguments.get("command")
        params = arguments.get("params") or "{}"
        try:
            params = json.loads(params)
        except ValueError as failure:
            raise card_writer.BadEdit("params isn't a JSON object") from failure
        read = {"command": command, **({"params": params} if params else {})}
        adapter = {
            **self.adapter,
            "integration": str(command).split("/")[0],
            "reads": {**self.adapter.get("reads", {}), str(name): read},
        }
        answers = await self._async_answers(adapter)
        self.adapter, self.answers, self._check = adapter, answers, None
        return {"reads": name, "shape": card_writer.shape_text(answers[name], self._known)}

    async def _async_answers(self, adapter):
        """What [adapter] reads, each command asked once in a run."""
        entry = {"integration": adapter.get("integration"), "reads": card_writer.reads(adapter)}
        commands = custom_cards.commands(entry)
        if commands:
            await self._async_own(entry["integration"], commands)
        answers = {}
        for name, command in commands.items():
            key = json.dumps(command, sort_keys=True)
            if key not in self._asked:
                self._asked[key] = await edits.async_ha_command(self._hass, self._user, command)
            answers[name] = self._asked[key]
        return answers

    async def _async_own(self, integration, commands):
        """Raises unless [commands] are the card's own: of a custom integration set up here, and
        written in the card's source."""
        try:
            found = await async_get_integration(self._hass, integration)
        except IntegrationNotFound as failure:
            raise custom_cards.Unreadable(f"No integration {integration}") from failure
        if found.is_built_in or integration not in self._hass.config.components:
            raise custom_cards.Unreadable(f"{integration} isn't the card's own integration")
        for command in commands.values():
            if not self._source.names(command["type"]):
                raise custom_cards.Unreadable(f"The card's source never uses {command['type']}")

    async def _async_edit(self, arguments):
        asked = arguments.get("edits")
        try:
            asked = json.loads(asked) if isinstance(asked, str) else asked
        except (ValueError, RecursionError) as failure:
            raise card_writer.BadEdit(f"edits isn't JSON: {failure}"[:300]) from failure
        adapter = card_writer.edited(self.adapter, asked)
        if adapter.get("card") != self.card_type:
            raise card_writer.BadEdit(f"card stays {self.card_type}")
        answers = await self._async_answers(adapter)
        # What the last one drew says nothing about this one.
        self.adapter, self.answers, self._check = adapter, answers, None
        # Half an adapter is expected on the way: no check to fail yet.
        if "bounds" not in adapter or not adapter.get("draw"):
            return {"ok": True, "still_needed": [k for k in ("bounds", "draw") if not adapter.get(k)]}
        self._check = await self._async_check()
        text = card_writer.adapter_text(adapter)
        return card_writer.told(self._check, card_writer.unread(self._card, text, self._source.words))

    async def _async_check(self):
        entities, devices = self._home(self._hass, self._user)
        body = custom_cards.request(
            self._card, self.answers, entities, devices, False,
            card_writer.adapter_text(self.adapter),
        )
        # Through Home Assistant's own encoder: an integration's answer may hold dates and the like.
        body = json.loads(json_bytes(body))
        status, text = await design_server.async_as_user(self._hass, self._user, "POST", CHECK_PATH, body)
        if status == 404:
            raise CantWrite("The Terrazzo Card Designs add-on needs an update for this.")
        if status != 200:
            return {"problem": f"the add-on couldn't draw it ({status})"}
        return json.loads(text)

    async def _async_finish(self, arguments):
        if self._check is None and "bounds" in self.adapter and self.adapter.get("draw"):
            self._check = await self._async_check()
        if not card_writer.draws(self._check or {}):
            return {"error": "Your adapter doesn't draw anything as it stands. Fix it with edit_adapter, or give_up."}
        self.summary = _line(arguments.get("summary")) or "A simple picture of the card."
        return {"ok": True}


def _line(text):
    """[text] of the agent's for a person: one line, short, in plain characters."""
    return " ".join(str(text or "").split())[:300]


@websocket_api.websocket_command({
    vol.Required("type"): "terrazzo/custom_cards/write",
    vol.Required("card"): dict,
})
@websocket_api.require_admin
@callback
def ws_write(hass, connection, msg):
    """Starts writing an adapter for `card`, which spends the AI provider's tokens, and answers as
    `writing` does. One at a time for a card's type; asked again meanwhile, it answers that one."""
    card = msg["card"]
    kind = card.get("type")
    if not isinstance(kind, str) or not kind.startswith("custom:"):
        connection.send_error(msg["id"], "not_custom", "Not a custom card")
        return
    connection.send_result(msg["id"], async_start(hass, connection.user, card).status())


@callback
def async_start(hass, user, card):
    from . import custom_card_builds

    runs = hass.data[DOMAIN].setdefault("card_writer_runs", {})
    run = runs.get(card["type"])
    if run is not None and run.status()["state"] == "writing":
        return run
    run = runs[card["type"]] = Run(hass, user, card, custom_card_builds.home)
    hass.async_create_background_task(_async_write(hass, run), f"terrazzo_card_writer_{run.card_type}")
    return run


async def _async_write(hass, run):
    try:
        async with asyncio.timeout(MAX_SECONDS):
            entry = await run.async_run()
        await hass.data[DOMAIN]["card_adapters"].async_put(run.card_type, entry)
        run.done = True
    except CantWrite as failure:
        run.failure = str(failure)
    except addon_designs.NoAddon:
        run.failure = NO_ADDON
    except TimeoutError:
        run.failure = "The AI took too long. You can try again."
    except Exception:  # noqa: BLE001 - told to the person, with the rest in the log
        _LOGGER.exception("Couldn't write an adapter for %s", run.card_type)
        run.failure = "Something went wrong. Home Assistant's log has the details."


@websocket_api.websocket_command({
    vol.Required("type"): "terrazzo/custom_cards/writing",
    vol.Required("card_type"): str,
})
@websocket_api.require_admin
@callback
def ws_writing(hass, connection, msg):
    """How the last `write` of a card's type went since Home Assistant started: `state` is `idle`,
    `writing` (with its `step`), `done` (with a `summary`) or `failed` (with an `error`)."""
    run = hass.data[DOMAIN].get("card_writer_runs", {}).get(msg["card_type"])
    connection.send_result(msg["id"], run.status() if run else {"state": "idle"})


@websocket_api.websocket_command({
    vol.Required("type"): "terrazzo/custom_cards/forget",
    vol.Required("card_type"): str,
})
@websocket_api.require_admin
@websocket_api.async_response
async def ws_forget(hass, connection, msg):
    """Deletes the adapter written here for a card's type. A design a person approved stays on their
    device until it asks again."""
    await hass.data[DOMAIN]["card_adapters"].async_forget(msg["card_type"])
    hass.data[DOMAIN].get("card_writer_runs", {}).pop(msg["card_type"], None)
    connection.send_result(msg["id"], {})


def can_write(hass):
    """None when a `write` could start, else why not, for the person."""
    try:
        ai_task(hass)
    except CantWrite as failure:
        return str(failure)
    return None


@callback
def async_register(hass):
    for command in (ws_write, ws_writing, ws_forget):
        websocket_api.async_register_command(hass, command)
