"""The WebRTC offer go2rtc makes, as a Nest camera takes it, and the camera's answer, as go2rtc
takes it. No Home Assistant imports, so it is tested without it
(`home-assistant/test/camera_frame_sdp_test.py`).

Google asks for audio, video and a data channel, in that order
(https://developers.google.com/nest/device-access/traits/device/camera-live-stream). go2rtc's own
offer to a WHEP address is video, then audio. A session description's sections are matched by
position, so the offer is put in Google's order and the answer back in go2rtc's.
"""
import re

ORDER = ("audio", "video", "application")
# Lines about the connection, which every section of one bundle shares. The answer gives its
# candidates on its first section only.
_TRANSPORT = re.compile(r"a=(ice-ufrag|ice-pwd|ice-options|fingerprint|setup|candidate|end-of-candidates)\b")
_CREDENTIALS = re.compile(r"a=(ice-ufrag|ice-pwd|ice-options|fingerprint|setup)\b")


def _split(sdp):
    """[sdp]'s session lines, and its media sections, each a list of lines."""
    parts = [[]]
    for line in sdp.replace("\r\n", "\n").split("\n"):
        if line.startswith("m="):
            parts.append([])
        if line:
            parts[-1].append(line)
    return parts[0], parts[1:]


def _join(session, sections):
    mids = " ".join(_mid(section) for section in sections)
    session = [f"a=group:BUNDLE {mids}" if line.startswith("a=group:BUNDLE") else line for line in session]
    return "\r\n".join(line for part in (session, *sections) for line in part) + "\r\n"


def _kind(section):
    return section[0][2:].split(" ", 1)[0]


def _mid(section):
    return next((line[len("a=mid:"):] for line in section if line.startswith("a=mid:")), "")


def camera_offer(offer):
    """[offer] with its sections in Google's order, and a data channel if it has none."""
    session, sections = _split(offer)
    kinds = [_kind(section) for section in sections]
    if sorted(kinds) not in (["audio", "video"], ["application", "audio", "video"]):
        raise ValueError(f"an offer of {kinds}, not one video and one audio")
    if "application" not in kinds:
        used = {_mid(section) for section in sections}
        mid = next(str(n) for n in range(len(used) + 1) if str(n) not in used)
        sections.append([
            "m=application 9 UDP/DTLS/SCTP webrtc-datachannel",
            "c=IN IP4 0.0.0.0",
            *(line for line in sections[0] if _CREDENTIALS.match(line)),
            f"a=mid:{mid}",
            "a=sctp-port:5000",
            "a=max-message-size:262144",
        ])
    return _join(session, sorted(sections, key=lambda section: ORDER.index(_kind(section))))


def offerer_answer(offer, answer):
    """The camera's [answer] to `camera_offer(offer)`, as the answer to [offer] itself."""
    _, offered = _split(offer)
    session, answered = _split(answer)
    if not answered:
        raise ValueError("an answer with no media")
    by_kind = {_kind(section): section for section in answered}
    transport = [line for line in answered[0] if _TRANSPORT.match(line)]
    sections = []
    for section in offered:
        kind = _kind(section)
        if kind not in by_kind:
            raise ValueError(f"an answer without {kind}")
        # The camera numbers its sections by position, whatever the offer called them.
        sections.append([
            f"a=mid:{_mid(section)}" if line.startswith("a=mid:") else line
            for line in by_kind[kind]
            if not _TRANSPORT.match(line)
        ] + transport)
    return _join(session, sections)
