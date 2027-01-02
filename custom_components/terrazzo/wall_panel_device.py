"""Each wall panel as a device of Home Assistant: its entities' common part (`select.py`, `number.py`,
`switch.py`, `sensor.py`, `binary_sensor.py` and `camera.py` have them), and the action that shows something on it.

The records, and how a panel hears of anything, are in `wall_panels.py`.
"""
import voluptuous as vol
from homeassistant.const import CONF_DEVICE_ID, CONF_ENTITY_ID, Platform
from homeassistant.core import callback
from homeassistant.exceptions import HomeAssistantError, ServiceValidationError
from homeassistant.helpers import config_validation as cv
from homeassistant.helpers import device_registry as dr
from homeassistant.helpers.device_registry import DeviceInfo
from homeassistant.helpers.dispatcher import async_dispatcher_connect
from homeassistant.helpers.entity import Entity

from . import wall, wall_api, wall_panel_rules, wall_panel_settings
from .const import DOMAIN, PANEL_URL_PATH
from .wall_panels import SIGNAL_NEW_PANEL, SIGNAL_PANEL, panels_of

PLATFORMS = [
    Platform.BINARY_SENSOR,
    Platform.CAMERA,
    Platform.NUMBER,
    Platform.SELECT,
    Platform.SENSOR,
    Platform.SWITCH,
]

SERVICE_SHOW = "show_on_wall_panel"
CONF_DASHBOARD = "dashboard"
CONF_VIEW = "view"
CONF_DURATION = "duration"

SHOW_SCHEMA = vol.All(
    vol.Schema(
        {
            vol.Required(CONF_DEVICE_ID): vol.All(cv.ensure_list, [cv.string]),
            vol.Exclusive(CONF_DASHBOARD, "what"): cv.string,
            vol.Exclusive(CONF_ENTITY_ID, "what"): cv.entity_id,
            vol.Optional(CONF_VIEW): vol.Coerce(str),
            vol.Optional(CONF_DURATION): cv.positive_time_period,
        }
    ),
    cv.has_at_least_one_key(CONF_DASHBOARD, CONF_ENTITY_ID),
)


class WallPanelEntity(Entity):
    """Something of one panel. Without its panel there is nothing to say or to set."""

    _attr_has_entity_name = True
    _attr_should_poll = False

    def __init__(self, hass, panel, key):
        self.panels = panels_of(hass)
        self.panel = panel
        self._attr_translation_key = key
        self._attr_unique_id = wall_panel_settings.unique_id(panel.id, key)
        self._attr_device_info = DeviceInfo(
            identifiers={(DOMAIN, panel.id)},
            name=panel.name,
            model=panel.about.get("model"),
            sw_version=panel.about.get("version"),
            manufacturer="Terrazzo",
            # **Visit**: its live picture, views and cards, on Terrazzo's page in this frontend.
            configuration_url=f"homeassistant://{PANEL_URL_PATH}?wall_panel={panel.id}",
        )

    @property
    def available(self):
        return self.panels.is_connected(self.panel)

    async def async_added_to_hass(self):
        @callback
        def changed(panel_id):
            if panel_id == self.panel.id:
                self.panel_changed()

        self.async_on_remove(async_dispatcher_connect(self.hass, SIGNAL_PANEL, changed))

    @callback
    def panel_changed(self):
        self.async_write_ha_state()

    def in_use(self, key):
        """The setting [key] as it was chosen, which its panel may be about to take up, or else as the
        panel has it."""
        chosen = self.panel.settings.get(key)
        return self.panel.place.get(key) if chosen is None else chosen

    @callback
    def set_up(self, changes):
        """Changes some of the panel's settings."""
        try:
            self.panels.set(self.panel, changes)
        except wall_panel_rules.Refused as failure:
            raise ServiceValidationError(failure.message) from None


@callback
def async_add_panels(hass, entry, async_add_entities, *kinds):
    """Adds each of [kinds] of entity for every panel there is, and for each new one."""

    @callback
    def add(panel_id):
        if (panel := panels_of(hass).get(panel_id)) is not None:
            async_add_entities(kind(hass, panel) for kind in kinds)

    entry.async_on_unload(async_dispatcher_connect(hass, SIGNAL_NEW_PANEL, add))
    for panel in panels_of(hass).all():
        add(panel.id)


@callback
def async_keep_devices(hass, entry):
    """Keeps each device's name and version as its panel has them."""

    @callback
    def changed(panel_id):
        panel = panels_of(hass).get(panel_id)
        registry = dr.async_get(hass)
        devices = dr.async_entries_for_config_entry(registry, entry.entry_id)
        device = next((d for d in devices if (DOMAIN, panel_id) in d.identifiers), None)
        if panel is None or device is None:
            return
        name, version, model = panel.name, panel.about.get("version"), panel.about.get("model")
        if (device.name, device.sw_version, device.model) != (name, version, model):
            registry.async_update_device(device.id, name=name, sw_version=version, model=model)

    entry.async_on_unload(async_dispatcher_connect(hass, SIGNAL_PANEL, changed))


@callback
def async_remove_device(hass, device):
    """Forgets the panel of a [device] somebody deletes. False while it is connected: it would
    register again at once."""
    for domain, panel_id in device.identifiers:
        if domain == DOMAIN and (panel := panels_of(hass).get(panel_id)) is not None:
            if panels_of(hass).is_connected(panel):
                return False
            panels_of(hass).remove(panel_id)
    return True


async def async_user(hass, panel):
    """Who [panel] sees dashboards as. Raises HomeAssistantError when they are gone."""
    user = await hass.auth.async_get_user(panel.user_id)
    if user is None or not user.is_active:
        raise HomeAssistantError(f"The user of {panel.name} can't sign in any more.")
    return user


async def async_show(hass, panel, dashboard, view=None, seconds=0):
    """Has [panel] show a dashboard its user may see. Raises HomeAssistantError."""
    if not panels_of(hass).is_connected(panel):
        raise HomeAssistantError(f"{panel.name} isn't connected.")
    try:
        _, config = await wall._dashboard(hass, await async_user(hass, panel), dashboard)
    except wall_api.WallError as failure:
        raise ServiceValidationError(f"{panel.name} can't show that: {failure.message}") from None
    if view not in (None, "") and not wall_panel_rules.find_view(config, view):
        raise ServiceValidationError(f"Dashboard {dashboard} has no view {view}.")
    panels_of(hass).command(panel, wall_panel_rules.show(dashboard, view, seconds))


@callback
def async_register(hass):
    async def show(call):
        devices = dr.async_get(hass)
        panels = []
        for device_id in call.data[CONF_DEVICE_ID]:
            device = devices.async_get(device_id)
            ids = [key for domain, key in device.identifiers if domain == DOMAIN] if device else []
            found = [panel for panel in map(panels_of(hass).get, ids) if panel is not None]
            if not found:
                raise ServiceValidationError(f"{device.name if device else device_id} is no wall panel.")
            panels += found
        if (entity := call.data.get(CONF_ENTITY_ID)) is not None:
            dashboard = wall_api.details_path(entity)
        else:
            dashboard = call.data[CONF_DASHBOARD].strip("/")
        duration = call.data.get(CONF_DURATION)
        seconds = max(1, round(duration.total_seconds())) if duration else 0
        failures = []
        for panel in panels:
            # One that is off doesn't keep it from the others.
            try:
                await async_show(hass, panel, dashboard, call.data.get(CONF_VIEW), seconds)
            except HomeAssistantError as failure:
                failures.append(failure)
        if failures:
            raise failures[0]

    hass.services.async_register(DOMAIN, SERVICE_SHOW, show, schema=SHOW_SCHEMA)
