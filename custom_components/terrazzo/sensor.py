"""Which view each wall panel shows (wall_panel_device.py)."""
from homeassistant.components.sensor import SensorEntity

from .wall_panel_device import WallPanelEntity, async_add_panels


async def async_setup_entry(hass, entry, async_add_entities):
    async_add_panels(hass, entry, async_add_entities, PanelView)


class PanelView(WallPanelEntity, SensorEntity):
    """The title of the view on the screen, with where that is as attributes."""

    def __init__(self, hass, panel):
        super().__init__(hass, panel, "view")

    @property
    def native_value(self):
        place = self.panel.place
        return place.get("view_title") or (str(place["view"]) if "dashboard" in place else None)

    @property
    def extra_state_attributes(self):
        place = self.panel.place
        return {"dashboard": place.get("dashboard"), "view_index": place.get("view")}
