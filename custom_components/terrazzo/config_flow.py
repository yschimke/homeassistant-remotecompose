"""Set Terrazzo up from Settings → Devices & services; YAML is imported into the same entry.

A first setup asks nothing: Terrazzo works as it is. **Reconfigure** on the entry holds the extras, each
on its own: Home Assistant's AI agents (`assistants`), an AI app outside it (`connect`) and the private
Card Designs add-on (`install_addon`, only under a Supervisor and while the add-on isn't running).
"""
import asyncio

import voluptuous as vol
from homeassistant import config_entries
from homeassistant.core import callback
from homeassistant.helpers import llm
from homeassistant.helpers.selector import (
    ConversationAgentSelector,
    SelectOptionDict,
    SelectSelector,
    SelectSelectorConfig,
    SelectSelectorMode,
)

from . import ai_agents, app_connection, design_server, onboarding
from .assist_chat import HOME_ASSISTANT_API
from .llm_tools import API_ID, API_NAME

from .const import (
    CONF_AGENT,
    CONF_DASHBOARD,
    CONF_HOSTED_DESIGNS,
    CONF_MCP_ACCESS,
    CONF_MCP_USER,
    CONF_STRONG_AGENT,
    DATA_APP_USER,
    DATA_USE_ADDON,
    DEFAULT_TITLE,
    DOMAIN,
    KEPT_OPTIONS,
    MCP_DRAFTS,
    MCP_FULL,
    MCP_OFF,
    clean_options,
    mcp_access,
)


def _lovelace_dashboards(hass):
    data = hass.data.get("lovelace")
    dashboards = getattr(data, "dashboards", None)
    if dashboards is None and isinstance(data, dict):
        dashboards = data.get("dashboards")
    return dashboards or {}


def _dashboard_options(hass):
    """Lovelace dashboards by URL path. Lovelace's data shape differs across HA releases."""
    dashboards = _lovelace_dashboards(hass)
    options = []
    for url_path, dashboard in dashboards.items():
        if not url_path or url_path == "lovelace":
            continue  # The default Overview; the panel's picker offers it when it can draw it.
        config = getattr(dashboard, "config", None) or {}
        title = config.get("title") if isinstance(config, dict) else None
        label = f"{title} ({url_path})" if title else url_path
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


def _access_selector(mode=SelectSelectorMode.LIST):
    return SelectSelector(
        SelectSelectorConfig(
            options=[
                SelectOptionDict(value=MCP_DRAFTS, label="Dashboard drafts only"),
                SelectOptionDict(value=MCP_FULL, label="Dashboard editing and device control"),
            ],
            mode=mode,
        )
    )


def _mcp_fields(fields, options, users):
    current = options.get(CONF_MCP_USER) or MCP_OFF
    if current not in {option["value"] for option in users}:
        current = MCP_OFF  # The chosen user was deleted or deactivated.
    fields[vol.Required(CONF_MCP_USER, default=current)] = SelectSelector(
        SelectSelectorConfig(options=users, mode=SelectSelectorMode.DROPDOWN)
    )
    access = mcp_access(options) if current != MCP_OFF else MCP_DRAFTS
    fields[vol.Optional(CONF_MCP_ACCESS, default=access)] = _access_selector(SelectSelectorMode.DROPDOWN)


def _schema(hass, options, mcp_users):
    """The options form: the optional first dashboard of `/terrazzo`, the MCP server's user (one of
    [mcp_users]), the conversation agent and whether wall displays may use ha.coo.ee's designs."""
    dashboard = options.get(CONF_DASHBOARD) or ""
    fields = {
        vol.Optional(
            CONF_DASHBOARD, description={"suggested_value": dashboard} if dashboard else None
        ): SelectSelector(
            SelectSelectorConfig(
                options=_dashboard_options(hass),
                custom_value=True,
                mode=SelectSelectorMode.DROPDOWN,
            )
        ),
    }
    _mcp_fields(fields, options, mcp_users)
    agent = options.get(CONF_AGENT) or ""
    # The conversation agent that answers edit sessions: any of Home Assistant's, with the
    # "Terrazzo dashboards" API on in its own options (dashboard_agent.py). Empty for none.
    fields[vol.Optional(CONF_AGENT, description={"suggested_value": agent} if agent else None)] = (
        ConversationAgentSelector()
    )
    # Wall displays without the Card Designs add-on (wall.py).
    fields[vol.Optional(CONF_HOSTED_DESIGNS, default=options.get(CONF_HOSTED_DESIGNS, False))] = bool
    return vol.Schema(fields)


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
        self._app_user = None
        self._connected = None

    async def async_step_user(self, user_input=None):
        if self._async_current_entries():
            return self.async_abort(reason="single_instance_allowed")
        # Under a Supervisor the add-on may be here already, from an earlier setup.
        self._use_addon = (await self._addon_state()) == "started"
        if user_input is not None:
            return self._finish()
        return self.async_show_form(step_id="user", data_schema=vol.Schema({}))

    async def async_step_reconfigure(self, user_input=None):
        """The extras, one at a time, for an entry that exists."""
        entry = self._get_reconfigure_entry()
        self._options = dict(entry.options)
        self._app_user = entry.data.get(DATA_APP_USER)
        extras = ["assistants", "connect"]
        if design_server.can_install(self.hass):
            state = await self._addon_state()
            # A stopped add-on is managed only once this flow starts it (install_addon).
            self._use_addon = state == "started"
            if state != "started":
                extras.append("install_addon")
        return self.async_show_menu(step_id="reconfigure", menu_options=extras)

    async def _addon_state(self):
        """The Card Designs add-on's state; None where it isn't installed or can't be."""
        if not design_server.can_install(self.hass):
            return None
        found = await design_server.async_find(self.hass, fresh=True)
        return found.get("state") if found is not None else None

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
        return self.async_show_progress_done(next_step_id="addon_ready")

    async def async_step_addon_ready(self, user_input=None):
        return self._finish()

    async def async_step_addon_failed(self, user_input=None):
        """Says why the add-on didn't install; designs keep coming from ha.coo.ee."""
        if user_input is not None:
            return self.async_abort(reason="addon_not_installed")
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
        dashboards" AI tool, ticked here instead of in each agent's options), and which one answers
        the panel's dashboard chat. Also what a new agent lacks: longer replies, and Home Assistant's
        own tools for administrators, each only where an agent here can have it."""
        agents = ai_agents.async_list(self.hass)
        if not agents:
            return self.async_abort(reason="no_agents")
        by_id = {agent.entity_id: agent for agent in agents}
        # The one that takes the chat's harder requests has whatever tools the chat's agent has.
        strong = self._options.get(CONF_STRONG_AGENT)
        listed = [
            agent
            for agent in agents
            if not strong
            or agent.subentry.subentry_id != strong
            or agent.entity_id == self._options.get(CONF_AGENT)
        ]
        # Home Assistant 2026.12 and later.
        has_home_tools = any(api.id == HOME_ASSISTANT_API for api in llm.async_get_apis(self.hass))
        if user_input is not None:
            chosen = set(user_input.get("assistants") or ())
            edit_agent = (user_input.get(CONF_AGENT) or "").strip()
            if edit_agent in by_id:
                chosen.add(edit_agent)  # The chat's agent can't answer without the tools.
            longer = user_input.get("longer_answers", False)
            for agent in listed:
                on = agent.entity_id in chosen
                changes = {API_ID: on}
                if has_home_tools:
                    changes[HOME_ASSISTANT_API] = agent.entity_id in (user_input.get("home_tools") or ())
                ai_agents.async_change(self.hass, agent, changes, longer_answers=on and longer)
            if edit_agent != self._options.get(CONF_AGENT) or not user_input.get("harder_requests", False):
                self._options[CONF_STRONG_AGENT] = ""
            self._options[CONF_AGENT] = edit_agent
            # Read again: its tools just changed, and the helper gets the same.
            agent = next((a for a in ai_agents.async_list(self.hass) if a.entity_id == edit_agent), None)
            if agent is not None and agent.stronger and user_input.get("harder_requests", False):
                self._options[CONF_STRONG_AGENT] = ai_agents.async_add_stronger(self.hass, agent)
                ai_agents.async_match(self.hass, agent, self._options[CONF_STRONG_AGENT])
            return self._finish()

        current = self._options.get(CONF_AGENT) or ""
        if not current and len(listed) == 1:
            current = listed[0].entity_id
        pick = SelectSelector(
            SelectSelectorConfig(
                options=[SelectOptionDict(value=a.entity_id, label=a.label) for a in listed],
                multiple=True,
                mode=SelectSelectorMode.LIST,
            )
        )
        fields = {
            vol.Optional(
                "assistants", default=[agent.entity_id for agent in listed if agent.tools_on]
            ): pick,
            vol.Optional(
                CONF_AGENT, description={"suggested_value": current} if current else None
            ): ConversationAgentSelector(),
        }
        if any(agent.short_answers for agent in listed):
            fields[vol.Optional("longer_answers", default=True)] = bool
        if any(agent.stronger for agent in listed):
            # On until someone has set a chat agent up and left it off.
            fields[vol.Optional("harder_requests", default=bool(strong) or not self._options.get(CONF_AGENT))] = bool
        if has_home_tools:
            on = [a.entity_id for a in listed if onboarding.has_api(a.apis, HOME_ASSISTANT_API)]
            fields[vol.Optional("home_tools", default=on)] = pick
        return self.async_show_form(
            step_id="assistants",
            data_schema=vol.Schema(fields),
            description_placeholders={"api": API_NAME},
        )

    async def async_step_connect(self, user_input=None):
        """An AI app outside Home Assistant: one that signs in, or a command line tool."""
        return self.async_show_menu(step_id="connect", menu_options=["connect_app", "connect_cli"])

    async def async_step_connect_app(self, user_input=None):
        """An app that asks for an address and then signs in to Home Assistant (Claude, ChatGPT). It
        connects from its maker's servers, so the home needs a public address."""
        url = app_connection.public_url(self.hass)
        if url is None:
            return self.async_abort(reason="no_public_url")

        async def details(user):
            username, password = await app_connection.async_sign_in(self.hass, user)
            return {"url": url, "username": username, "password": password}

        return await self._connect("connect_app", user_input, details)

    async def async_step_connect_cli(self, user_input=None):
        """A tool on the person's own computer that takes an address and a token (Claude Code)."""

        async def details(user):
            token = await app_connection.async_token(self.hass, user)
            url = app_connection.nearest_url(self.hass)
            return {
                "url": url,
                "token": token,
                "command": f"claude mcp add --transport http terrazzo {url} "
                f'--header "Authorization: Bearer {token}"',
                "codex": f"codex mcp add terrazzo --url {url} --bearer-token-env-var TERRAZZO_TOKEN",
            }

        return await self._connect("connect_cli", user_input, details)

    async def _connect(self, step_id, user_input, details):
        """Asks what the app may do, then makes what it signs in with (`details`) and shows it, once.
        Nothing is made or changed before that first answer."""
        if user_input is None:
            made = await app_connection.async_find(self.hass, self._app_user)
            current = self._options.get(CONF_MCP_USER)
            access = mcp_access(self._options) if made and current == made.id else MCP_DRAFTS
            return self.async_show_form(
                step_id=step_id,
                data_schema=vol.Schema(
                    {vol.Required(CONF_MCP_ACCESS, default=access): _access_selector()}
                ),
                description_placeholders={"note": await self._replaced_note(made)},
                last_step=False,
            )
        user = await app_connection.async_ensure_user(self.hass, self._app_user)
        self._app_user = user.id
        self._options[CONF_MCP_USER] = user.id
        self._options[CONF_MCP_ACCESS] = user_input[CONF_MCP_ACCESS]
        self._connected = await details(user)
        # Saved now, so that what is shown works while it is still on the screen.
        self.hass.config_entries.async_update_entry(
            self._get_reconfigure_entry(),
            options=clean_options(self._options),
            data={**self._get_reconfigure_entry().data, DATA_APP_USER: user.id},
        )
        return self._show_connected(f"{step_id}_done")

    async def _replaced_note(self, made):
        """What continuing takes away: Terrazzo serves one user, so apps connected as another one
        picked in the options stop working."""
        current = self._options.get(CONF_MCP_USER)
        if not current or (made is not None and current == made.id):
            return ""
        user = await self.hass.auth.async_get_user(current)
        if user is None:
            return ""
        return (
            f"AI apps connect as **{user.name}** today. They use the new user from now on, so connect "
            "them again after this."
        )

    def _show_connected(self, step_id):
        return self.async_show_form(
            step_id=step_id,
            data_schema=vol.Schema({}),
            description_placeholders=self._connected,
            last_step=True,
        )

    async def async_step_connect_app_done(self, user_input=None):
        return self.async_abort(reason="app_connected")

    async def async_step_connect_cli_done(self, user_input=None):
        return self.async_abort(reason="app_connected")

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
    """Change the first dashboard, the MCP server's user and the conversation agent that answers
    edit sessions; the panel reloads in place."""

    def __init__(self, config_entry):
        # Not `self.config_entry`: newer HA sets that itself and warns when a flow assigns it.
        self._entry = config_entry

    async def async_step_init(self, user_input=None):
        if user_input is not None:
            kept = {key: self._entry.options[key] for key in KEPT_OPTIONS if key in self._entry.options}
            if user_input.get(CONF_AGENT) != self._entry.options.get(CONF_AGENT):
                kept.pop(CONF_STRONG_AGENT, None)  # It was the other agent's helper.
            return self.async_create_entry(title="", data=clean_options({**kept, **user_input}))
        return self.async_show_form(
            step_id="init",
            data_schema=_schema(self.hass, self._entry.options, await _mcp_user_options(self.hass)),
        )
