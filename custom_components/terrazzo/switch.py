"""Whether each wall panel's navigation bar stays on its screen (wall_panel_device.py)."""
from homeassistant.components.switch import SwitchEntity
from homeassistant.const import EntityCategory

from .wall_panel_device import WallPanelEntity, async_add_panels


async def async_setup_entry(hass, entry, async_add_entities):
    async_add_panels(hass, entry, async_add_entities, PanelKeepsBar)


class PanelKeepsBar(WallPanelEntity, SwitchEntity):
    _attr_entity_category = EntityCategory.CONFIG

    def __init__(self, hass, panel):
        super().__init__(hass, panel, "keeps_bar")

    @property
    def is_on(self):
        return self.panel.place.get("keeps_bar")

    async def async_turn_on(self, **kwargs):
        self.set_up({"keeps_bar": True})

    async def async_turn_off(self, **kwargs):
        self.set_up({"keeps_bar": False})
