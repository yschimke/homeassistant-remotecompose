"""Each wall panel's dashboard, card style and card size, to see and to set (wall_panel_device.py)."""
from homeassistant.components.select import SelectEntity
from homeassistant.const import EVENT_PANELS_UPDATED, EntityCategory
from homeassistant.core import callback
from homeassistant.exceptions import HomeAssistantError

from . import wall, wall_api, wall_pages, wall_panel_rules, wall_panel_settings
from .wall_panel_device import WallPanelEntity, async_add_panels, async_show, async_user

# What a panel's own dashboard is called, made of the views chosen for it in the app.
CHOSEN_VIEWS = "Chosen views"


async def async_setup_entry(hass, entry, async_add_entities):
    async_add_panels(hass, entry, async_add_entities, PanelDashboard, PanelStyle, PanelLayout)


class PanelDashboard(WallPanelEntity, SelectEntity):
    """The dashboard on the screen. Choosing one shows it until something else is shown."""

    _attr_options = []

    def __init__(self, hass, panel):
        super().__init__(hass, panel, "dashboard")
        # What each is called here → its `url_path`.
        self._paths = {}

    async def async_added_to_hass(self):
        await super().async_added_to_hass()

        @callback
        def changed(_event):
            self.async_schedule_update_ha_state(True)

        for event in (EVENT_PANELS_UPDATED, wall.LOVELACE_UPDATED):
            self.async_on_remove(self.hass.bus.async_listen(event, changed))
        # The dashboards may not be there yet while Home Assistant starts.
        self.async_schedule_update_ha_state(True)

    async def async_update(self):
        try:
            dashboards = await wall._wall_dashboards(self.hass, await async_user(self.hass, self.panel))
        except HomeAssistantError:
            dashboards = []
        if self.panel.is_composed:
            dashboards = [{"title": CHOSEN_VIEWS, "url_path": wall_pages.panel_path(self.panel.id)}, *dashboards]
        settings = {"title": wall_panel_settings.TITLE, "url_path": wall_panel_settings.path(self.panel.id)}
        dashboards = [*dashboards, settings]
        titles = [dashboard["title"] for dashboard in dashboards]
        self._paths = {
            title if titles.count(title) == 1 else f"{title} ({dashboard['url_path']})": dashboard["url_path"]
            for title, dashboard in zip(titles, dashboards)
        }
        self._attr_options = list(self._paths)

    @callback
    def panel_changed(self):
        # Views may have been chosen for it, or not any more.
        self.async_schedule_update_ha_state(True)

    @property
    def current_option(self):
        """None for one that isn't in the list, such as an entity's details."""
        shown = self.panel.place.get("dashboard")
        return next((title for title, path in self._paths.items() if path == shown), None)

    async def async_select_option(self, option):
        await async_show(self.hass, self.panel, self._paths[option])


STYLES = {theme[1]: theme[0] for theme in wall_api.THEMES}


class PanelStyle(WallPanelEntity, SelectEntity):
    _attr_entity_category = EntityCategory.CONFIG
    _attr_options = list(STYLES)

    def __init__(self, hass, panel):
        super().__init__(hass, panel, "style")

    @property
    def current_option(self):
        shown = self.in_use("style")
        return next((name for name, style in STYLES.items() if style == shown), None)

    async def async_select_option(self, option):
        self.set_up({"style": STYLES[option]})


class PanelLayout(WallPanelEntity, SelectEntity):
    """How the cards fill the screen. Only a panel that knows the setting says it."""

    _attr_entity_category = EntityCategory.CONFIG
    _attr_options = list(wall_panel_rules.LAYOUTS)

    def __init__(self, hass, panel):
        super().__init__(hass, panel, "layout")

    @property
    def available(self):
        return super().available and "layout" in self.panel.place

    @property
    def current_option(self):
        return self.in_use("layout")

    async def async_select_option(self, option):
        self.set_up({"layout": option})
