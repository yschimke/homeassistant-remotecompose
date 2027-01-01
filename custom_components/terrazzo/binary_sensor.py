"""Whether each wall panel is connected (wall_panel_device.py)."""
from homeassistant.components.binary_sensor import BinarySensorDeviceClass, BinarySensorEntity
from homeassistant.const import EntityCategory

from .wall_panel_device import WallPanelEntity, async_add_panels


async def async_setup_entry(hass, entry, async_add_entities):
    async_add_panels(hass, entry, async_add_entities, PanelConnected)


class PanelConnected(WallPanelEntity, BinarySensorEntity):
    _attr_device_class = BinarySensorDeviceClass.CONNECTIVITY
    _attr_entity_category = EntityCategory.DIAGNOSTIC

    def __init__(self, hass, panel):
        super().__init__(hass, panel, "connected")

    @property
    def available(self):
        return self.panels.get(self.panel.id) is self.panel

    @property
    def is_on(self):
        return self.panels.is_connected(self.panel)
