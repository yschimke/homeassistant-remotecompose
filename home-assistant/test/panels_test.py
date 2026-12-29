"""Terrazzo's pages in the frontend: Drafts, the page wall panels open, and retired copies."""

import asyncio
from dataclasses import dataclass
import importlib.util
from pathlib import Path
import sys
import types
import unittest

ROOT = Path(__file__).resolve().parents[2] / "custom_components/terrazzo"

_pkg = types.ModuleType("_terrazzo_panels_pkg")
_pkg.__path__ = [str(ROOT)]
sys.modules[_pkg.__name__] = _pkg


def _load(name):
    spec = importlib.util.spec_from_file_location(f"{_pkg.__name__}.{name}", ROOT / f"{name}.py")
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


const = _load("const")
panels_mod = _load("panels")


@dataclass
class FakePanel:
    component_name: str
    sidebar_title: str | None
    sidebar_icon: str | None
    frontend_url_path: str
    config: dict | None
    require_admin: bool
    show_in_sidebar: bool


class FakeDashboard:
    def __init__(self, config, loaded=None, error=None):
        self.config = config
        self._loaded = loaded
        self._error = error

    async def async_load(self, force=False):
        if self._error is not None:
            raise self._error
        return self._loaded


class FakeSystemStore:
    def __init__(self, data=None):
        self.data = dict(data or {})
        self.saves = []

    async def async_set_item(self, key, value):
        self.data[key] = dict(value)
        self.saves.append((key, dict(value)))


class FakeFrontend:
    DATA_PANELS = "frontend_panels"
    DATA_PANELS_CONFIG = "frontend_panels_config"

    def __init__(self, system_store=None):
        self.registrations = []
        self.removals = []
        self.system_store = system_store or FakeSystemStore()

    def async_register_built_in_panel(
        self,
        hass,
        component_name,
        sidebar_title=None,
        sidebar_icon=None,
        frontend_url_path=None,
        config=None,
        require_admin=False,
        *,
        update=False,
        show_in_sidebar=True,
    ):
        panels = hass.data.setdefault(self.DATA_PANELS, {})
        if not update and frontend_url_path in panels:
            raise ValueError(f"Overwriting panel {frontend_url_path}")
        panel = FakePanel(
            component_name=component_name,
            sidebar_title=sidebar_title,
            sidebar_icon=sidebar_icon,
            frontend_url_path=frontend_url_path,
            config=config,
            require_admin=require_admin,
            show_in_sidebar=show_in_sidebar,
        )
        panels[frontend_url_path] = panel
        self.registrations.append((frontend_url_path, update, show_in_sidebar, sidebar_title))

    def async_remove_panel(self, hass, frontend_url_path, *, warn_if_unknown=True):
        removed = hass.data.get(self.DATA_PANELS, {}).pop(frontend_url_path, None)
        if removed is not None:
            self.removals.append(frontend_url_path)

    async def async_system_store(self, hass):
        return self.system_store


class FakeHass:
    def __init__(self, dashboards=None, panels=None, panels_config=None):
        self.data = {
            "lovelace": types.SimpleNamespace(dashboards=dict(dashboards or {})),
            FakeFrontend.DATA_PANELS: dict(panels or {}),
            FakeFrontend.DATA_PANELS_CONFIG: dict(panels_config or {}),
        }


def _lovelace_panel(url_path, title, icon="mdi:view-dashboard", show_in_sidebar=True, require_admin=False):
    return FakePanel(
        component_name="lovelace",
        sidebar_title=title,
        sidebar_icon=icon,
        frontend_url_path=url_path,
        config={"mode": "storage"},
        require_admin=require_admin,
        show_in_sidebar=show_in_sidebar,
    )


class PanelsTest(unittest.TestCase):
    def test_mcp_access_defaults_and_upgrade(self):
        pinned = {'mcp_user': 'person'}
        self.assertEqual(const.mcp_access(pinned), 'full')  # Already enabled before upgrade.
        self.assertEqual(const.mcp_access(const.clean_options(pinned)), 'drafts')
        self.assertEqual(const.mcp_access({**pinned, 'mcp_access': 'unknown'}), 'drafts')
        self.assertEqual(const.mcp_access(const.clean_options({**pinned, 'mcp_access': 'full'})), 'full')
        self.assertEqual(const.clean_options({'mcp_user': 'off', 'mcp_access': 'full'})['mcp_access'], 'drafts')

    def test_wall_displays_use_hosted_designs_unless_switched_off(self):
        self.assertIs(const.clean_options({})[const.CONF_HOSTED_DESIGNS], True)
        off = const.clean_options({const.CONF_HOSTED_DESIGNS: False})
        self.assertIs(off[const.CONF_HOSTED_DESIGNS], False)
        self.assertIs(const.clean_options(off)[const.CONF_HOSTED_DESIGNS], False)

    def test_clean_options_normalizes_top_level_fields(self):
        cleaned = const.clean_options(
            {
                const.CONF_TOP_LEVEL_DASHBOARDS: "bogus",
                const.CONF_SIDEBAR_DASHBOARDS: [" kitchen ", "", "kitchen", "living"],
                const.CONF_DEFAULT_DASHBOARD: const.DEFAULT_DASHBOARD_NONE,
            }
        )
        self.assertEqual(cleaned[const.CONF_TOP_LEVEL_DASHBOARDS], const.TOP_LEVEL_OFF)
        self.assertEqual(cleaned[const.CONF_SIDEBAR_DASHBOARDS], ["kitchen", "living"])
        self.assertEqual(cleaned[const.CONF_DEFAULT_DASHBOARD], "")

        selected = const.clean_options(
            {
                const.CONF_TOP_LEVEL_DASHBOARDS: const.TOP_LEVEL_HIDDEN,
                const.CONF_DEFAULT_DASHBOARD: " kitchen ",
            }
        )
        self.assertEqual(selected[const.CONF_TOP_LEVEL_DASHBOARDS], const.TOP_LEVEL_HIDDEN)
        self.assertEqual(selected[const.CONF_DEFAULT_DASHBOARD], "kitchen")

    def test_no_dashboard_is_in_the_sidebar_twice_and_terrazzo_keeps_its_address(self):
        async def run():
            hass = FakeHass(
                dashboards={"kitchen": FakeDashboard({"title": "Kitchen"})},
                panels={"kitchen": _lovelace_panel("kitchen", "Kitchen")},
            )
            fe = FakeFrontend()
            manager = panels_mod.TerrazzoPanelManager(hass, fe)
            await manager.async_configure(const.clean_options({const.CONF_DASHBOARD: "kitchen"}), "1.6.0")
            panels = hass.data[FakeFrontend.DATA_PANELS]
            self.assertEqual(sorted(panels), ["kitchen", "terrazzo", "terrazzo-drafts"])
            self.assertEqual([p for p in panels if panels[p].show_in_sidebar], ["kitchen"])
            # A wall panel's bookmark opens the dashboard as before, for whoever is signed in.
            self.assertEqual(panels["terrazzo"].config["dashboard"], "kitchen")
            self.assertFalse(panels["terrazzo"].require_admin)

            # A sync with nothing new registers nothing, or EVENT_PANELS_UPDATED would loop.
            before = len(fe.registrations)
            await manager.async_sync()
            self.assertEqual(len(fe.registrations), before)

            await manager.async_unload()
            self.assertEqual(sorted(panels), ["kitchen"])

        asyncio.run(run())

    def test_drafts_is_in_the_sidebar_only_while_a_draft_is_open(self):
        async def run():
            open_drafts = []
            hass = FakeHass()
            fe = FakeFrontend()
            manager = panels_mod.TerrazzoPanelManager(hass, fe, has_drafts=lambda: bool(open_drafts))
            await manager.async_configure(const.clean_options({}), "1.6.0")
            panels = hass.data[FakeFrontend.DATA_PANELS]
            self.assertFalse(panels["terrazzo-drafts"].show_in_sidebar)
            self.assertFalse(manager.drafts_changed())

            open_drafts.append("a draft")
            self.assertTrue(manager.drafts_changed())
            before = len(fe.registrations)
            await manager.async_sync()
            drafts = panels["terrazzo-drafts"]
            self.assertTrue(drafts.show_in_sidebar)
            self.assertTrue(drafts.require_admin)  # Only an administrator can apply one.
            self.assertEqual(drafts.sidebar_title, "Drafts")
            self.assertTrue(drafts.config["drafts"])
            # The page the inbox is open on isn't touched, or Home Assistant would reload it.
            self.assertEqual([r[0] for r in fe.registrations[before:]], ["terrazzo-drafts"])
            self.assertFalse(manager.drafts_changed())

            open_drafts.clear()
            await manager.async_sync()
            self.assertFalse(panels["terrazzo-drafts"].show_in_sidebar)

        asyncio.run(run())

    def test_retired_sidebar_copies_keep_their_address_and_say_which_dashboards_left(self):
        async def run():
            foreign = FakePanel("custom", "Foreign", "mdi:star", "terrazzo-foreign", {"other": True}, False, True)
            hass = FakeHass(
                dashboards={
                    "kitchen": FakeDashboard({"title": "Kitchen", "show_in_sidebar": False, "require_admin": True}),
                    "living": FakeDashboard({"title": "Living"}),
                    "foreign": FakeDashboard({"title": "Foreign"}),
                },
                panels={"terrazzo-foreign": foreign},
                panels_config={"living": {"show_in_sidebar": True}},
            )
            fe = FakeFrontend()
            said = []
            manager = panels_mod.TerrazzoPanelManager(hass, fe, on_copies_hidden=said.append)
            options = const.clean_options({const.CONF_TOP_LEVEL_DASHBOARDS: const.TOP_LEVEL_HIDDEN})
            await manager.async_configure(options, "1.6.0")
            panels = hass.data[FakeFrontend.DATA_PANELS]
            copy = panels["terrazzo-kitchen"]
            self.assertFalse(copy.show_in_sidebar)
            self.assertTrue(copy.require_admin)
            self.assertEqual(copy.config["dashboard"], "kitchen")
            self.assertTrue(copy.config["pinned_dashboard"])
            self.assertIs(panels["terrazzo-foreign"], foreign)
            self.assertEqual(said[-1], ["kitchen"])

            # Shown again in Home Assistant's own settings: nothing is missing any more.
            hass.data["lovelace"].dashboards["kitchen"].config["show_in_sidebar"] = True
            await manager.async_sync()
            self.assertEqual(said[-1], [])

            selected = const.clean_options(
                {
                    const.CONF_TOP_LEVEL_DASHBOARDS: const.TOP_LEVEL_SELECTED,
                    const.CONF_SIDEBAR_DASHBOARDS: ["living"],
                }
            )
            await manager.async_configure(selected, "1.6.0")
            self.assertIn("terrazzo-living", panels)
            self.assertNotIn("terrazzo-kitchen", panels)

        asyncio.run(run())

    def test_the_default_dashboard_a_copy_replaced_is_given_back(self):
        async def run(core, state, expected):
            hass = FakeHass()
            store = FakeSystemStore({"core": core})
            saved = []
            manager = panels_mod.TerrazzoPanelManager(
                hass, FakeFrontend(store), default_state=state, on_default_state_changed=saved.append
            )
            await manager.async_configure(const.clean_options({const.CONF_DEFAULT_DASHBOARD: "kitchen"}), "1.6.0")
            self.assertEqual(store.data["core"], expected)
            self.assertEqual(saved, [None] if state else [])
            await manager.async_sync()
            self.assertEqual(len(store.saves), 0 if core == expected else 1)

        managed = {"managed": "terrazzo-kitchen", "previous": "living"}
        asyncio.run(run({"default_panel": "terrazzo-kitchen", "x": 1}, managed, {"default_panel": "living", "x": 1}))
        asyncio.run(run({"default_panel": "terrazzo-kitchen"}, {**managed, "previous": None}, {}))
        # Changed since by the person: theirs stays.
        asyncio.run(run({"default_panel": "garden"}, managed, {"default_panel": "garden"}))
        asyncio.run(run({"default_panel": "garden"}, None, {"default_panel": "garden"}))


if __name__ == "__main__":
    unittest.main()
