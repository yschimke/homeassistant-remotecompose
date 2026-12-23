"""An agent applying a draft for the person it acts for (`edits.async_agent_apply`, apply_draft):
only an administrator, only a draft the app or panel has shown them (`terrazzo/edit/seen` or a
shared render), with apply's own conflict check, and undoable. edits.py runs here against a fake
Lovelace dashboard, with the few Home Assistant, voluptuous and aiohttp names it imports stubbed
while it loads; installed-edits.test.mjs plays the same in a real Home Assistant."""
import asyncio
import importlib.util
from pathlib import Path
import sys
import types
import unittest
from unittest import mock

ROOT = Path(__file__).resolve().parents[2] / "custom_components/terrazzo"


def _identity(value=None, *args, **kwargs):
    return value


def _decorator(*args, **kwargs):
    return lambda handler: handler


def _stubs():
    """The modules edits.py imports, as just enough to load it."""
    def module(name, **names):
        found = types.ModuleType(name)
        found.__dict__.update(names)
        return found

    class Invalid(Exception):
        pass

    def callback(handler):
        return handler

    websocket_api = module(
        "homeassistant.components.websocket_api",
        websocket_command=_decorator, async_response=_identity, require_admin=_identity,
        async_register_command=_identity, event_message=lambda *args: args,
    )
    return {
        "voluptuous": module("voluptuous", Required=_identity, Optional=_identity, Any=_identity, Invalid=Invalid),
        "aiohttp": module("aiohttp", ClientError=Exception, ClientTimeout=_identity),
        "homeassistant": module("homeassistant"),
        "homeassistant.auth": module("homeassistant.auth"),
        "homeassistant.auth.permissions": module("homeassistant.auth.permissions"),
        "homeassistant.auth.permissions.const": module("homeassistant.auth.permissions.const", POLICY_READ="read"),
        "homeassistant.components": module("homeassistant.components", websocket_api=websocket_api),
        "homeassistant.components.websocket_api": websocket_api,
        "homeassistant.core": module("homeassistant.core", callback=callback),
        "homeassistant.exceptions": module("homeassistant.exceptions", HomeAssistantError=Exception),
        "homeassistant.helpers": module("homeassistant.helpers"),
        "homeassistant.helpers.aiohttp_client": module("homeassistant.helpers.aiohttp_client", async_get_clientsession=_identity),
        "homeassistant.helpers.dispatcher": module(
            "homeassistant.helpers.dispatcher", async_dispatcher_connect=_identity, async_dispatcher_send=_identity),
        "homeassistant.helpers.storage": module("homeassistant.helpers.storage", Store=object),
        "homeassistant.util": module("homeassistant.util", slugify=lambda text: text.lower()),
    }


def _load_edits():
    package = types.ModuleType("_terrazzo_edits_pkg")
    package.__path__ = [str(ROOT)]
    with mock.patch.dict(sys.modules, {**_stubs(), package.__name__: package}):
        loaded = None
        for name in ("const", "edit_sessions", "cloud_relay", "edits"):
            spec = importlib.util.spec_from_file_location(f"{package.__name__}.{name}", ROOT / f"{name}.py")
            loaded = importlib.util.module_from_spec(spec)
            sys.modules[spec.name] = loaded
            setattr(package, name, loaded)
            spec.loader.exec_module(loaded)
        return loaded


edits = _load_edits()
es = edits.edit_sessions

BASELINE = {"views": [{"type": "sections", "sections": [{"type": "grid", "cards": []}]}]}
DRAFT = {"views": [{"type": "sections", "sections": [
    {"type": "grid", "cards": [{"type": "tile", "entity": "light.kitchen"}]}]}]}


class FakeDashboard:
    mode = "storage"
    config = {}

    def __init__(self, config):
        self.saved = config

    async def async_load(self, force):
        return self.saved

    async def async_save(self, config):
        self.saved = config


class FakeStore:
    def __init__(self):
        self.saves = 0

    def async_delay_save(self, data, delay):
        data()
        self.saves += 1


class User:
    def __init__(self, user_id, is_admin):
        self.id = user_id
        self.is_admin = is_admin


class FakeHass:
    def __init__(self, dashboard):
        self.data = {
            "lovelace": {"dashboards": {"garden": dashboard}},
            "terrazzo": {},
        }


ADMIN = User("admin", True)
OTHER_ADMIN = User("partner", True)
MEMBER = User("member", False)


class AgentApplyTest(unittest.TestCase):
    def setUp(self):
        self.dashboard = FakeDashboard(BASELINE)
        self.hass = FakeHass(self.dashboard)
        self.store = FakeStore()
        self.edits = edits.Edits(self.hass, self.store, es.EditSessions())
        self.hass.data["terrazzo"]["edits"] = self.edits
        self.session = self.edits.sessions.create("garden", "Add the kitchen", BASELINE, "admin", edits._now())
        self.draft = self.edits.sessions.submit(
            self.session["id"], DRAFT, "Kitchen light", lambda entity_id: True, "agent", edits._now())

    def apply(self, user, draft_id=None, person_request=None):
        return asyncio.run(edits.async_agent_apply(
            self.hass, user, self.session["id"], draft_id or self.draft["id"], person_request))

    def test_a_draft_nobody_has_seen_is_refused_and_says_to_show_it_first(self):
        with self.assertRaises(es.NotSeen) as refused:
            self.apply(ADMIN)
        self.assertIn("preview", str(refused.exception))
        self.assertIn("own words", str(refused.exception))
        self.assertIn("person_request", str(refused.exception))
        self.assertEqual(self.dashboard.saved, BASELINE)
        # Seen by someone else isn't seen by the person this agent acts for.
        edits.mark_seen(self.hass, OTHER_ADMIN, self.session["id"], self.draft["id"])
        with self.assertRaises(es.NotSeen):
            self.apply(ADMIN)
        self.assertEqual(self.dashboard.saved, BASELINE)

    def test_a_draft_the_person_asked_for_is_applied_unseen_and_their_words_are_kept(self):
        for nothing in ("", "   "):
            with self.assertRaises(es.NotSeen):
                self.apply(ADMIN, person_request=nothing)
        session = self.apply(ADMIN, person_request=" Apply it, I'll look later ")
        self.assertEqual(self.dashboard.saved, DRAFT)
        self.assertEqual(es.summary(session)["applied"]["person_request"], "Apply it, I'll look later")
        self.assertFalse(es.EditSessions.seen_by(self.draft, "admin"), "asking for it isn't seeing it")
        asyncio.run(edits.async_undo(self.hass, ADMIN, self.session["id"]))
        self.assertEqual(self.dashboard.saved, BASELINE)

    def test_asking_lifts_only_the_preview_check(self):
        with self.assertRaises(es.SessionError) as refused:
            self.apply(MEMBER, person_request="Apply it")
        self.assertIn("administrator", str(refused.exception))
        self.dashboard.saved = {"title": "Changed elsewhere", "views": []}
        with self.assertRaises(es.Conflict):
            self.apply(ADMIN, person_request="Apply it")
        self.assertEqual(self.dashboard.saved, {"title": "Changed elsewhere", "views": []})

    def test_only_an_administrator_can_have_their_agent_apply(self):
        edits.mark_seen(self.hass, MEMBER, self.session["id"], self.draft["id"])
        with self.assertRaises(es.SessionError) as refused:
            self.apply(MEMBER)
        self.assertIn("administrator", str(refused.exception))
        self.assertEqual(self.dashboard.saved, BASELINE)

    def test_a_seen_draft_is_applied_and_undo_restores_the_dashboard(self):
        edits.mark_seen(self.hass, ADMIN, self.session["id"], self.draft["id"])
        self.assertEqual(self.store.saves, 1, "a draft seen is saved with the session")
        session = self.apply(ADMIN)
        self.assertEqual(session["status"], es.APPLIED)
        self.assertEqual(session["applied"]["by"], "admin")
        self.assertEqual(self.dashboard.saved, DRAFT)
        # Applied: a second apply is refused, and the person can undo it as any apply.
        with self.assertRaises(es.Closed):
            self.apply(ADMIN)
        undone = asyncio.run(edits.async_undo(self.hass, ADMIN, self.session["id"]))
        self.assertEqual(undone["status"], es.OPEN)
        self.assertEqual(self.dashboard.saved, BASELINE)

    def test_a_dashboard_changed_since_the_session_started_is_still_a_conflict(self):
        edits.mark_seen(self.hass, ADMIN, self.session["id"], self.draft["id"])
        elsewhere = {"title": "Changed elsewhere", "views": []}
        self.dashboard.saved = elsewhere
        with self.assertRaises(es.Conflict):
            self.apply(ADMIN)
        self.assertEqual(self.dashboard.saved, elsewhere)

    def test_seeing_one_draft_does_not_let_another_be_applied(self):
        edits.mark_seen(self.hass, ADMIN, self.session["id"], self.draft["id"])
        newer = self.edits.sessions.submit(
            self.session["id"], {**DRAFT, "title": "Newer"}, "Newer", lambda entity_id: True, "agent", edits._now())
        with self.assertRaises(es.NotSeen):
            self.apply(ADMIN, newer["id"])
        with self.assertRaises(es.SessionError):
            edits.mark_seen(self.hass, ADMIN, self.session["id"], "no-such-draft")

    def test_what_the_agent_reads_says_which_drafts_the_person_has_seen(self):
        edits.mark_seen(self.hass, ADMIN, self.session["id"], self.draft["id"])
        read = asyncio.run(edits.async_session_for_agent(self.hass, ADMIN, self.session["id"]))
        self.assertEqual([d["seen"] for d in read["drafts"]], [True])
        self.assertIn("apply_draft", read["next"])
        by_member = asyncio.run(edits.async_session_for_agent(self.hass, MEMBER, self.session["id"]))
        self.assertEqual([d["seen"] for d in by_member["drafts"]], [False])
        # An agent without apply_draft isn't told of it.
        offered = {"get_edit_session", "submit_draft"}
        self.assertNotIn("apply_draft", asyncio.run(
            edits.async_session_for_agent(self.hass, ADMIN, self.session["id"], offered))["next"])


class FakeConnection:
    def __init__(self, user):
        self.user = user
        self.results = []

    def send_result(self, msg_id, result):
        self.results.append(result)

    def send_error(self, msg_id, code, message):
        raise AssertionError(f"{code}: {message}")


class ListTest(unittest.TestCase):
    """`terrazzo/edit/list` says whether an agent is listening, as get and start do: an app reads
    it to offer Resume on a session one will pick up."""

    def setUp(self):
        self.hass = FakeHass(FakeDashboard(BASELINE))
        self.edits = edits.Edits(self.hass, FakeStore(), es.EditSessions())
        self.hass.data["terrazzo"]["edits"] = self.edits
        self.session = self.edits.sessions.create("garden", "", BASELINE, "admin", edits._now())

    def listed(self):
        connection = FakeConnection(ADMIN)
        with mock.patch.object(edits, "dashboard_for", return_value=None):
            edits.ws_list(self.hass, connection, {"id": 1, "url_path": "garden"})
        [result] = connection.results
        return result

    def test_each_listed_session_says_whether_an_agent_is_listening(self):
        self.edits.listening_at = 0
        sessions = self.listed()["sessions"]
        self.assertEqual([s["session_id"] for s in sessions], [self.session["id"]])
        self.assertIs(sessions[0]["agent_listening"], False)
        self.edits.listening_at = edits._now()
        self.assertIs(self.listed()["sessions"][0]["agent_listening"], True)


class DashboardKeyTest(unittest.TestCase):
    def test_overview_goes_by_either_of_its_names(self):
        overview, garden = FakeDashboard(BASELINE), FakeDashboard(DRAFT)
        user = User("anna", False)
        # Older releases keep Overview at None; newer ones list it at "lovelace".
        for path in (None, "lovelace"):
            hass = types.SimpleNamespace(
                data={"lovelace": types.SimpleNamespace(dashboards={path: overview, "garden": garden})}
            )
            for asked in (None, "", "lovelace"):
                self.assertIs(edits.dashboard_for(hass, user, asked), overview)
            self.assertIs(edits.dashboard_for(hass, user, "garden"), garden)
            with self.assertRaises(es.SessionError):
                edits.dashboard_for(hass, user, "attic")


if __name__ == "__main__":
    unittest.main()
