"""Sharing the person's screen with the agent (docs/architecture/screen-share.md): an agent's
request is only a prompt until the person taps Share screen; Don't share answers declined; an
unanswered request expires; a share the person starts is a note an agent waiting in
await_feedback hears of. Home Assistant keeps images in memory only, refuses anything but a small
PNG, and the MCP tools return the image as MCP image content."""
import asyncio
from pathlib import Path
import struct
import sys
import unittest
from unittest import mock
import zlib

sys.path.insert(0, str(Path(__file__).resolve().parent))
import edits_agent_apply_test as harness  # noqa: E402  (loads edits.py with its imports stubbed)
import mcp_test  # noqa: E402

edits = harness.edits
es = harness.es
mcp = mcp_test.mcp


def png(width=4, height=3):
    """A real (tiny, grey) PNG of [width] by [height]."""
    def chunk(kind, data):
        return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data))
    rows = b''.join(b'\x00' + b'\x80' * width for _ in range(height))
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', width, height, 8, 0, 0, 0, 0))
            + chunk(b'IDAT', zlib.compress(rows)) + chunk(b'IEND', b''))


class Connection(harness.FakeConnection):
    def __init__(self, user):
        super().__init__(user)
        self.errors = []

    def send_error(self, msg_id, code, message):
        self.errors.append(message)


class SessionScreenSharesTest(unittest.TestCase):
    """The session's own record of requests and shares (edit_sessions.py, plain data)."""

    def setUp(self):
        self.sessions = es.EditSessions()
        self.session = self.sessions.create("garden", "", harness.BASELINE, "admin", 1000.0)
        self.id = self.session["id"]

    def test_a_request_waits_for_the_person_and_only_one_at_a_time(self):
        request = self.sessions.request_screen(self.id, "Check the garage card", "admin", 1000.0)
        self.assertEqual(request["status"], es.PENDING)
        again = self.sessions.request_screen(self.id, "Something else", "admin", 1001.0)
        self.assertEqual(again["id"], request["id"], "a second request while one waits is the same one")
        [listed] = es.summary(self.session)["screen_shares"]
        self.assertEqual(listed["reason"], "Check the garage card")
        self.assertTrue(listed["requested"])
        self.assertEqual(listed["expires_at"], 1000.0 + es.SCREEN_REQUEST_TTL_SECONDS)

    def test_declined_and_expired_requests_capture_nothing_and_cannot_be_shared_later(self):
        request = self.sessions.request_screen(self.id, "Look", "admin", 1000.0)
        self.assertEqual(self.sessions.decline_screen(self.id, request["id"], "admin", 1001.0)["status"], es.DECLINED)
        with self.assertRaises(es.SessionError):
            self.sessions.share_screen(self.id, "admin", 1002.0, request["id"])
        late = self.sessions.request_screen(self.id, "Look again", "admin", 2000.0)
        self.assertNotEqual(late["id"], request["id"])
        expired = self.sessions.screen_share(self.id, late["id"], 2000.0 + es.SCREEN_REQUEST_TTL_SECONDS)
        self.assertEqual(expired["status"], es.EXPIRED)
        with self.assertRaises(es.SessionError):
            self.sessions.share_screen(self.id, "admin", 3000.0, late["id"])

    def test_answering_a_request_shares_it_without_a_note(self):
        request = self.sessions.request_screen(self.id, "Look", "admin", 1000.0)
        shared = self.sessions.share_screen(self.id, "admin", 1001.0, request["id"])
        self.assertEqual((shared["id"], shared["status"]), (request["id"], es.SHARED))
        self.assertEqual(self.session["notes"], [])

    def test_show_the_agent_is_a_note_with_the_screenshot_that_home_assistants_agent_ignores(self):
        self.sessions.assistant_started(self.id, 999.0)
        shared = self.sessions.share_screen(self.id, "admin", 1000.0)
        [note] = self.session["notes"]
        self.assertEqual(note["screenshot_id"], shared["id"])
        self.assertEqual(note["text"], es.SCREEN_SHARED_NOTE)
        self.assertFalse(es.summary(self.session)["screen_shares"][0]["requested"])
        self.assertFalse(es.EditSessions.assistant_pending(self.session),
                         "Home Assistant's own agent can't see images: no turn for a shared screen")
        self.assertIn("get_screenshot", es.next_step(self.session))
        self.assertIn(shared["id"], es.next_step(self.session))
        # An agent on Home Assistant's LLM API has no get_screenshot: it isn't sent to it.
        self.assertNotIn("get_screenshot", es.next_step(self.session, {"get_edit_session", "send_message"}))

    def test_a_closed_session_takes_no_requests(self):
        self.sessions.discard(self.id, "admin", 1000.0)
        with self.assertRaises(es.Closed):
            self.sessions.request_screen(self.id, "Look", "admin", 1001.0)


class EditsScreenshotTest(unittest.TestCase):
    """The WebSocket commands and what the agent reads back (edits.py)."""

    def setUp(self):
        self.hass = harness.FakeHass(harness.FakeDashboard(harness.BASELINE))
        self.edits = edits.Edits(self.hass, harness.FakeStore(), es.EditSessions())
        self.hass.data["terrazzo"]["edits"] = self.edits
        self.session = self.edits.sessions.create("garden", "", harness.BASELINE, "admin", edits._now())
        self.id = self.session["id"]
        patcher = mock.patch.object(edits, "dashboard_for", return_value=None)
        patcher.start()
        self.addCleanup(patcher.stop)

    def send(self, image, request_id=None):
        connection = Connection(harness.ADMIN)
        msg = {"id": 1, "session_id": self.id, "png": edits.base64.b64encode(image).decode()}
        if request_id:
            msg["request_id"] = request_id
        edits.ws_screenshot(self.hass, connection, msg)
        return connection

    def test_only_a_small_png_is_taken(self):
        for refused in (b"GIF89a not a png", png(1801, 10), png(10, 1801), b"\x89PNG\r\n\x1a\n" + b"\0" * 1_500_000):
            connection = self.send(refused)
            self.assertEqual(connection.results, [])
            self.assertIn("PNG", connection.errors[0])
        connection = Connection(harness.ADMIN)
        edits.ws_screenshot(self.hass, connection, {"id": 1, "session_id": self.id, "png": "%%%"})
        self.assertEqual(connection.errors, ["Invalid PNG"])
        self.assertEqual(self.edits.screenshots, {})

    def test_an_agents_request_is_answered_by_the_persons_tap_and_returns_the_image(self):
        request = edits.request_screenshot(self.hass, harness.ADMIN, self.id, "Check the garage card")
        share, image = edits.screenshot(self.hass, harness.ADMIN, self.id, request["id"])
        self.assertEqual((share["status"], image), (es.PENDING, None))
        connection = self.send(png(1080, 1800), request["id"])
        self.assertEqual(connection.errors, [])
        self.assertEqual(connection.results[0]["screenshot_id"], request["id"])
        self.assertNotIn("png", str(connection.results[0]["session"]["screen_shares"]))
        share, image = edits.screenshot(self.hass, harness.ADMIN, self.id, request["id"])
        self.assertEqual((share["status"], image), (es.SHARED, png(1080, 1800)))

    def test_dont_share_declines_and_the_waiting_agent_hears_so(self):
        request = edits.request_screenshot(self.hass, harness.ADMIN, self.id, "Look")
        connection = Connection(harness.ADMIN)
        edits.ws_screenshot_decline(self.hass, connection, {"id": 1, "session_id": self.id, "request_id": request["id"]})
        self.assertEqual(connection.errors, [])
        with mock.patch.object(edits, "async_dispatcher_connect", return_value=lambda: None):
            share, image = asyncio.run(edits.async_await_screenshot(self.hass, harness.ADMIN, self.id, request["id"]))
        self.assertEqual((share["status"], image), (es.DECLINED, None))

    def test_waiting_on_an_unanswered_request_gives_up_still_pending(self):
        request = edits.request_screenshot(self.hass, harness.ADMIN, self.id, "Look")
        with mock.patch.object(edits, "async_dispatcher_connect", return_value=lambda: None):
            share, _ = asyncio.run(
                edits.async_await_screenshot(self.hass, harness.ADMIN, self.id, request["id"], timeout=0))
        self.assertEqual(share["status"], es.PENDING)

    def test_only_the_newest_screens_are_kept_in_memory(self):
        ids = [self.send(png(5 + n, 5)).results[0]["screenshot_id"] for n in range(edits.SCREENSHOTS_KEPT + 2)]
        kept = self.edits.screenshots[self.id]
        self.assertEqual(list(kept), ids[-edits.SCREENSHOTS_KEPT:])
        share, image = edits.screenshot(self.hass, harness.ADMIN, self.id, ids[0])
        self.assertEqual((share["status"], image), (es.SHARED, None))


class ScreenMemoryTest(unittest.TestCase):
    """Images are bounded by the sessions they belong to and in all, not by the next upload."""

    def setUp(self):
        self.hass = harness.FakeHass(harness.FakeDashboard(harness.BASELINE))
        self.edits = edits.Edits(self.hass, harness.FakeStore(), es.EditSessions())
        self.hass.data["terrazzo"]["edits"] = self.edits
        patcher = mock.patch.object(edits, "dashboard_for", return_value=None)
        patcher.start()
        self.addCleanup(patcher.stop)

    def share(self, session_id, n=0):
        return edits.share_screenshot(self.hass, harness.ADMIN, session_id, png(5 + n, 5))[0]["id"]

    def test_a_pruned_sessions_images_go_with_it(self):
        session = self.edits.sessions.create("garden", "", harness.BASELINE, "admin", edits._now())
        self.share(session["id"])
        self.edits.renders[session["id"]] = ("d1", png())
        # A day later the session expires; any read prunes it, with no upload needed.
        self.edits.sessions.prune(session["expires_at"] + 1)
        self.assertEqual(self.edits.screenshots, {})
        self.assertEqual(self.edits.renders, {})

    def test_at_most_ten_images_are_kept_across_the_home(self):
        ids = [self.edits.sessions.create("garden", "", harness.BASELINE, "admin", edits._now())["id"]
               for _ in range(6)]
        for n, session_id in enumerate(ids):
            for i in range(edits.SCREENSHOTS_KEPT):
                self.share(session_id, n * 10 + i)
        kept = sum(len(images) for images in self.edits.screenshots.values())
        self.assertEqual(kept, edits.SCREENSHOTS_KEPT_IN_ALL)
        self.assertEqual(len(self.edits.screenshots[ids[-1]]), edits.SCREENSHOTS_KEPT, "the newest session keeps its own")
        self.assertNotIn(ids[0], self.edits.screenshots, "the oldest session's images went first")


class ScreenHome(mcp_test.FakeHome):
    def __init__(self, share, image=None):
        super().__init__()
        self.share, self.image, self.asked = share, image, []

    async def request_screenshot(self, session_id, reason):
        self.asked.append((session_id, reason))
        return self.share, self.image

    async def await_screenshot(self, session_id, screenshot_id):
        self.asked.append((session_id, screenshot_id))
        return self.share, self.image


class McpScreenshotTest(unittest.TestCase):
    def test_a_shared_screen_is_image_content(self):
        home = ScreenHome({"id": "x1", "status": "shared"}, png())
        result = mcp_test.call(home, 'request_screenshot', {'session_id': 's1', 'reason': 'Check the garage card'})
        image, text = result['content']
        self.assertEqual((image['type'], image['mimeType']), ('image', 'image/png'))
        self.assertEqual(mcp.base64.b64decode(image['data']), png())
        self.assertEqual(result['structuredContent']['status'], 'shared')
        self.assertIn('blanked', result['structuredContent']['note'])
        self.assertEqual(home.asked, [('s1', 'Check the garage card')])

    def test_pending_and_declined_say_what_to_do_next(self):
        pending = mcp_test.call(ScreenHome({"id": "x1", "status": "pending"}), 'get_screenshot',
                                {'session_id': 's1', 'screenshot_id': 'x1'})['structuredContent']
        self.assertEqual(pending['screenshot_id'], 'x1')
        self.assertIn('get_screenshot', pending['next'])
        declined = mcp_test.call(ScreenHome({"id": "x1", "status": "declined"}), 'request_screenshot',
                                 {'session_id': 's1', 'reason': 'Look'})['structuredContent']
        self.assertEqual(declined['status'], 'declined')
        self.assertNotIn(mcp.IMAGE, declined)

    def test_a_request_needs_a_reason_to_show_the_person(self):
        result = mcp_test.call(ScreenHome({"id": "x1", "status": "pending"}), 'request_screenshot',
                               {'session_id': 's1', 'reason': '  '})
        self.assertTrue(result['isError'])

    def test_home_assistants_llm_api_does_not_offer_them_because_it_cant_carry_images(self):
        source = (harness.ROOT / 'llm_tools.py').read_text()
        self.assertNotIn('"request_screenshot"', source)
        self.assertNotIn('"get_screenshot"', source)
        names = {tool['name'] for tool in mcp.TOOLS}
        self.assertTrue({'request_screenshot', 'get_screenshot'} <= names)


if __name__ == "__main__":
    unittest.main()
