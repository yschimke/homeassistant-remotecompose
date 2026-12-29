"""`terrazzo.save_camera_picture`: one picture of a camera, saved to a file.

Home Assistant's own `camera.snapshot` does this for most cameras. A camera that only streams over
WebRTC (Google's Nest) gives it a placeholder: Home Assistant passes that camera's offer and answer
along but never watches it itself. The go2rtc Home Assistant runs can watch, and is what makes a
still of its other WebRTC cameras, but it has no Nest support. So for one picture this

1. gives go2rtc a source at an address of its own, served here on the loopback for those seconds;
2. hands the offer go2rtc posts there to the camera's entity, and the answer back;
3. takes go2rtc's still, then removes the source and ends the camera's stream.

Nothing stays connected in between. docs/architecture/camera-pictures.md has the whole of it.
"""
import asyncio
import logging
import os
from pathlib import Path
import secrets
import tempfile

from aiohttp import ClientError, ClientTimeout, web
from homeassistant.auth.permissions.const import POLICY_CONTROL
from homeassistant.components import camera
from homeassistant.components.camera import WebRTCAnswer, WebRTCError
from homeassistant.const import ATTR_ENTITY_ID
from homeassistant.core import callback
from homeassistant.exceptions import HomeAssistantError, ServiceValidationError, Unauthorized, UnknownUser
from homeassistant.helpers import config_validation as cv
from homeassistant.util import ulid
import voluptuous as vol

from .camera_frame_sdp import camera_offer, offerer_answer
from .const import DOMAIN

_LOGGER = logging.getLogger(__name__)

SERVICE = "save_camera_picture"
CONF_FILENAME = "filename"
SCHEMA = vol.Schema({vol.Required(ATTR_ENTITY_ID): cv.entity_id, vol.Required(CONF_FILENAME): cv.string})

GO2RTC = "go2rtc"
ANSWER_TIMEOUT = 10
# Connecting takes a second or two; the rest is for a camera that wakes up first.
PICTURE_TIMEOUT = 25


@callback
def async_register(hass):
    async def save(call):
        await _async_save(hass, call)

    hass.services.async_register(DOMAIN, SERVICE, save, schema=SCHEMA)


async def _async_save(hass, call):
    entity_id, filename = call.data[ATTR_ENTITY_ID], call.data[CONF_FILENAME]
    if call.context.user_id:
        if (user := await hass.auth.async_get_user(call.context.user_id)) is None:
            raise UnknownUser(context=call.context, entity_id=entity_id, permission=POLICY_CONTROL)
        if not user.permissions.check_entity(entity_id, POLICY_CONTROL):
            raise Unauthorized(context=call.context, entity_id=entity_id, permission=POLICY_CONTROL)
    if not await hass.async_add_executor_job(hass.config.is_allowed_path, filename):
        raise ServiceValidationError(
            translation_domain=DOMAIN,
            translation_key="picture_path_not_allowed",
            translation_placeholders={"filename": filename},
        )
    picture = await async_take(hass, entity_id)
    try:
        await hass.async_add_executor_job(_write, Path(filename), picture)
    except OSError as err:
        raise HomeAssistantError(f"Couldn't save {filename}: {err}") from err


def _write(path, data):
    """Whole or not at all: the last picture stays until this one has replaced it."""
    path.parent.mkdir(parents=True, exist_ok=True)
    handle, staged = tempfile.mkstemp(dir=path.parent, prefix=f".{path.name}-")
    try:
        with os.fdopen(handle, "wb") as file:
            file.write(data)
        os.chmod(staged, 0o644)
        os.replace(staged, path)
    except BaseException:
        os.unlink(staged)
        raise


async def async_take(hass, entity_id):
    """A picture of [entity_id] now, as JPEG for a WebRTC camera, else as the camera gives it."""
    # The camera component's own lookup, for its errors: not found, or turned off.
    entity = camera.get_camera_from_entity_id(hass, entity_id)
    streams_itself = (
        camera.StreamType.WEB_RTC in entity.camera_capabilities.frontend_stream_types
        and entity.webrtc_provider is None
    )
    if not streams_itself:
        return (await camera.async_get_image(hass, entity_id)).content
    return await _async_take_webrtc(hass, entity)


async def _async_take_webrtc(hass, entity):
    if not (session := getattr(go2rtc := hass.data.get(GO2RTC), "session", None)):
        raise HomeAssistantError(
            f"A picture of {entity.entity_id} needs Home Assistant's go2rtc integration, which isn't running"
        )
    base = str(go2rtc.url).rstrip("/")
    session_id = ulid.ulid_now()
    name = f"{DOMAIN}_picture_{session_id}"
    # Only go2rtc knows the address, and it answers once.
    path = f"/{secrets.token_urlsafe(32)}"
    asked = False
    failure = None

    async def offered(request):
        nonlocal asked, failure
        if asked:
            raise web.HTTPNotFound
        asked = True
        try:
            offer = await request.text()
            answer = await _async_answer(entity, session_id, camera_offer(offer))
            return web.Response(text=offerer_answer(offer, answer), content_type="application/sdp", status=201)
        except (HomeAssistantError, TimeoutError, ValueError) as err:
            failure = err
            raise web.HTTPBadGateway from err

    app = web.Application()
    app.router.add_post(path, offered)
    runner = web.AppRunner(app, access_log=None, shutdown_timeout=ANSWER_TIMEOUT + 1)
    await runner.setup()
    try:
        site = web.TCPSite(runner, "127.0.0.1", 0)
        await site.start()
        source = f"webrtc:http://127.0.0.1:{runner.addresses[0][1]}{path}"
        async with asyncio.timeout(PICTURE_TIMEOUT):
            async with session.put(f"{base}/api/streams", params={"name": name, "src": source}) as reply:
                reply.raise_for_status()
            async with session.get(
                f"{base}/api/frame.jpeg", params={"src": name}, timeout=ClientTimeout(total=PICTURE_TIMEOUT)
            ) as reply:
                picture = await reply.read()
                if reply.status != 200 or not picture:
                    # The camera's own refusal says more than go2rtc's "bad answer" after it.
                    reason = failure or picture.decode(errors="replace").strip() or "no picture"
                    raise HomeAssistantError(f"Couldn't take a picture of {entity.entity_id}: {reason}")
        return picture
    except (ClientError, OSError) as err:  # A TimeoutError is an OSError.
        reason = failure or ("no picture in time" if isinstance(err, TimeoutError) else err)
        raise HomeAssistantError(f"Couldn't take a picture of {entity.entity_id}: {reason}") from err
    finally:
        # First, as it waits for an answer still on its way: closed before that, the camera's stream
        # would open after all, and Home Assistant would keep it going.
        try:
            await runner.cleanup()
        finally:
            entity.close_webrtc_session(session_id)
        try:
            async with session.delete(
                f"{base}/api/streams", params={"src": name}, timeout=ClientTimeout(total=5)
            ) as reply:
                reply.raise_for_status()
        except (ClientError, OSError) as err:
            _LOGGER.debug("Couldn't remove go2rtc's source for %s: %s", entity.entity_id, err)


async def _async_answer(entity, session_id, offer):
    """The camera's answer to [offer]; its stream then lasts until the session is closed."""
    answered = asyncio.get_running_loop().create_future()

    @callback
    def message(value):
        if answered.done():
            return
        if isinstance(value, WebRTCAnswer):
            answered.set_result(value.answer)
        elif isinstance(value, WebRTCError):
            answered.set_exception(HomeAssistantError(value.message))
        # A camera's later candidates aren't passed on: go2rtc takes one whole answer.

    async with asyncio.timeout(ANSWER_TIMEOUT):
        await entity.async_handle_async_webrtc_offer(offer, session_id, message)
        return await answered
