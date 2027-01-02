"""What is on each wall panel's screen, as a camera (wall_panel_device.py): the panel's own pixels, sent
only while somebody looks (wall_manage.py)."""
from homeassistant.components.camera import Camera
from homeassistant.const import EntityCategory

from . import wall_manage
from .wall_panel_device import WallPanelEntity, async_add_panels


async def async_setup_entry(hass, entry, async_add_entities):
    async_add_panels(hass, entry, async_add_entities, PanelScreen)


class PanelScreen(WallPanelEntity, Camera):
    # Not for the dashboards that Home Assistant makes by itself: a panel that is looked at all the time
    # never stops sending.
    _attr_entity_category = EntityCategory.DIAGNOSTIC

    def __init__(self, hass, panel):
        Camera.__init__(self)
        WallPanelEntity.__init__(self, hass, panel, "screen")
        self.content_type = "image/png"

    async def async_camera_image(self, width=None, height=None):
        return await wall_manage.async_screen(self.hass, self.panel)
