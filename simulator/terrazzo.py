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

from ha_instance import OWNER, REPO, HomeAssistant

APK = Path(os.environ.get("HARC_APK", REPO / "app/build/outputs/apk/debug/app-debug.apk"))
# `host`: Home Assistant's real login page, in the host's Chromium. `script`: no browser; the test
# completes the login flow over the API the page uses, and answers with the redirect.
BROWSER = os.environ.get("HARC_BROWSER", "host")
KEYCODE_DEL = 67

SIGNED_IN = "Home"
SIGN_IN_SCREEN = "Connect to Home Assistant"
SIGN_IN_AGAIN = "but not your sign-in"


def launch(log: Path, browser: str = BROWSER) -> Simulator:
    """The app on a phone with a screen lock: end-to-end encrypted backup, so cloud backups and
    cloud-backed restore keys happen, as on most real phones."""
    return Simulator([str(APK)], args=["--screen-lock", "--browser", browser], log=str(log))


def connect(sim: Simulator, url: str) -> None:
    """Types [url] into the sign-in screen's URL field, which starts filled in, and taps Connect."""
    sim.tap("Base URL")
    sim.cmd("key", key="A", meta="ctrl")
    sim.cmd("key", key=KEYCODE_DEL)
    sim.type_text(url)
    sim.tap("Connect")


def sign_in(sim: Simulator, ha: HomeAssistant, browser: str = BROWSER) -> None:
    """Signs in to [ha] as its owner, through the app's browser sign-in."""
    mark = sim.mark()
    connect(sim, ha.device_url)
    opened = sim.wait_event("browser", op="open", since=mark, timeout=90)
    if browser == "script":
        sim.cmd("browser", url=ha.login(opened["url"]))
    else:
        username, password = OWNER
        sim.cmd("browser", op="wait", selector="input[name=username]", timeoutMs=30000)
        sim.cmd("browser", op="fill", selector="input[name=username]", value=username)
        sim.cmd("browser", op="fill", selector="input[name=password]", value=password)
        sim.cmd("browser", op="click", selector="text=Log in")
        sim.wait_event("browser", op="return", since=mark, timeout=60, ok=True)
    sim.wait_for(SIGNED_IN, timeout=60)


def restore_credential_calls(sim: Simulator) -> list[dict]:
    """Credential Manager's Restore Credentials calls on this phone (`create`, `get`, …)."""
    return sim.cmd("restoreCredential").get("history", [])
