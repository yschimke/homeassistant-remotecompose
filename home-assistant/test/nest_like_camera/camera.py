"""A camera for installed-camera-picture.test.mjs that streams the way Google's Nest cameras do, as
seen on a real one: its offer must have audio, video and a data channel in that order, its answer
numbers its sections by position, and only the first of them has the candidates.

The video is a test pattern played by Home Assistant's own go2rtc. The entity's `open` and `opened`
attributes say how many streams it has now and has had, so the test can see that one was ended.
"""
import asyncio
import socket

from homeassistant.components.camera import Camera, CameraEntityFeature, WebRTCAnswer
from homeassistant.core import callback
from homeassistant.exceptions import HomeAssistantError

PATTERN = "nest_like_pattern"
SOURCE = "ffmpeg:virtual?video=testsrc&size=640x360#video=h264"

GO2RTC_PORT = 18555  # Home Assistant's go2rtc takes WebRTC over TCP here.


async def async_setup_platform(hass, config, async_add_entities, discovery_info=None):
    async_add_entities([
        NestLikeCamera("Nest like"),
        NestLikeCamera("Nest like broken", broken=True),
        NestLikeCamera("Nest like slow", delay=2),
    ])


class NestLikeCamera(Camera):
    _attr_supported_features = CameraEntityFeature.STREAM

    def __init__(self, name, broken=False, delay=0):
        super().__init__()
        self._attr_name = name
        self._attr_unique_id = name
        self._broken = broken
        self._delay = delay
        self._open = set()
        self._opened = 0

    @property
    def extra_state_attributes(self):
        return {"open": len(self._open), "opened": self._opened}

    async def async_camera_image(self, width=None, height=None):
        return b"placeholder"

    async def async_handle_async_webrtc_offer(self, offer_sdp, session_id, send_message):
        if self._broken:
            raise HomeAssistantError("Nest API error: the camera is offline")
        kinds = [line[2:].split(" ")[0] for line in offer_sdp.splitlines() if line.startswith("m=")]
        if kinds != ["audio", "video", "application"]:
            raise HomeAssistantError(f"Nest API error: invalid offer {kinds}")
        await asyncio.sleep(self._delay)
        go2rtc = self.hass.data["go2rtc"]
        streams = f"{go2rtc.url.rstrip('/')}/api"
        async with go2rtc.session.put(f"{streams}/streams", params={"name": PATTERN, "src": SOURCE}) as reply:
            reply.raise_for_status()
        async with go2rtc.session.post(
            f"{streams}/webrtc", params={"src": PATTERN}, data=offer_sdp, headers={"Content-Type": "application/sdp"}
        ) as reply:
            reply.raise_for_status()
            answer = await reply.text()
        self._open.add(session_id)
        self._opened += 1
        self.async_write_ha_state()
        send_message(WebRTCAnswer(_as_google(answer)))

    async def async_on_webrtc_candidate(self, session_id, candidate):
        return

    @callback
    def close_webrtc_session(self, session_id):
        self._open.discard(session_id)
        self.async_write_ha_state()
        super().close_webrtc_session(session_id)


def _as_google(answer):
    lines, section = [], -1
    for line in answer.splitlines():
        if line.startswith("m="):
            section += 1
        elif line.startswith("a=group:BUNDLE"):
            line = "a=group:BUNDLE 0 1 2"
        elif line.startswith("a=mid:"):
            line = f"a=mid:{section}"
        elif section > 0 and line.startswith(("a=candidate", "a=end-of-candidates")):
            continue
        lines.append(line)
        if section == 0 and line.startswith("m=") and "a=candidate" not in answer:
            # go2rtc leaves Docker's addresses out of its answers, and in a container that is all it
            # has. Google's answer always says where to connect.
            address = socket.gethostbyname(socket.gethostname())
            lines.append(f"a=candidate:1 1 tcp 1671430143 {address} {GO2RTC_PORT} typ host tcptype passive")
    return "\r\n".join(lines) + "\r\n"
