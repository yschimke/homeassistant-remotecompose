"""Serve the local Terrazzo renderer; all data access stays with HA's user session.

The optional MCP server (`mcp_view.py`) is the one exception: off by default, and when on it
serves exactly one chosen HA user of this instance, with that user's own tokens and permissions.
Dashboard edit sessions (`edits.py`) hold an agent's drafts until a person applies one with their
own session. The app's notifications, while it holds no websocket, are held here too (`push.py`):
the app is woken with a content-free FCM message and collects them with its own session.
A Terrazzo page on another site can ask for its origin to be allowed (`web_origins.py`); only an
admin's fix of the repair it raises changes HA's HTTP config.
With a conversation agent chosen in the options, one of Home Assistant's own (OpenAI, Gemini,
Anthropic, Ollama, …) answers edit sessions as the person who started them (`dashboard_agent.py`),
through the dashboard tools registered as an LLM API (`llm_api.py`); like any agent it only
drafts, and a person applies.
Wall displays (`wall.py`) read dashboards as a grid and their cards' designs and values with a
user's own access token, and their taps run as that user.
Clients learn which of these this Home Assistant has, for their user, from `terrazzo/info`
(`info.py`).
"""
from datetime import timedelta
from pathlib import Path

import voluptuous as vol
from homeassistant.components import frontend
from homeassistant.components.http import StaticPathConfig
from homeassistant.config_entries import SOURCE_IMPORT
from homeassistant.const import EVENT_PANELS_UPDATED
from homeassistant.core import callback
from homeassistant.helpers import config_validation as cv
from homeassistant.helpers import issue_registry as ir
from homeassistant.helpers.collection import ItemNotFound
from homeassistant.helpers.dispatcher import async_dispatcher_connect
from homeassistant.helpers.event import async_track_time_interval
from homeassistant.loader import async_get_integration

from .const import (
    DATA_USE_ADDON,
    AGENT_OPTIONS,
    CARD_RESOURCE,
    CARD_URL,
    CONF_DASHBOARD,
    CONF_DEFAULT_DASHBOARD,
    CONF_HOSTED_DESIGNS,
    CONF_MCP_ACCESS,
    CONF_MCP_USER,
    CONF_SIDEBAR_DASHBOARDS,
    CONF_TITLE,
    CONF_TOP_LEVEL_DASHBOARDS,
    DATA_CARD_RESOURCE,
    DATA_DEFAULT_PANEL_STATE,
    DEFAULT_TITLE,
    DOMAIN,
    LEGACY_AGENT_OPTIONS,
    PANEL_URL_PATH,
    STATIC_URL,
    TOP_LEVEL_MODES,
    TOP_LEVEL_OFF,
    clean_options,
    mcp_access,
)
from . import (
    camera_frame,
    card_writer_runs,
    custom_card_builds,
    dashboard_agent,
    design_account,
    design_selections,
    design_server,
    edits,
    info,
    llm_api,
    panels,
    phone_link,
    preview_data,
    push,
    wall,
    wall_manage,
    wall_panel_device,
    wall_panels,
    web_origins,
)
from .mcp_view import TerrazzoMcpMetadataView, TerrazzoMcpView

# How soon the **Drafts** sidebar item goes once its last draft expires; any other change to a draft
# is seen at once.
DRAFTS_CHECK_INTERVAL = timedelta(minutes=10)
ISSUE_SIDEBAR_COPIES = "sidebar_copies"

CONFIG_SCHEMA = vol.Schema(
    {
        DOMAIN: vol.Schema(
            {
                vol.Optional(CONF_DASHBOARD, default=""): cv.string,
                vol.Optional(CONF_TITLE, default=DEFAULT_TITLE): cv.string,
                vol.Optional(CONF_TOP_LEVEL_DASHBOARDS, default=TOP_LEVEL_OFF): vol.In(
                    TOP_LEVEL_MODES
                ),
                vol.Optional(CONF_SIDEBAR_DASHBOARDS, default=[]): vol.All(
                    cv.ensure_list, [cv.string]
                ),
                vol.Optional(CONF_DEFAULT_DASHBOARD, default=""): cv.string,
            }
        )
    },
    extra=vol.ALLOW_EXTRA,
)


async def async_setup(hass, config):
    """Carry a `terrazzo:` YAML block into the config entry, which owns the panel."""
    if DOMAIN in config:
        options = clean_options(config[DOMAIN])
        if entries := hass.config_entries.async_entries(DOMAIN):
            # The MCP server's user, the conversation agent and the use of ha.coo.ee are chosen in
            # the UI only; YAML leaves them as they were.
            options[CONF_MCP_USER] = entries[0].options.get(CONF_MCP_USER, "")
            options[CONF_MCP_ACCESS] = mcp_access(entries[0].options)
            options[CONF_HOSTED_DESIGNS] = entries[0].options.get(CONF_HOSTED_DESIGNS, False)
            for key in AGENT_OPTIONS:
                options[key] = entries[0].options.get(key, options[key])
            # HA refuses new flows once the single entry exists, so update it in place. This runs
            # before the entry is set up, which then reads these options.
            if dict(entries[0].options) != options:
                hass.config_entries.async_update_entry(entries[0], options=options)
        else:
            hass.async_create_task(
                hass.config_entries.flow.async_init(
                    DOMAIN, context={"source": SOURCE_IMPORT}, data=options
                )
            )
        # YAML is re-imported on every start, so it would undo edits made in the UI.
        ir.async_create_issue(
            hass,
            DOMAIN,
            "yaml_overrides_ui",
            is_fixable=False,
            severity=ir.IssueSeverity.WARNING,
            translation_key="yaml_overrides_ui",
        )
    else:
        ir.async_delete_issue(hass, DOMAIN, "yaml_overrides_ui")
    return True


async def async_migrate_entry(hass, entry):
    """1.1 → 1.2: the built-in agent's provider, model, URL and API key go; Home Assistant's own
    conversation agents answer edit sessions now, chosen afresh in the options."""
    if entry.version > 1:
        return False  # A newer Terrazzo's entry: don't guess at it.
    if entry.minor_version < 2:
        old = entry.options
        # Was it on? Off while the provider was "off", or a hosted service had no key.
        if old.get("agent_api_key") or (old.get("agent_provider") == "openai_compatible" and old.get("agent_base_url")):
            dashboard_agent.async_moved(hass, old.get("agent_provider"))
        options = {k: v for k, v in old.items() if k not in LEGACY_AGENT_OPTIONS}
        hass.config_entries.async_update_entry(entry, options=options, minor_version=2)
    return True


async def async_setup_entry(hass, entry):
    """Register static assets and an authenticated HA frontend panel at /terrazzo."""
    state = hass.data.setdefault(DOMAIN, {})
    # Static routes can't be removed, so a reloaded entry keeps the first registration.
    if not state.get("static"):
        await hass.http.async_register_static_paths(
            [StaticPathConfig(STATIC_URL, str(Path(__file__).parent / "frontend"), False)]
        )
        state["static"] = True
    # Likewise the MCP views; each request checks the loaded entry's options, so while no user is
    # chosen (or the entry is unloaded) they answer 404.
    if not state.get("mcp"):
        hass.http.register_view(TerrazzoMcpView(hass))
        hass.http.register_view(TerrazzoMcpMetadataView(hass))
        state["mcp"] = True
    # Edit sessions outlive a reload of the entry; their commands are registered once, like the views.
    if "edits" not in state:
        state["edits"] = await edits.Edits.async_load(hass)
        edits.async_register(hass)
    # The chosen conversation agent answers edit sessions while the options name one
    # (dashboard_agent.py).
    if "dashboard_agent" not in state:
        state["dashboard_agent"] = dashboard_agent.async_register(hass)
    # Held notifications for the app's silent push, likewise (push.py).
    if "push" not in state:
        state["push"] = await push.Push.async_load(hass)
        push.async_register(hass)
    # The private card design add-on's API and the app's question for it (design_server.py).
    if not state.get("designs"):
        design_server.async_register(hass)
        state["designs"] = True
    if "design_selections" not in state:
        state["design_selections"] = await design_selections.DesignSelections.async_load(hass)
        design_selections.async_register(hass)
    # Designs the add-on builds for custom cards Terrazzo can't draw (custom_card_builds.py).
    if not state.get("custom_cards"):
        state["card_adapters"] = await card_writer_runs.Adapters.async_load(hass)
        custom_card_builds.async_register(hass)
        # An agent that writes the adapter of one it can't draw either (card_writer_runs.py).
        card_writer_runs.async_register(hass)
        state["custom_cards"] = True
    # The linked card design account and the proxy for its private designs (design_account.py).
    if "design_account" not in state:
        state["design_account"] = await design_account.DesignAccount.async_load(hass)
        design_account.async_register(hass)
    # Wall displays: dashboards as a grid, cards' `.rc` and values, and taps (wall.py).
    if not state.get("wall_views"):
        wall.async_register(hass)
        state["wall_views"] = True
    # The panels among them that say who they are: their settings, and what each is to do
    # (wall_panels.py).
    if "wall_panels" not in state:
        state["wall_panels"] = await wall_panels.WallPanels.async_load(hass)
        wall_panels.async_register(hass)
        wall_panel_device.async_register(hass)
        wall_manage.async_register(hass)
    # A dashboard's current values by a short-lived link, for an agent to draw (preview_data.py).
    if not state.get("preview_data"):
        preview_data.async_register(hass)
        state["preview_data"] = True
    # A Terrazzo page on another site asks for its origin to be allowed (web_origins.py).
    if not state.get("web_origins"):
        web_origins.async_register(hass)
        state["web_origins"] = True
    # `terrazzo.save_camera_picture`: a picture of a camera that only streams (camera_frame.py).
    if not state.get("camera_pictures"):
        camera_frame.async_register(hass)
        state["camera_pictures"] = True
    # The dashboard tools as an LLM API, for the conversation agents the person already has
    # (llm_api.py): registered once, like the commands, for as long as Home Assistant runs.
    if "llm_api" not in state:
        state["llm_api"] = llm_api.async_register(hass)
    # What a connected phone lets an agent reach, as an LLM API of its own (phone_link.py): the
    # phones are kept only while they are connected, so a reload of the entry keeps them.
    if "phones" not in state:
        state["phones"] = phone_link.async_register(hass)
    # Which of the commands above this user has, and the integration's version (info.py).
    if not state.get("info"):
        info.async_register(hass)
        state["info"] = True
    options = entry.options
    # Static files are served without Cache-Control, so a browser may keep an old release's panel
    # and renderer for hours after an update. Each release gets its own URLs instead.
    version = str((await async_get_integration(hass, DOMAIN)).version)
    state["version"] = version
    # Keep the Card Designs add-on setup installed at least this release (design_server.py), once a
    # run: in the background, since Terrazzo works with an older one meanwhile.
    if (
        entry.data.get(DATA_USE_ADDON)
        and design_server.can_install(hass)
        and state.get("addon_checked") != version
    ):
        state["addon_checked"] = version
        entry.async_create_background_task(
            hass, design_server.async_ensure_updated(hass, version), "terrazzo_addon_update"
        )

    def _save_default_state(default_state):
        data = dict(entry.data)
        if default_state is None:
            if DATA_DEFAULT_PANEL_STATE not in data:
                return
            data.pop(DATA_DEFAULT_PANEL_STATE, None)
        else:
            if data.get(DATA_DEFAULT_PANEL_STATE) == default_state:
                return
            data[DATA_DEFAULT_PANEL_STATE] = default_state
        hass.config_entries.async_update_entry(entry, data=data)

    panel_manager = panels.TerrazzoPanelManager(
        hass,
        default_state=entry.data.get(DATA_DEFAULT_PANEL_STATE),
        on_default_state_changed=_save_default_state,
        has_drafts=lambda: edits.has_open_drafts(hass),
        on_copies_hidden=lambda dashboards: _async_say_copies_gone(hass, dashboards),
    )
    state["panel_manager"] = panel_manager
    await panel_manager.async_configure(options, version)

    # A callback, so the bus runs it in the event loop: a plain function would run in an executor
    # thread, where hass.async_create_task is unsafe and the sync coroutine is never awaited.
    @callback
    def _sync_panels(_event):
        hass.async_create_task(panel_manager.async_sync())

    @callback
    def _sync_drafts(_change):
        # An agent's turn changes its session every moment; the sidebar item rarely.
        if panel_manager.drafts_changed():
            hass.async_create_task(panel_manager.async_sync())

    entry.async_on_unload(async_dispatcher_connect(hass, edits.SIGNAL_SESSION, _sync_drafts))
    entry.async_on_unload(async_track_time_interval(hass, _sync_drafts, DRAFTS_CHECK_INTERVAL))
    entry.async_on_unload(hass.bus.async_listen(EVENT_PANELS_UPDATED, _sync_panels))
    entry.async_on_unload(hass.bus.async_listen("lovelace_updated", _sync_panels))
    # Before the update listener: recording the resource in the entry must not reload it.
    await _async_add_card_resource(hass, entry)
    entry.async_on_unload(entry.add_update_listener(_async_options_updated))
    # The agent's setup repairs, for the options as they now stand (dashboard_agent.py).
    # The entry isn't marked loaded until this returns, so it is named.
    dashboard_agent.async_check(hass, entry)
    # Each wall panel's device and entities (wall_panel_device.py).
    wall_panel_device.async_keep_devices(hass, entry)
    await hass.config_entries.async_forward_entry_setups(entry, wall_panel_device.PLATFORMS)
    return True


@callback
def _async_say_copies_gone(hass, dashboards):
    """Raises a repair while [dashboards], which only Terrazzo's retired sidebar copies showed, are
    still hidden from the sidebar; clears it once none is."""
    if not dashboards:
        ir.async_delete_issue(hass, DOMAIN, ISSUE_SIDEBAR_COPIES)
        return
    ir.async_create_issue(
        hass,
        DOMAIN,
        ISSUE_SIDEBAR_COPIES,
        is_fixable=False,
        severity=ir.IssueSeverity.WARNING,
        translation_key=ISSUE_SIDEBAR_COPIES,
        translation_placeholders={"dashboards": ", ".join(dashboards)},
        learn_more_url="/config/lovelace/dashboards",
    )


async def async_unload_entry(hass, entry):
    """Take Terrazzo's panels out of the sidebar; the static code stays served until restart."""
    if not await hass.config_entries.async_unload_platforms(entry, wall_panel_device.PLATFORMS):
        return False
    panel_manager = hass.data.get(DOMAIN, {}).get("panel_manager")
    if panel_manager is not None:
        await panel_manager.async_unload()
    else:
        frontend.async_remove_panel(hass, PANEL_URL_PATH)
    return True


async def async_remove_config_entry_device(hass, entry, device):
    """Whether somebody may delete [device], a wall panel: not while it is connected."""
    return wall_panel_device.async_remove_device(hass, device)


async def async_remove_entry(hass, entry):
    """Delete the card resource if Terrazzo added it and it is still there, and the agent's setup
    repairs, which are about this entry."""
    for issue in (dashboard_agent.ISSUE_MOVED, dashboard_agent.ISSUE_NO_TOOLS, ISSUE_SIDEBAR_COPIES):
        ir.async_delete_issue(hass, DOMAIN, issue)
    if (resource_id := entry.data.get(DATA_CARD_RESOURCE)) and (
        resources := await _async_storage_resources(hass)
    ):
        try:
            await resources.async_delete_item(resource_id)
        except ItemNotFound:
            pass


async def _async_storage_resources(hass):
    """Lovelace's resource collection when it is editable (storage mode), else None."""
    lovelace = hass.data.get("lovelace")
    if isinstance(lovelace, dict):  # Before LovelaceData, HA kept a plain dict here.
        mode, resources = lovelace.get("resource_mode"), lovelace.get("resources")
    else:
        mode, resources = getattr(lovelace, "resource_mode", None), getattr(lovelace, "resources", None)
    if mode != "storage" or resources is None:
        return None
    if not resources.loaded:
        await resources.async_load()
        resources.loaded = True
    return resources


async def _async_add_card_resource(hass, entry):
    """Add the Remote Compose card as a Lovelace resource, once.

    A real resource rather than `frontend.add_extra_js_url`: Lovelace loads resources after HA's
    scoped custom-element registry is in place, where an extra module can define the element too
    early and lose it (home-assistant/frontend#53890), and Cast receivers load only resources.
    It is added once: a user who deletes it keeps it deleted. In YAML mode the resource list is
    the user's to edit, so the docs give the line to add.

    Its URL names the release (`?v=1.8.0`), brought up to date on each start: HA's service worker
    answers a URL it knows from its cache first, so a page would run the last release's card.
    """
    if (resources := await _async_storage_resources(hass)) is None:
        return
    url = f"{CARD_URL}?v={(await async_get_integration(hass, DOMAIN)).version}"
    ours = [item for item in resources.async_items() if CARD_RESOURCE.fullmatch(item.get("url", ""))]
    for item in ours:
        if item["url"] != url:
            await resources.async_update_item(item["id"], {"url": url})
    if DATA_CARD_RESOURCE in entry.data:
        return
    if ours or any(item.get("url", "").split("?")[0] == CARD_URL for item in resources.async_items()):
        resource_id = None  # The user's own resource; never delete it.
    else:
        resource_id = (await resources.async_create_item({"res_type": "module", "url": url}))["id"]
    hass.config_entries.async_update_entry(entry, data={**entry.data, DATA_CARD_RESOURCE: resource_id})


async def _async_options_updated(hass, entry):
    state = hass.data.get(DOMAIN, {})
    panel_manager = state.get("panel_manager")
    if panel_manager is None:
        await hass.config_entries.async_reload(entry.entry_id)
        return
    # Updating entry.data (default_panel ownership) fires the update listener without changing options.
    if dict(entry.options) == panel_manager.options:
        return
    version = state.get("version") or str((await async_get_integration(hass, DOMAIN)).version)
    await panel_manager.async_configure(entry.options, version)
    dashboard_agent.async_check(hass, entry)
