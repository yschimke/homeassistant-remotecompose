"""How large each wall panel draws, and its text, to see and to set (wall_panel_device.py)."""
from homeassistant.components.number import NumberEntity, NumberMode
from homeassistant.const import PERCENTAGE, EntityCategory

from . import wall_panel_rules
from .wall_panel_device import WallPanelEntity, async_add_panels


async def async_setup_entry(hass, entry, async_add_entities):
    async_add_panels(hass, entry, async_add_entities, PanelScale, PanelFontScale)


class PanelFactor(WallPanelEntity, NumberEntity):
    """A factor of the panel's settings, in percent."""

    _attr_entity_category = EntityCategory.CONFIG
    _attr_native_unit_of_measurement = PERCENTAGE
    _attr_native_step = 1
    _attr_mode = NumberMode.BOX
    factor = None

    def __init__(self, hass, panel):
        super().__init__(hass, panel, self.factor)
        least, most = wall_panel_rules.FACTORS[self.factor]
        self._attr_native_min_value, self._attr_native_max_value = least * 100, most * 100

    @property
    def native_value(self):
        value = self.in_use(self.factor)
        return None if value is None else round(value * 100)

    async def async_set_native_value(self, value):
        self.set_up({self.factor: value / 100})


class PanelScale(PanelFactor):
    factor = "scale"


class PanelFontScale(PanelFactor):
    """On top of the other."""

    factor = "font_scale"
