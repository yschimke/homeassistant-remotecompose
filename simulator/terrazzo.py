"""Terrazzo's own steps in the simulator, on the simulator's Python client (`android_simulator`).

The app is the debug APK as it ships; nothing in it knows it runs in the simulator. It signs in to
a real Home Assistant (`ha_instance.HomeAssistant`) through its real AppAuth flow: the authorize
page opens in the device's browser (`--browser`), and the redirect to `rcha://auth-callback` comes
back through the app's own intent filter.
"""
from __future__ import annotations

import os
from pathlib import Path

try:
    from android_simulator import Simulator
except ImportError as e:  # pragma: no cover - a setup error, said plainly
    raise SystemExit(
        "android_simulator is not installed: pip install "
        '"git+https://github.com/yschimke/android-simulator#subdirectory=clients/python", '
        "or put that checkout's clients/python on PYTHONPATH"
    ) from e

from ha_instance import OWNER, PORCH_LIGHT_NAME, REPO, HomeAssistant

APK = Path(os.environ.get("HARC_APK", REPO / "app/build/outputs/apk/debug/app-debug.apk"))
# `device`: Home Assistant's real login page in the device's own browser, on the phone's screen,
# signed in to with taps and typing. `host`: the same page in the host's Chromium, filled in over
# DevTools. `script`: no browser; the test completes the login flow over the API the page uses,
# and answers with the redirect.
BROWSER = os.environ.get("HARC_BROWSER", "host")
KEYCODE_DEL = 67

# Signed in and connected: the app's live status, and the test instance's dashboard
# (`ha_instance.DASHBOARD`), which only a working session with Home Assistant can fetch.
CONNECTED = "Connected"
SIGNED_IN = PORCH_LIGHT_NAME
SIGN_IN_SCREEN = "Connect to Home Assistant"
SIGN_IN_AGAIN = "but not your sign-in"


def launch(log: Path, browser: str = BROWSER, args: tuple[str, ...] = ()) -> Simulator:
    """The app on a phone with a screen lock: end-to-end encrypted backup, so cloud backups and
    cloud-backed restore keys happen, as on most real phones. [args]: more of the simulator's."""
    return Simulator([str(APK)], args=["--screen-lock", "--browser", browser, *args], log=str(log))


def connect(sim: Simulator, url: str) -> None:
    """Types [url] into the sign-in screen's address field, which may be filled in, and taps Connect."""
    sim.tap("Home Assistant address")
    sim.cmd("key", key="A", meta="ctrl")
    sim.cmd("key", key=KEYCODE_DEL)
    sim.type_text(url)
    sim.tap("Connect")


def sign_in(
    sim: Simulator, ha: HomeAssistant, browser: str = BROWSER, shown: str = SIGNED_IN
) -> None:
    """Signs in to [ha] as its owner, through the app's browser sign-in, until its dashboard shows
    [shown]."""
    mark = sim.mark()
    connect(sim, ha.device_url)
    opened = sim.wait_event("browser", op="open", since=mark, timeout=90)
    if browser == "script":
        sim.cmd("browser", url=ha.login(opened["url"]))
    else:
        _log_in(sim, mark)
    wait_signed_in(sim, shown)


def wait_signed_in(sim: Simulator, shown: str = SIGNED_IN, timeout: float = 90) -> None:
    """Waits for the app's dashboard to show [shown] with a live connection to Home Assistant."""
    sim.wait_for(shown, timeout=timeout)
    sim.wait_for(CONNECTED, timeout=timeout)


def _log_in(sim: Simulator, since: int) -> None:
    """Logs in on Home Assistant's own login page, as a person would: in `device` mode with taps
    and typing on the phone's screen, in `host` mode in the host's Chromium."""
    page = sim.browser()
    username, password = OWNER
    # `#id` picks a field alike in both modes: a node's resourceId in `device`, CSS in `host`.
    user_field, password_field = "#username", "#password"
    if not page.wait(user_field, timeout=30):
        raise AssertionError(f"Home Assistant's login page never showed {user_field}")
    page.fill(user_field, username)
    page.fill(password_field, password)
    page.click("text=Log in")
    page.wait_return(since=since, timeout=60, ok=True)


def restore_credential_calls(sim: Simulator) -> list[dict]:
    """Credential Manager's Restore Credentials calls on this phone (`create`, `get`, …)."""
    return sim.cmd("restoreCredential").get("history", [])
