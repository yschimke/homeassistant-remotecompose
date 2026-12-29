"""Shared names for the Terrazzo integration."""

import re

DOMAIN = "terrazzo"
PANEL_URL_PATH = "terrazzo"
PANEL_PREFIX = "terrazzo-"
# The **Drafts** sidebar item, which opens the drafts inbox at `/terrazzo?drafts` (terrazzo-panel.js).
DRAFTS_URL_PATH = "terrazzo-drafts"
CONF_DASHBOARD = "dashboard"
CONF_TITLE = "title"
DEFAULT_TITLE = "Terrazzo"
STATIC_URL = "/terrazzo-static"
CARD_URL = f"{STATIC_URL}/remote-compose-card.js"
# The card's Lovelace resource, bare or naming a release: the ones kept at the installed release. Any
# other query is the user's own and is left alone.
CARD_RESOURCE = re.compile(re.escape(CARD_URL) + r"(?:\?v=[0-9.]+)?")
# Entry data: the Lovelace resource id Terrazzo added for the card, or None for the user's own.
DATA_CARD_RESOURCE = "card_resource"
# Entry data: {managed, previous} of a default_panel an older Terrazzo set, until it is given back.
DATA_DEFAULT_PANEL_STATE = "default_panel_state"
# Retired options, kept from an older entry or YAML: which Lovelace dashboards were in the sidebar a
# second time as Terrazzo's. They only keep those `/terrazzo-<slug>` addresses working (panels.py).
CONF_TOP_LEVEL_DASHBOARDS = "top_level_dashboards"
TOP_LEVEL_OFF = "off"
TOP_LEVEL_HIDDEN = "hidden"
TOP_LEVEL_SELECTED = "selected"
TOP_LEVEL_MODES = (TOP_LEVEL_OFF, TOP_LEVEL_HIDDEN, TOP_LEVEL_SELECTED)
# The Lovelace dashboard URL paths of TOP_LEVEL_SELECTED.
CONF_SIDEBAR_DASHBOARDS = "sidebar_dashboards"
# The one of them that was Home Assistant's default dashboard.
CONF_DEFAULT_DASHBOARD = "default_dashboard"
DEFAULT_DASHBOARD_NONE = "none"
# Option: the id of the one Home Assistant user the MCP server serves; empty while it is off.
CONF_MCP_USER = "mcp_user"
# The options form's choice for "no user", since a selector can't offer an empty value.
MCP_OFF = "off"
CONF_MCP_ACCESS = "mcp_access"
MCP_DRAFTS = "drafts"
MCP_FULL = "full"
# Option: the Home Assistant conversation agent (an entity id, `conversation.…`) that answers edit
# sessions (dashboard_agent.py); empty while none does. It reaches the dashboards through the
# "Terrazzo dashboards" LLM API (llm_api.py), which its own options must turn on.
CONF_AGENT = "agent"
# Option: the subentry id of the AI agent that takes the requests CONF_AGENT finds too hard, usually
# the same service's bigger model, which Terrazzo added (`ai_agents.async_add_stronger`); or empty.
CONF_STRONG_AGENT = "strong_agent"
# The built-in agent's options before Home Assistant's agents answered sessions: the migration to
# entry version 1.2 removes them, with the API key.
LEGACY_AGENT_OPTIONS = ("agent_provider", "agent_api_key", "agent_model", "agent_base_url")
# Entry data: True once setup installed or found the Card Designs add-on, so Terrazzo keeps it at
# least as new as itself (design_server.async_ensure_updated), as Z-Wave JS and Matter do theirs.
DATA_USE_ADDON = "use_addon"
# The id of the user made for AI apps outside Home Assistant (app_connection.py).
DATA_APP_USER = "app_user"
# Option: whether wall displays get their designs from ha.coo.ee when this Home Assistant has no Card
# Designs add-on (wall.py), which sends it the shown cards and their entities' states. Off until
# someone turns it on.
CONF_HOSTED_DESIGNS = "hosted_designs"
MCP_URL = "/api/terrazzo/mcp"
# RFC 9728's well-known location for MCP_URL's protected-resource metadata.
MCP_METADATA_URL = f"/.well-known/oauth-protected-resource{MCP_URL}"


AGENT_OPTIONS = (CONF_AGENT, CONF_STRONG_AGENT)
# What the options form doesn't show, so it keeps.
KEPT_OPTIONS = (CONF_TITLE, CONF_TOP_LEVEL_DASHBOARDS, CONF_SIDEBAR_DASHBOARDS, CONF_DEFAULT_DASHBOARD,
                CONF_STRONG_AGENT)


def _clean_dashboard_list(values):
    if isinstance(values, str):
        values = [values]
    seen = []
    for item in values or ():
        path = str(item or "").strip()
        if path and path not in seen:
            seen.append(path)
    return seen


def mcp_access(options):
    """Only pre-profile entries with MCP already enabled inherit the original full tool set."""
    if not options.get(CONF_MCP_USER) or options[CONF_MCP_USER] == MCP_OFF:
        return MCP_DRAFTS
    return MCP_FULL if options.get(CONF_MCP_ACCESS, MCP_FULL) == MCP_FULL else MCP_DRAFTS


def clean_options(values):
    """The entry's options from a form or YAML: a title, a dashboard that may be empty, the retired
    sidebar copies' settings, the MCP server's user (empty for off; YAML never sets it,
    see `async_setup`), the conversation agent that answers edit sessions (empty for none) and
    whether wall displays may use ha.coo.ee's designs (only when turned on)."""
    mcp_user = (values.get(CONF_MCP_USER) or "").strip()
    top_level = (values.get(CONF_TOP_LEVEL_DASHBOARDS) or TOP_LEVEL_OFF).strip()
    if top_level not in TOP_LEVEL_MODES:
        top_level = TOP_LEVEL_OFF
    default_dashboard = (values.get(CONF_DEFAULT_DASHBOARD) or "").strip()
    if default_dashboard == DEFAULT_DASHBOARD_NONE:
        default_dashboard = ""
    return {
        CONF_TITLE: (values.get(CONF_TITLE) or "").strip() or DEFAULT_TITLE,
        CONF_DASHBOARD: (values.get(CONF_DASHBOARD) or "").strip(),
        CONF_TOP_LEVEL_DASHBOARDS: top_level,
        CONF_SIDEBAR_DASHBOARDS: _clean_dashboard_list(values.get(CONF_SIDEBAR_DASHBOARDS)),
        CONF_DEFAULT_DASHBOARD: default_dashboard,
        CONF_MCP_USER: "" if mcp_user == MCP_OFF else mcp_user,
        CONF_MCP_ACCESS: (
            MCP_FULL if mcp_user and mcp_user != MCP_OFF and values.get(CONF_MCP_ACCESS) == MCP_FULL
            else MCP_DRAFTS
        ),
        CONF_AGENT: (values.get(CONF_AGENT) or "").strip(),
        CONF_STRONG_AGENT: (values.get(CONF_STRONG_AGENT) or "").strip(),
        CONF_HOSTED_DESIGNS: values.get(CONF_HOSTED_DESIGNS) is True,
    }
