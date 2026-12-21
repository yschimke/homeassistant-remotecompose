"""Set Terrazzo up from Settings → Devices & services; YAML is imported into the same entry.

A first setup walks through three steps: the panel (`user`), the private Card Designs add-on
(`designs`, only under a Supervisor and while the add-on isn't running) and the AI assistants that may
edit dashboards (`assistants`). **Reconfigure** on the entry runs the last two again.
"""
import asyncio
from dataclasses import dataclass

import voluptuous as vol
from homeassistant import config_entries
from homeassistant.core import callback
from homeassistant.helpers import entity_registry as er
from homeassistant.helpers.network import NoURLAvailableError, get_url
from homeassistant.helpers.selector import (
    ConversationAgentSelector,
    SelectOptionDict,
    SelectSelector,
    SelectSelectorConfig,
    SelectSelectorMode,
    TextSelector,
)

from . import design_server, onboarding
from .llm_tools import API_ID, API_NAME

from .const import (
    CONF_AGENT,
    CONF_DASHBOARD,
    CONF_DEFAULT_DASHBOARD,
    CONF_MCP_ACCESS,
    CONF_MCP_USER,
    CONF_SIDEBAR_DASHBOARDS,
    CONF_TITLE,
    CONF_TOP_LEVEL_DASHBOARDS,
    DATA_USE_ADDON,
    DEFAULT_DASHBOARD_NONE,
    DEFAULT_TITLE,
    DOMAIN,
    MCP_DRAFTS,
    MCP_FULL,
    MCP_OFF,
    MCP_URL,
    TOP_LEVEL_HIDDEN,
    TOP_LEVEL_OFF,
    TOP_LEVEL_SELECTED,
    clean_options,
    mcp_access,
)


def _lovelace_dashboards(hass):
    data = hass.data.get("lovelace")
    dashboards = getattr(data, "dashboards", None)
    if dashboards is None and isinstance(data, dict):
        dashboards = data.get("dashboards")
    return dashboards or {}


def _dashboard_options(hass, include_lovelace=False, annotate_hidden=False):
    """Lovelace dashboards by URL path. Lovelace's data shape differs across HA releases."""
    dashboards = _lovelace_dashboards(hass)
    options = []
    seen = set()
    for url_path, dashboard in dashboards.items():
        if not url_path:
            continue
        if url_path == "lovelace" and not include_lovelace:
            continue  # The default Overview; the panel's picker offers it when it can draw it.
        if url_path in seen:
            continue
        seen.add(url_path)
        config = getattr(dashboard, "config", None) or {}
        title = config.get("title") if isinstance(config, dict) else None
        hidden = isinstance(config, dict) and config.get("show_in_sidebar") is False
        base = f"{title} ({url_path})" if title else url_path
        label = f"{base} — hidden in Lovelace" if annotate_hidden and hidden else base
        options.append(SelectOptionDict(value=url_path, label=label))
    return sorted(options, key=lambda option: option["label"].casefold())


async def _mcp_user_options(hass):
    """Off, then every person who can sign in: the one user the MCP server may serve."""
    users = [user for user in await hass.auth.async_get_users() if user.is_active and not user.system_generated]
    return [SelectOptionDict(value=MCP_OFF, label="Off")] + sorted(
        (
            SelectOptionDict(value=user.id, label=f"{user.name} (administrator)" if user.is_admin else user.name)
            for user in users
        ),
        key=lambda option: option["label"].casefold(),
    )


def _top_level_mode_options():
    return [
        SelectOptionDict(value=TOP_LEVEL_OFF, label="Off (single Terrazzo link)"),
        SelectOptionDict(
            value=TOP_LEVEL_HIDDEN,
            label="Hidden Lovelace dashboards (show hidden dashboards in sidebar as Terrazzo)",
        ),
        SelectOptionDict(
            value=TOP_LEVEL_SELECTED,
            label="Selected dashboards (choose below)",
        ),
    ]


def _mcp_fields(fields, options, users):
    current = options.get(CONF_MCP_USER) or MCP_OFF
    if current not in {option["value"] for option in users}:
        current = MCP_OFF  # The chosen user was deleted or deactivated.
    fields[vol.Required(CONF_MCP_USER, default=current)] = SelectSelector(
        SelectSelectorConfig(options=users, mode=SelectSelectorMode.DROPDOWN)
    )
    access = mcp_access(options) if current != MCP_OFF else MCP_DRAFTS
    fields[vol.Optional(CONF_MCP_ACCESS, default=access)] = SelectSelector(
        SelectSelectorConfig(
            options=[
                SelectOptionDict(value=MCP_DRAFTS, label="Dashboard drafts only"),
                SelectOptionDict(value=MCP_FULL, label="Dashboard editing and device control"),
            ],
            mode=SelectSelectorMode.DROPDOWN,
        )
    )


def _schema(hass, options, mcp_users=None):
    """Title, optional first dashboard, and top-level sidebar dashboard promotion settings. The
    options form adds the MCP server's user ([mcp_users]) and conversation agent."""
    dashboard = options.get(CONF_DASHBOARD) or ""
    top_level_mode = options.get(CONF_TOP_LEVEL_DASHBOARDS) or TOP_LEVEL_OFF
    sidebar_dashboards = list(options.get(CONF_SIDEBAR_DASHBOARDS) or [])
    default_dashboard = options.get(CONF_DEFAULT_DASHBOARD) or DEFAULT_DASHBOARD_NONE
    top_level_choices = _dashboard_options(hass, include_lovelace=True, annotate_hidden=True)
    default_choices = [
        SelectOptionDict(value=DEFAULT_DASHBOARD_NONE, label="Keep Home Assistant's default")
    ] + top_level_choices
    fields = {
        vol.Required(CONF_TITLE, default=options.get(CONF_TITLE) or DEFAULT_TITLE): TextSelector(),
        vol.Optional(
            CONF_DASHBOARD, description={"suggested_value": dashboard} if dashboard else None
        ): SelectSelector(
            SelectSelectorConfig(
                options=_dashboard_options(hass),
                custom_value=True,
                mode=SelectSelectorMode.DROPDOWN,
            )
        ),
        vol.Optional(CONF_TOP_LEVEL_DASHBOARDS, default=top_level_mode): SelectSelector(
            SelectSelectorConfig(
                options=_top_level_mode_options(),
                mode=SelectSelectorMode.DROPDOWN,
            )
        ),
        vol.Optional(CONF_SIDEBAR_DASHBOARDS, default=sidebar_dashboards): SelectSelector(
            SelectSelectorConfig(
                options=top_level_choices,
                multiple=True,
                custom_value=True,
                mode=SelectSelectorMode.DROPDOWN,
            )
        ),
        vol.Optional(CONF_DEFAULT_DASHBOARD, default=default_dashboard): SelectSelector(
            SelectSelectorConfig(
                options=default_choices,
                custom_value=True,
                mode=SelectSelectorMode.DROPDOWN,
            )
        ),
    }
    if mcp_users is not None:
        _mcp_fields(fields, options, mcp_users)
        agent = options.get(CONF_AGENT) or ""
        # The conversation agent that answers edit sessions: any of Home Assistant's, with the
        # "Terrazzo dashboards" API on in its own options (dashboard_agent.py). Empty for none.
        fields[vol.Optional(CONF_AGENT, description={"suggested_value": agent} if agent else None)] = (
            ConversationAgentSelector()
        )
    return vol.Schema(fields)


LLM_HASS_API = "llm_hass_api"


@dataclass(frozen=True)
class AiAgent:
    """An AI integration's conversation agent: its entity, and the subentry that keeps its APIs."""

    entity_id: str
    label: str
    entry: config_entries.ConfigEntry
    subentry: object

    @property
    def tools_on(self):
        return onboarding.has_api(self.subentry.data.get(LLM_HASS_API), API_ID)


def _ai_agents(hass):
    """Every AI integration's conversation agent (OpenAI, Anthropic, Gemini, Ollama, …): the
    `conversation` subentries that have an agent entity, by label."""
    registry = er.async_get(hass)
    found = []
    for entry in hass.config_entries.async_entries():
        subentries = getattr(entry, "subentries", None) or {}
        conversations = {
            sub_id: sub for sub_id, sub in subentries.items() if sub.subentry_type == "conversation"
        }
        if not conversations:
            continue
        for entity in er.async_entries_for_config_entry(registry, entry.entry_id):
            subentry = conversations.get(getattr(entity, "config_subentry_id", None))
            if entity.domain != "conversation" or subentry is None:
                continue
            label = subentry.title if subentry.title == entry.title else f"{subentry.title} ({entry.title})"
            found.append(AiAgent(entity.entity_id, label, entry, subentry))
    return sorted(found, key=lambda agent: agent.label.casefold())


def _set_tools(hass, agent, on):
    """Turns the dashboard tools [on] or off in [agent]'s own options, keeping its other APIs. The AI
    integration reloads the agent itself."""
    apis = onboarding.apis_with(agent.subentry.data.get(LLM_HASS_API), API_ID, on)
    data = {key: value for key, value in agent.subentry.data.items() if key != LLM_HASS_API}
    if apis:
        data[LLM_HASS_API] = apis
    hass.config_entries.async_update_subentry(agent.entry, agent.subentry, data=data)


def _mcp_hint(hass):
    """Where an AI app outside Home Assistant connects (Terrazzo's own MCP server, MCP_URL), for
    the assistants step's description."""
    try:
        base = get_url(hass, prefer_external=True, allow_internal=True)
    except NoURLAvailableError:
        base = "https://YOUR-HOME-ASSISTANT"
    url = f"{base}{MCP_URL}"
    return (
        f"AI apps outside Home Assistant (Claude, ChatGPT, Claude Code, …) connect to **{url}** "
        "using the selected user's Home Assistant sign-in. Start with a dedicated non-admin "
        "user and dashboard drafts only. Reconnect the app after changing permissions."
    )


class TerrazzoConfigFlow(config_entries.ConfigFlow, domain=DOMAIN):
    """One entry: the /terrazzo panel."""

    VERSION = 1
    # 1.2: Home Assistant's conversation agents answer edit sessions; the built-in agent's
    # provider, model, URL and API key are gone (`async_migrate_entry`).
    MINOR_VERSION = 2

    def __init__(self):
        self._options = {}
        self._install = None
        self._install_error = None
        # Whether Terrazzo keeps the add-on up to date: it installed it here, or found it running.
        self._use_addon = False

    async def async_step_user(self, user_input=None):
        if self._async_current_entries():
            return self.async_abort(reason="single_instance_allowed")
        if user_input is not None:
            self._options = clean_options(user_input)
            return await self.async_step_designs()
        return self.async_show_form(step_id="user", data_schema=_schema(self.hass, {}))

    async def async_step_reconfigure(self, user_input=None):
        """The add-on and assistant steps again, for an entry that exists."""
        self._options = dict(self._get_reconfigure_entry().options)
        return await self.async_step_designs()

    async def async_step_designs(self, user_input=None):
        """Offer the private Card Designs add-on, only where a Supervisor can run it and it isn't
        running already. Without it the app's designs come from ha.coo.ee."""
        if design_server.can_install(self.hass):
            found = await design_server.async_find(self.hass, fresh=True)
            # A stopped add-on is managed only once this flow starts it (install_addon).
            self._use_addon = found is not None and found.get("state") == "started"
            if found is None or found.get("state") != "started":
                return self.async_show_menu(step_id="designs", menu_options=["install_addon", "assistants"])
        return await self.async_step_assistants()

    async def async_step_install_addon(self, user_input=None):
        """Adds the repository, installs and starts the add-on, with Home Assistant's progress
        spinner while the Supervisor pulls the image."""
        if self._install is None:
            self._install_error = None
            self._install = self.hass.async_create_task(design_server.async_install(self.hass))
        if not self._install.done():
            return self.async_show_progress(
                step_id="install_addon", progress_action="install_addon", progress_task=self._install
            )
        task, self._install = self._install, None
        try:
            task.result()
        except asyncio.CancelledError:
            self._install_error = "cancelled"
        except design_server.InstallFailed as failure:
            self._install_error = str(failure)
        if self._install_error:
            return self.async_show_progress_done(next_step_id="addon_failed")
        self._use_addon = True
        return self.async_show_progress_done(next_step_id="assistants")

    async def async_step_addon_failed(self, user_input=None):
        """Says why the add-on didn't install; continuing carries on with ha.coo.ee's designs."""
        if user_input is not None:
            return await self.async_step_assistants()
        return self.async_show_form(
            step_id="addon_failed",
            data_schema=vol.Schema({}),
            description_placeholders={
                "error": self._install_error or "unknown",
                "repository": onboarding.ADDON_REPOSITORY,
            },
        )

    async def async_step_assistants(self, user_input=None):
        """Which of the AI agents Home Assistant has may edit dashboards (their own "Terrazzo
        dashboards" AI tool, ticked here instead of in each agent's options), which one answers
        the panel's dashboard chat, and where AI apps outside Home Assistant connect."""
        agents = _ai_agents(self.hass)
        by_id = {agent.entity_id: agent for agent in agents}
        if user_input is not None:
            chosen = set(user_input.get("assistants") or ())
            edit_agent = (user_input.get(CONF_AGENT) or "").strip()
            if edit_agent in by_id:
                chosen.add(edit_agent)  # The chat's agent can't answer without the tools.
            for agent in agents:
                on = agent.entity_id in chosen
                if on != agent.tools_on:
                    _set_tools(self.hass, agent, on)
            self._options[CONF_AGENT] = edit_agent
            self._options[CONF_MCP_USER] = user_input.get(CONF_MCP_USER) or MCP_OFF
            self._options[CONF_MCP_ACCESS] = user_input.get(CONF_MCP_ACCESS, MCP_DRAFTS)
            return self._finish()

        fields = {}
        if agents:
            fields[vol.Optional(
                "assistants", default=[agent.entity_id for agent in agents if agent.tools_on]
            )] = SelectSelector(
                SelectSelectorConfig(
                    options=[SelectOptionDict(value=a.entity_id, label=a.label) for a in agents],
                    multiple=True,
                    mode=SelectSelectorMode.LIST,
                )
            )
        current = self._options.get(CONF_AGENT) or ""
        if not current and len(agents) == 1:
            current = agents[0].entity_id
        fields[vol.Optional(CONF_AGENT, description={"suggested_value": current} if current else None)] = (
            ConversationAgentSelector()
        )
        _mcp_fields(fields, self._options, await _mcp_user_options(self.hass))
        return self.async_show_form(
            step_id="assistants",
            data_schema=vol.Schema(fields),
            description_placeholders={
                "api": API_NAME,
                "agents": (
                    "Tick the AI agents that may read and draft your dashboards."
                    if agents
                    else "You have no AI agents yet. Add an AI integration (Anthropic, OpenAI, "
                    "Google Gemini, Ollama, …) under Settings → Devices & services, then open this "
                    "step again with Reconfigure."
                ),
                "mcp": _mcp_hint(self.hass),
            },
        )

    def _finish(self):
        options = clean_options(self._options)
        data = {DATA_USE_ADDON: True} if self._use_addon else {}
        if self.source == config_entries.SOURCE_RECONFIGURE:
            return self.async_update_reload_and_abort(
                self._get_reconfigure_entry(), options=options, data_updates=data
            )
        return self.async_create_entry(title=DEFAULT_TITLE, data=data, options=options)

    async def async_step_import(self, import_data):
        """A first start with a `terrazzo:` YAML block; later starts update the entry in setup."""
        if self._async_current_entries():
            return self.async_abort(reason="already_configured")
        return self.async_create_entry(title=DEFAULT_TITLE, data={}, options=clean_options(import_data))

    @staticmethod
    @callback
    def async_get_options_flow(config_entry):
        return TerrazzoOptionsFlow(config_entry)


class TerrazzoOptionsFlow(config_entries.OptionsFlow):
    """Change the sidebar title, the first dashboard, the MCP server's user and the conversation
    agent that answers edit sessions; the panel reloads in place."""

    def __init__(self, config_entry):
        # Not `self.config_entry`: newer HA sets that itself and warns when a flow assigns it.
        self._entry = config_entry

    async def async_step_init(self, user_input=None):
        if user_input is not None:
            return self.async_create_entry(title="", data=clean_options(user_input))
        return self.async_show_form(
            step_id="init",
            data_schema=_schema(self.hass, self._entry.options, await _mcp_user_options(self.hass)),
        )
