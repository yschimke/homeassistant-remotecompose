"""The Home Assistant side of the phone tools (`phone_tools.py`, docs/architecture/phone-tools.md):
the app's WebSocket commands, and the LLM API ("Terrazzo phone") that offers the tools to any
conversation agent a person turns it on for.

- `terrazzo/phone/subscribe` {device_id, name, report}: the app's report of what its phone lets it
  reach. The subscription is the phone's presence: it receives `{"type": "call", …}` events and is
  forgotten when it ends. Sending it again replaces the report.
- `terrazzo/phone/result` {device_id, call_id, result | error}: the app's answer to a call.

A tool runs as the conversation's own user and reaches only the phones that user's own connections
reported.
"""
import voluptuous as vol
from homeassistant.components import websocket_api
from homeassistant.core import callback
from homeassistant.helpers import llm

from . import llm_tools, phone_tools
from .const import DOMAIN

_DEVICE_ID = vol.All(str, vol.Length(min=1, max=64))
_TOOL_RESULT = getattr(llm, "ToolResult", None)


def phones_of(hass):
    return hass.data[DOMAIN]["phones"]


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/phone/subscribe",
        vol.Required("device_id"): _DEVICE_ID,
        vol.Optional("name"): str,
        vol.Required("report"): dict,
    }
)
@callback
def ws_subscribe(hass, connection, msg):
    phones = phones_of(hass)

    @callback
    def send(event):
        connection.send_message(websocket_api.event_message(msg["id"], event))

    try:
        link = phones.connect(connection.user.id, msg["device_id"], msg.get("name"), msg["report"], send)
    except phone_tools.PhoneError as refused:
        connection.send_error(msg["id"], "not_allowed", str(refused))
        return
    connection.subscriptions[msg["id"]] = lambda: phones.disconnect(link)
    connection.send_result(msg["id"])


@websocket_api.websocket_command(
    {
        vol.Required("type"): "terrazzo/phone/result",
        vol.Required("device_id"): _DEVICE_ID,
        vol.Required("call_id"): str,
        vol.Optional("result"): object,
        vol.Optional("error"): str,
    }
)
@callback
def ws_result(hass, connection, msg):
    answered = phones_of(hass).answer(
        connection.user.id, msg["device_id"], msg["call_id"], msg.get("result"), msg.get("error")
    )
    if answered:
        connection.send_result(msg["id"])
    else:
        connection.send_error(msg["id"], "not_found", "No call is waiting for that answer")


class _PhoneTool(llm.Tool):
    """One of `phone_tools.TOOL_SPECS`."""

    integration = "terrazzo"

    def __init__(self, spec):
        self.name = spec["name"]
        self.description = spec["description"]
        self.parameters = vol.Schema(
            {
                (vol.Required if required else vol.Optional)(name, description=description): kind
                for name, kind, required, description in llm_tools.schema_fields(spec["inputSchema"])
            }
        )
        kind = getattr(llm, "ToolAnnotations", None)
        if kind is not None:
            self.annotations = kind(**llm_tools.annotations(spec))

    async def async_call(self, hass, tool_input, llm_context):
        user_id = llm_context.context.user_id if llm_context.context else None
        user = await hass.auth.async_get_user(user_id) if user_id else None
        if user is None or not user.is_active:
            result = {"error": "Terrazzo's phone tools need a signed-in Home Assistant user"}
        else:
            result = await phone_tools.call(
                phones_of(hass), user.id, self.name, dict(tool_input.tool_args or {})
            )
        return llm_tools.tool_result(result, _TOOL_RESULT)


class TerrazzoPhoneApi(llm.API):
    """The person's phone, for any LLM integration's conversation agent."""

    def __init__(self, hass):
        super().__init__(hass=hass, id=phone_tools.API_ID, name=phone_tools.API_NAME)

    async def async_get_api_instance(self, llm_context):
        return llm.APIInstance(
            api=self,
            api_prompt=phone_tools.API_PROMPT,
            llm_context=llm_context,
            tools=[_PhoneTool(spec) for spec in phone_tools.TOOL_SPECS],
        )


@callback
def async_register(hass):
    """Registers the commands and the API for this Home Assistant run; returns the phones."""
    phones = phone_tools.Phones()
    for command in (ws_subscribe, ws_result):
        websocket_api.async_register_command(hass, command)
    llm.async_register_api(hass, TerrazzoPhoneApi(hass))
    return phones
