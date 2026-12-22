"""Terrazzo's pages in Home Assistant's frontend.

Home Assistant's sidebar lists its own dashboards, so Terrazzo adds none of them a second time. Its
one sidebar item is **Drafts**, for administrators, while a dashboard has a draft open. `/terrazzo`
stays at its address, out of the sidebar, for wall panels and bookmarks. So do the `/terrazzo-<slug>`
pages of the copies an older Terrazzo could add there.
"""

from __future__ import annotations

import asyncio
import logging
from typing import Any

from .const import (
    CONF_DASHBOARD,
    CONF_SIDEBAR_DASHBOARDS,
    CONF_TITLE,
    CONF_TOP_LEVEL_DASHBOARDS,
    DEFAULT_TITLE,
    DRAFTS_URL_PATH,
    PANEL_PREFIX,
    PANEL_URL_PATH,
    STATIC_URL,
    TOP_LEVEL_OFF,
    TOP_LEVEL_SELECTED,
)

_LOGGER = logging.getLogger(__name__)
DEFAULT_DASHBOARD_ICON = "mdi:view-dashboard"
DRAFTS_TITLE = "Drafts"
DRAFTS_ICON = "mdi:inbox"


def panel_url_path(dashboard_url_path: str | None) -> str:
    """The top-level Terrazzo frontend panel URL path for a Lovelace dashboard."""
    slug = "lovelace" if dashboard_url_path in (None, "", "lovelace") else str(dashboard_url_path).strip()
    return f"{PANEL_PREFIX}{slug}"


def normalize_dashboard_key(url_path: str | None) -> str:
    """Canonical key for matching configured dashboard URL paths (Overview is `'lovelace'`)."""
    if url_path in (None, "", "lovelace"):
        return "lovelace"
    return str(url_path).strip()


def lovelace_dashboards(hass: Any) -> dict[str | None, Any]:
    """Lovelace's dashboards mapping across Home Assistant releases."""
    data = hass.data.get("lovelace")
    dashboards = getattr(data, "dashboards", None)
    if dashboards is None and isinstance(data, dict):
        dashboards = data.get("dashboards")
    return dashboards if isinstance(dashboards, dict) else {}


def _frontend_panels(hass: Any, frontend_mod: Any) -> dict[str, Any]:
    key = getattr(frontend_mod, "DATA_PANELS", "frontend_panels")
    panels = hass.data.get(key)
    if panels is None and key != "frontend_panels":
        panels = hass.data.get("frontend_panels")
    return panels if isinstance(panels, dict) else {}


def _frontend_panels_config(hass: Any, frontend_mod: Any) -> dict[str, Any]:
    key = getattr(frontend_mod, "DATA_PANELS_CONFIG", "frontend_panels_config")
    cfg = hass.data.get(key)
    if cfg is None and key != "frontend_panels_config":
        cfg = hass.data.get("frontend_panels_config")
    return cfg if isinstance(cfg, dict) else {}


def _is_terrazzo_managed(panel: Any) -> bool:
    config = getattr(panel, "config", None)
    return isinstance(config, dict) and bool(config.get("terrazzo_managed"))


def _dashboard_flag(
    key: str,
    dashboard: Any,
    panels: dict[str, Any],
    panels_config: dict[str, Any],
    flag: str,
    default: bool,
) -> bool:
    """A Lovelace dashboard's effective sidebar [flag], honoring frontend panel overrides."""
    raw = getattr(dashboard, "config", None)
    for source in (panels_config.get(key), raw):
        if isinstance(source, dict) and flag in source:
            return bool(source[flag])
    return bool(getattr(panels.get(key), flag, default))


def _iter_lovelace_dashboards(hass: Any) -> list[tuple[str, Any]]:
    """Deduplicated `(canonical_url_path, dashboard)` pairs from Lovelace."""
    dashboards = lovelace_dashboards(hass)
    has_named_lovelace = "lovelace" in dashboards
    items: list[tuple[str, Any]] = []
    seen: set[str] = set()
    for raw_path, dashboard in dashboards.items():
        if raw_path is None and has_named_lovelace:
            continue
        key = normalize_dashboard_key(raw_path)
        if key in seen:
            continue
        seen.add(key)
        items.append((key, dashboard))
    return items


def promoted_dashboards(
    hass: Any, options: dict[str, Any], frontend_mod: Any = None
) -> dict[str, dict[str, Any]]:
    """The dashboards an older Terrazzo put in the sidebar a second time, by canonical path:
    whether each needs an administrator, and whether Home Assistant's own is `hidden` from the
    sidebar, where the copy stood in for it."""
    mode = options.get(CONF_TOP_LEVEL_DASHBOARDS, TOP_LEVEL_OFF)
    if mode == TOP_LEVEL_OFF:
        return {}
    selected = {
        normalize_dashboard_key(item)
        for item in (options.get(CONF_SIDEBAR_DASHBOARDS) or ())
        if str(item or "").strip()
    }
    panels = _frontend_panels(hass, frontend_mod)
    panels_config = _frontend_panels_config(hass, frontend_mod)
    found = {}
    for key, dashboard in _iter_lovelace_dashboards(hass):
        if mode == TOP_LEVEL_SELECTED and key not in selected:
            continue

        def flag(name, default, key=key, dashboard=dashboard):
            return _dashboard_flag(key, dashboard, panels, panels_config, name, default)

        found[key] = {
            "require_admin": flag("require_admin", False),
            "hidden": not flag("show_in_sidebar", True),
        }
    return found


def _custom_panel_config(version: str, extra: dict[str, Any]) -> dict[str, Any]:
    return {
        **extra,
        "version": str(version),
        "terrazzo_managed": True,
        "_panel_custom": {
            "name": "terrazzo-panel",
            "module_url": f"{STATIC_URL}/terrazzo-panel.js?v={version}",
            "embed_iframe": False,
            "trust_external": False,
            "handle_safe_area": False,
        },
    }


def _register_terrazzo_panel(
    hass: Any,
    frontend_mod: Any,
    *,
    url_path: str,
    title: str,
    icon: str,
    require_admin: bool,
    show_in_sidebar: bool,
    config: dict[str, Any],
    update: bool,
) -> None:
    frontend_mod.async_register_built_in_panel(
        hass,
        component_name="custom",
        sidebar_title=title,
        sidebar_icon=icon,
        frontend_url_path=url_path,
        config=config,
        require_admin=require_admin,
        show_in_sidebar=show_in_sidebar,
        update=update,
    )


class TerrazzoPanelManager:
    """Keeps Terrazzo's pages registered, and **Drafts** in the sidebar only while there is one."""

    def __init__(
        self,
        hass: Any,
        frontend_mod: Any = None,
        *,
        default_state: dict[str, Any] | None = None,
        on_default_state_changed: Any = None,
        has_drafts: Any = None,
        on_copies_hidden: Any = None,
    ) -> None:
        self.hass = hass
        self._frontend = frontend_mod
        self._lock = asyncio.Lock()
        self._specs: dict[str, dict[str, Any]] = {}
        self._options: dict[str, Any] = {}
        self._version: str = ""
        self._active: bool = False
        # Whether any dashboard has a draft open (edits.has_open_drafts).
        self._has_drafts = has_drafts or (lambda: False)
        # Told the dashboards only a retired copy showed in the sidebar.
        self._on_copies_hidden = on_copies_hidden
        state = default_state if isinstance(default_state, dict) else {}
        self._previous_default_panel: str | None = state.get("previous")
        self._managed_default_panel: str | None = state.get("managed")
        self._on_default_state_changed = on_default_state_changed

    @property
    def options(self) -> dict[str, Any]:
        return dict(self._options)

    def default_state(self) -> dict[str, Any] | None:
        if self._managed_default_panel is None and self._previous_default_panel is None:
            return None
        return {
            "managed": self._managed_default_panel,
            "previous": self._previous_default_panel,
        }

    def _notify_default_state(self) -> None:
        if self._on_default_state_changed is not None:
            self._on_default_state_changed(self.default_state())

    def _get_frontend(self) -> Any:
        if self._frontend is None:
            from homeassistant.components import frontend

            self._frontend = frontend
        return self._frontend

    async def async_configure(self, options: dict[str, Any], version: str) -> None:
        """Apply new integration options and sync all panels immediately."""
        self._options = dict(options)
        self._version = str(version)
        self._active = True
        await self.async_sync()

    def _desired(self, frontend_mod: Any) -> dict[str, dict[str, Any]]:
        """Every panel Terrazzo registers, by URL path. Only **Drafts** is ever in the sidebar:
        Home Assistant's own dashboards are there already."""
        desired = {
            # Wall panels and bookmarks open this one; it draws any dashboard.
            PANEL_URL_PATH: {
                "title": self._options.get(CONF_TITLE) or DEFAULT_TITLE,
                "icon": DEFAULT_DASHBOARD_ICON,
                "require_admin": False,
                "show_in_sidebar": False,
                "config": {"dashboard": self._options.get(CONF_DASHBOARD, "")},
            },
            # Only an administrator can apply a draft.
            DRAFTS_URL_PATH: {
                "title": DRAFTS_TITLE,
                "icon": DRAFTS_ICON,
                "require_admin": True,
                "show_in_sidebar": bool(self._has_drafts()),
                "config": {"drafts": True},
            },
        }
        # The addresses of retired sidebar copies, which a wall panel may have open.
        for key, dashboard in promoted_dashboards(self.hass, self._options, frontend_mod).items():
            desired.setdefault(
                panel_url_path(key),
                {
                    "title": self._options.get(CONF_TITLE) or DEFAULT_TITLE,
                    "icon": DEFAULT_DASHBOARD_ICON,
                    "require_admin": dashboard["require_admin"],
                    "show_in_sidebar": False,
                    "config": {
                        "dashboard": "" if key == "lovelace" else key,
                        "pinned_dashboard": True,
                    },
                },
            )
        return desired

    async def async_sync(self) -> None:
        """Idempotently reconcile Terrazzo's registered panels with what they should be."""
        if not self._active:
            return
        async with self._lock:
            if not self._active:
                return
            frontend_mod = self._get_frontend()
            panels = _frontend_panels(self.hass, frontend_mod)
            desired = self._desired(frontend_mod)

            for url_path in [path for path in self._specs if path not in desired]:
                self._remove(frontend_mod, panels, url_path)

            for url_path, spec in desired.items():
                existing = panels.get(url_path)
                if existing is not None and not _is_terrazzo_managed(existing):
                    if url_path not in self._specs:
                        _LOGGER.warning(
                            "Skipping Terrazzo panel %s: already owned by %s",
                            url_path,
                            getattr(existing, "component_name", "unknown"),
                        )
                    self._specs.pop(url_path, None)
                    continue
                entry = {**spec, "version": self._version}
                if existing is not None and self._specs.get(url_path) == entry:
                    continue
                # Before registering, which announces the change and may sync again.
                self._specs[url_path] = entry
                frontend_mod.async_register_built_in_panel(
                    self.hass,
                    component_name="custom",
                    sidebar_title=spec["title"],
                    sidebar_icon=spec["icon"],
                    frontend_url_path=url_path,
                    config=_custom_panel_config(self._version, spec["config"]),
                    require_admin=spec["require_admin"],
                    show_in_sidebar=spec["show_in_sidebar"],
                    update=existing is not None,
                )

            if self._on_copies_hidden is not None:
                promoted = promoted_dashboards(self.hass, self._options, frontend_mod)
                self._on_copies_hidden(sorted(k for k, d in promoted.items() if d["hidden"]))
            await self._async_restore_default_panel(frontend_mod)

    def drafts_changed(self) -> bool:
        """Whether the **Drafts** item no longer says what there is, so a sync is due."""
        shown = self._specs.get(DRAFTS_URL_PATH)
        return shown is not None and shown["show_in_sidebar"] != bool(self._has_drafts())

    def _remove(self, frontend_mod: Any, panels: dict[str, Any], url_path: str) -> None:
        self._specs.pop(url_path, None)
        if url_path in panels and _is_terrazzo_managed(panels[url_path]):
            frontend_mod.async_remove_panel(self.hass, url_path, warn_if_unknown=False)

    async def _async_restore_default_panel(self, frontend_mod: Any) -> None:
        """Give Home Assistant back the default dashboard it had before an older Terrazzo made one
        of its sidebar copies the default."""
        system_store_fn = getattr(frontend_mod, "async_system_store", None)
        if system_store_fn is None:
            return
        try:
            system_store = await system_store_fn(self.hass)
        except Exception:
            return
        core = dict((system_store.data or {}).get("core") or {})
        current = core.get("default_panel")
        if isinstance(current, str) and current.startswith(PANEL_PREFIX):
            if self._previous_default_panel:
                core["default_panel"] = self._previous_default_panel
            else:
                core.pop("default_panel", None)
            await system_store.async_set_item("core", core)
        if self.default_state() is not None:
            self._managed_default_panel = None
            self._previous_default_panel = None
            self._notify_default_state()

    async def async_unload(self) -> None:
        """Take every Terrazzo panel out of Home Assistant."""
        async with self._lock:
            self._active = False
            frontend_mod = self._get_frontend()
            panels = _frontend_panels(self.hass, frontend_mod)
            for url_path in list(self._specs):
                self._remove(frontend_mod, panels, url_path)
