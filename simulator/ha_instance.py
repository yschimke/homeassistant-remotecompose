"""A real Home Assistant test instance for the simulator tests.

Not a stand-in: the release the demo server runs (`deploy/demo-ha/compose.yaml`, so Renovate moves
both), started in Docker with the backup and restore test's minimal configuration
(`app-container-tests/src/test/resources/ha-config/configuration.yaml`), and onboarded through
Home Assistant's own REST API, as `HomeAssistantContainer` does. The app signs in to it through its
real login flow, and the tests read its auth store to see which refresh token the app used.

Standard library only; needs the `docker` CLI.
"""
from __future__ import annotations

import json
import re
import subprocess
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
COMPOSE = REPO / "deploy/demo-ha/compose.yaml"
CONFIG = REPO / "app-container-tests/src/test/resources/ha-config/configuration.yaml"
PORT = 8123
# The device reaches the host at 10.0.2.2, as from an emulator; the simulator maps it.
DEVICE_HOST = "10.0.2.2"
OWNER = ("restore", "restore-test-password")
# What the simulator tests add to that configuration, so a signed-in app has something real to
# show: `mobile_app`, which the app registers with, and one entity.
EXTRA_CONFIG = """
mobile_app:
input_boolean:
  porch_light:
    name: Porch light
"""
PORCH_LIGHT = "input_boolean.porch_light"
PORCH_LIGHT_NAME = "Porch light"
# The default dashboard as Home Assistant stores one a person has edited (`.storage/lovelace`), so
# `lovelace/config` answers with it: an instance never edited has none ("No config found").
DASHBOARD_TITLE = "Outside"


def dashboard(card_title: str = DASHBOARD_TITLE, cards: list[dict] | None = None) -> dict:
    """The default dashboard as `.storage/lovelace` holds it: [cards], else one entities card,
    [card_title]."""
    if cards is None:
        cards = [{"type": "entities", "title": card_title, "entities": [PORCH_LIGHT]}]
    return {
        "version": 1,
        "minor_version": 1,
        "key": "lovelace",
        "data": {"config": {"views": [{"title": "Home", "path": "home", "cards": cards}]}},
    }


def pinned_image() -> str:
    """The Home Assistant image the demo server runs."""
    match = re.search(r"image:\s*(ghcr\.io/home-assistant/home-assistant:\S+)", COMPOSE.read_text())
    if not match:
        raise RuntimeError(f"no Home Assistant image in {COMPOSE}")
    return match.group(1)


class HomeAssistant:
    """One throwaway instance: `with HomeAssistant() as ha:`; removed on exit."""

    def __init__(
        self,
        name: str = "harc-simulator-ha",
        port: int = PORT,
        image: str | None = None,
        serve_client_id: bool = False,
        config: str = "",
        cards: list[dict] | None = None,
    ):
        """[serve_client_id]: serve the app's `client_id` page locally (`client_id_mirror`), for a
        sandbox whose Docker cannot reach github.io. [config]: more `configuration.yaml`, such as
        `demo:` for Home Assistant's demo devices. [cards]: the default dashboard's cards."""
        self.serve_client_id = serve_client_id
        self.config = config
        self.cards = cards
        self._mirror = None
        self.name = name
        self.port = port
        self.image = image or pinned_image()
        self.url = f"http://localhost:{port}"
        self.device_url = f"http://{DEVICE_HOST}:{port}"
        self.owner_token: str | None = None

    # -- lifecycle ----------------------------------------------------------------------------------

    def __enter__(self) -> "HomeAssistant":
        self.start()
        return self

    def __exit__(self, *exc: object) -> None:
        self.stop()

    def start(self, timeout: float = 240) -> None:
        subprocess.run(["docker", "rm", "-f", self.name], capture_output=True)
        if self.serve_client_id:
            from client_id_mirror import ClientIdMirror

            self._mirror = ClientIdMirror()
            self._mirror.start()
        self._create()
        self._wait(timeout)
        self.onboard(*OWNER)

    def _create(self) -> None:
        # The configuration is copied in, not mounted: the instance's state stays in the container.
        extra = ["--add-host", "yschimke.github.io:host-gateway"] if self._mirror else []
        subprocess.run(
            ["docker", "create", "--name", self.name, "-p", f"{self.port}:{PORT}", *extra, self.image],
            check=True, capture_output=True,
        )
        if self._mirror:
            self._mirror.prepare(self.name, self.image)
        with tempfile.TemporaryDirectory() as tmp:
            config = Path(tmp) / "config"
            (config / ".storage").mkdir(parents=True)
            (config / "configuration.yaml").write_text(CONFIG.read_text() + EXTRA_CONFIG + self.config)
            (config / ".storage/lovelace").write_text(json.dumps(dashboard(cards=self.cards), indent=2))
            subprocess.run(
                ["docker", "cp", f"{config}/.", f"{self.name}:/config/"],
                check=True, capture_output=True,
            )
        subprocess.run(["docker", "start", self.name], check=True, capture_output=True)

    def stop(self) -> None:
        subprocess.run(["docker", "rm", "-f", self.name], capture_output=True)
        if self._mirror:
            self._mirror.stop()

    def logs(self) -> str:
        done = subprocess.run(["docker", "logs", self.name], capture_output=True, text=True)
        return done.stdout + done.stderr

    def _wait(self, timeout: float) -> None:
        # Onboarding answers before any user exists, so this is up as soon as the frontend is.
        deadline = time.time() + timeout
        while time.time() < deadline:
            try:
                with urllib.request.urlopen(f"{self.url}/api/onboarding", timeout=5) as r:
                    if r.status == 200:
                        return
            except (urllib.error.URLError, ConnectionError, OSError):
                pass
            time.sleep(2)
        raise RuntimeError(f"Home Assistant did not start in {timeout}s:\n{self.logs()[-3000:]}")

    # -- Home Assistant's own API -------------------------------------------------------------------

    def onboard(self, username: str, password: str) -> None:
        """First-run onboarding over the REST API: the owner, then the remaining steps."""
        client_id = f"{self.url}/"
        created = self.post_json(
            "/api/onboarding/users",
            {"client_id": client_id, "name": "Simulator Test", "username": username,
             "password": password, "language": "en"},
        )
        tokens = self.post_form(
            "/auth/token",
            {"client_id": client_id, "code": created["auth_code"], "grant_type": "authorization_code"},
        )
        self.owner_token = tokens["access_token"]
        for step in ("core_config", "analytics"):
            self.post_json(f"/api/onboarding/{step}", {}, bearer=self.owner_token)

    def login(self, authorize_url: str, username: str = OWNER[0], password: str = OWNER[1]) -> str:
        """What a person does on the authorize page, through the login flow API the page itself
        calls: returns the redirect the browser would follow (`rcha://auth-callback?code=…`).

        The PKCE challenge AppAuth put in the authorize URL goes into the flow, as the page passes
        it; without it the app's token exchange is refused."""
        query = dict(urllib.parse.parse_qsl(urllib.parse.urlsplit(authorize_url).query))
        start = {"client_id": query["client_id"], "handler": ["homeassistant", None],
                 "redirect_uri": query["redirect_uri"]}
        for key in ("code_challenge", "code_challenge_method"):
            if key in query:
                start[key] = query[key]
        flow = self.post_json("/auth/login_flow", start)
        done = self.post_json(
            f"/auth/login_flow/{flow['flow_id']}",
            {"username": username, "password": password, "client_id": query["client_id"]},
        )
        if done.get("type") != "create_entry":
            raise RuntimeError(f"Home Assistant refused the login: {done}")
        params = {"code": done["result"]}
        if "state" in query:
            params["state"] = query["state"]
        return f"{query['redirect_uri']}?{urllib.parse.urlencode(params)}"

    def refresh_tokens(self, client_id_contains: str = "") -> list[dict]:
        """The instance's refresh tokens (its auth store), optionally only one client's."""
        done = subprocess.run(
            ["docker", "exec", self.name, "cat", "/config/.storage/auth"],
            capture_output=True, text=True, check=True,
        )
        tokens = json.loads(done.stdout)["data"]["refresh_tokens"]
        return [t for t in tokens if client_id_contains in (t.get("client_id") or "")]

    def wait_token_created_after(self, client_id_contains: str, after: str, timeout: float = 60) -> dict:
        """The newest refresh token of the client issued after ISO time [after], once Home
        Assistant has saved it (a few seconds after the token exchange)."""
        deadline = time.time() + timeout
        while time.time() < deadline:
            issued = [t for t in self.refresh_tokens(client_id_contains) if t["created_at"] > after]
            if issued:
                return max(issued, key=lambda t: t["created_at"])
            time.sleep(2)
        raise AssertionError(f"no refresh token for {client_id_contains} issued after {after}")

    def wait_token_used_after(self, token_id: str, after: str, timeout: float = 60) -> dict:
        """Waits until refresh token [token_id] was last used after ISO time [after]. Home
        Assistant saves its auth store a few seconds after a change."""
        deadline = time.time() + timeout
        while time.time() < deadline:
            for token in self.refresh_tokens():
                if token["id"] == token_id and (token.get("last_used_at") or "") > after:
                    return token
            time.sleep(2)
        raise AssertionError(f"refresh token {token_id[:8]} was not used after {after}")

    def edit_dashboard(self, card_title: str) -> dict:
        """Saves a new default dashboard whose card is titled [card_title], as the dashboard editor
        does (`lovelace/config/save`), and returns what `lovelace/config` then answers. Run with the
        container's own Python, which has aiohttp."""
        script = (
            "import asyncio, aiohttp, json, sys\n"
            "async def main():\n"
            "    async with aiohttp.ClientSession() as s, s.ws_connect("
            f"'http://localhost:{PORT}/api/websocket') as ws:\n"
            "        await ws.receive_json()\n"
            "        await ws.send_json({'type': 'auth', 'access_token': sys.argv[1]})\n"
            "        assert (await ws.receive_json())['type'] == 'auth_ok'\n"
            "        await ws.send_json({'id': 1, 'type': 'lovelace/config/save',"
            " 'config': json.loads(sys.argv[2])})\n"
            "        assert (await ws.receive_json())['success']\n"
            "        await ws.send_json({'id': 2, 'type': 'lovelace/config'})\n"
            "        print(json.dumps((await ws.receive_json())['result']))\n"
            "asyncio.run(main())\n"
        )
        config = dashboard(card_title)["data"]["config"]
        done = subprocess.run(
            ["docker", "exec", self.name, "python3", "-c", script, self._access_token(),
             json.dumps(config)],
            check=True, capture_output=True, text=True,
        )
        return json.loads(done.stdout)

    def state(self, entity_id: str) -> str:
        """[entity_id]'s state."""
        headers = {"Authorization": f"Bearer {self._access_token()}"}
        return self._send(f"/api/states/{entity_id}", None, headers)["state"]

    def call(self, domain: str, service: str, entity_id: str) -> None:
        """Calls a service on [entity_id], as another person or an automation would."""
        self.post_json(
            f"/api/services/{domain}/{service}", {"entity_id": entity_id}, self._access_token()
        )

    def _access_token(self) -> str:
        """A fresh access token of the owner's, from Home Assistant's own login flow."""
        client_id = f"{self.url}/"
        flow = self.post_json("/auth/login_flow", {
            "client_id": client_id, "handler": ["homeassistant", None], "redirect_uri": client_id})
        step = self.post_json(f"/auth/login_flow/{flow['flow_id']}", {
            "client_id": client_id, "username": OWNER[0], "password": OWNER[1]})
        return self.post_form("/auth/token", {
            "client_id": client_id, "code": step["result"], "grant_type": "authorization_code",
        })["access_token"]

    def post_json(self, path: str, body: dict, bearer: str | None = None) -> dict:
        headers = {"Content-Type": "application/json"}
        if bearer:
            headers["Authorization"] = f"Bearer {bearer}"
        return self._send(path, json.dumps(body).encode(), headers)

    def post_form(self, path: str, form: dict) -> dict:
        body = urllib.parse.urlencode(form).encode()
        return self._send(path, body, {"Content-Type": "application/x-www-form-urlencoded"})

    def _send(self, path: str, body: bytes | None, headers: dict) -> dict:
        request = urllib.request.Request(self.url + path, body, headers)
        with urllib.request.urlopen(request, timeout=30) as response:
            text = response.read().decode() or "{}"
        parsed = json.loads(text)
        return parsed if isinstance(parsed, dict) else {}
