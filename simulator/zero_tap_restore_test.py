"""Zero-tap sign-in restoration (#1595, #1636) against a real Home Assistant.

Google Play requires, from April 2027, that an app a user was signed in to is still signed in after
a move to a new phone. Play counts a "restore key retrieval": the restored app reading its
Credential Manager restore credential. Terrazzo keeps its refresh tokens in one, in the restore
key's WebAuthn `largeBlob` (Play services 26.43 and later), never in the app's backup.

1. Start a real Home Assistant test instance and onboard its owner.
2. Sign the app in to it through its real browser sign-in.
3. Back the app up (cloud, end-to-end encrypted: the phone has a screen lock), then restore it on
   a new phone: a fresh simulator, so an empty keystore and no `noBackupFilesDir`.
4. The restored app reads its restore credential's largeBlob, recovers the tokens and opens signed in, with
   no taps, connected: it shows a dashboard edited after the backup, so its session with Home
   Assistant is live, not the app's cache. Home Assistant's own auth store shows the same refresh token used
   again.

The control: a restore after an uninstall (`reinstall`), which deletes the restore credential,
must not come back signed in silently; it opens on the pre-filled sign-in screen.

Run: `python3 simulator/zero_tap_restore_test.py` (see simulator/README.md).
"""
from __future__ import annotations

import os
import shutil
import sys
import unittest
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from ha_instance import HomeAssistant  # noqa: E402
from terrazzo import (  # noqa: E402
    APK,
    SIGN_IN_AGAIN,
    SIGN_IN_SCREEN,
    SIGNED_IN,
    launch,
    restore_credential_calls,
    sign_in,
    wait_signed_in,
)

OUT = Path(os.environ.get("HARC_SIMULATOR_OUT", Path(__file__).resolve().parent / "build"))
RECOVERED = "Restored the sign-in to 1 instance(s) from the restore credential"
NOT_ESCROWED = "No sign-in escrowed for this install"
CLIENT = "terrazzo-auth"
# The dashboard's card title once it is edited after the backup: only a live session sees it.
AFTER_BACKUP = "Edited after the backup"


class ZeroTapRestoreTest(unittest.TestCase):
    ha: HomeAssistant

    @classmethod
    def setUpClass(cls) -> None:
        if not APK.is_file():
            raise unittest.SkipTest(f"no app APK at {APK}: ./gradlew :app:assembleDebug")
        OUT.mkdir(parents=True, exist_ok=True)
        cls.ha = HomeAssistant(serve_client_id=os.environ.get("HA_SERVE_CLIENT_ID") == "1")
        cls.ha.start()

    @classmethod
    def tearDownClass(cls) -> None:
        (OUT / "home-assistant.log").write_text(cls.ha.logs())
        cls.ha.stop()

    def _signed_in_then_restored(self, name: str, transport: str):
        """Signs in, backs up over [transport] and restores on a new phone. Returns the session,
        its log, the refresh token the app signed in with, and when the restore started."""
        out = OUT / name
        shutil.rmtree(out, ignore_errors=True)
        out.mkdir(parents=True)
        log = out / "simulator.log"
        sim = launch(log).__enter__()
        self.addCleanup(sim.close)
        sim.permissions(grant=["android.permission.POST_NOTIFICATIONS"])

        signing_in_at = datetime.now(timezone.utc).isoformat()
        sign_in(sim, self.ha)
        sim.screenshot(str(out / "1-signed-in.png"))
        calls = restore_credential_calls(sim)
        self.assertIn(
            {
                "op": "create",
                "package": "ee.schimke.harc",
                "outcome": "created (cloud), largeBlob supported",
            },
            calls,
            "signing in creates a cloud-backed restore key that can hold the tokens",
        )
        self.assertIn(
            {"op": "get", "package": "ee.schimke.harc", "outcome": "returned, largeBlob written"},
            calls,
            "signing in escrows the tokens in the restore key's largeBlob",
        )
        token = self.ha.wait_token_created_after(CLIENT, signing_in_at)

        backup = sim.cmd("backup", to=str(out / "backup-set"), transport=transport)
        self.assertGreater(backup.get("files", 0), 0, f"the {transport} backup took no files")
        # Something the backup cannot hold: a restored app shows it only from a live connection.
        self.ha.edit_dashboard(AFTER_BACKUP)
        restored_at = datetime.now(timezone.utc).isoformat()
        sim.cmd("restore", timeout=600, **{"from": str(out / "backup-set")})
        return sim, log, token, restored_at, out

    def test_a_new_phone_is_signed_in_with_no_taps(self) -> None:
        sim, log, token, restored_at, out = self._signed_in_then_restored("cloud", "cloud")

        wait_signed_in(sim, shown=AFTER_BACKUP)
        sim.screenshot(str(out / "2-new-phone.png"))
        self.assertNotIn(SIGN_IN_SCREEN, sim.texts())
        read = [
            call
            for call in restore_credential_calls(sim)
            if call.get("op") == "get"
            and call.get("outcome", "").startswith("returned, largeBlob read")
        ]
        self.assertTrue(
            read, "the restored app reads its restore key's largeBlob: Play's restore key retrieval"
        )
        self.assertIn(RECOVERED, log.read_text())
        # Home Assistant's side: the old phone's refresh token, used again by the new phone.
        self.ha.wait_token_used_after(token["id"], restored_at)

    def test_a_reinstall_signs_in_again(self) -> None:
        sim, log, token, _, out = self._signed_in_then_restored("reinstall", "reinstall")

        sim.wait_for(SIGN_IN_AGAIN, timeout=60)
        sim.screenshot(str(out / "2-reinstalled.png"))
        self.assertNotIn(SIGNED_IN, sim.texts())
        self.assertNotIn(AFTER_BACKUP, sim.texts())
        self.assertIn(
            {"op": "get", "package": "ee.schimke.harc", "outcome": "no restore credential"},
            restore_credential_calls(sim),
        )
        self.assertIn(NOT_ESCROWED, log.read_text())


if __name__ == "__main__":
    unittest.main(verbosity=2)
