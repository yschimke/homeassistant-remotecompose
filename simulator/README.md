# Simulator tests

End-to-end tests of the phone app in [android-simulator](https://github.com/yschimke/android-simulator)
(Robolectric on the JVM: no emulator, no KVM), against a **real Home Assistant test instance**.

Nothing here simulates Home Assistant. The instance is the release the demo server runs
(`deploy/demo-ha/compose.yaml`), started in Docker with the backup and restore test's minimal
configuration (`app-container-tests/src/test/resources/ha-config/configuration.yaml`), and
onboarded through Home Assistant's own REST API. So that a signed-in app has something real to
show, `ha_instance.py` adds `mobile_app` and one entity (a porch light) to that configuration, and
saves a default dashboard showing it, as Home Assistant stores one a person has edited. The app signs in through its real AppAuth flow, and
the tests read the instance's auth store to see what the app did. Only the phone is simulated: its
browser, backup and restore, Credential Manager's Restore Credentials. The app is the debug APK as
it ships, with no simulator checks in it.

| File | What it is |
| --- | --- |
| `ha_instance.py` | The Home Assistant test instance: start, onboard, its dashboard, its login flow, its refresh tokens |
| `client_id_mirror.py` | Opt-in, for sandboxes only: serves the app's `client_id` page to an instance with no route to github.io |
| `terrazzo.py` | The app's own steps on the simulator's Python client: launch, connect, sign in |
| `zero_tap_restore_test.py` | Zero-tap sign-in restoration (#1595, #1636): a new phone signs in with no taps; a reinstall does not |
| `phone_dns_test.py` | The phone resolving home network names for its watch (`PhoneDnsService`): no Home Assistant needed; the control channel plays the watch. Skipped on an android-simulator without home network names (`lanHosts`) |

## Running

Needs Docker, Java 21, an Android SDK platform, and the simulator CLI with `--browser` (android-simulator
0.7.0 and later). CI runs these tests through android-simulator's reusable workflow against the
release named in `.github/workflows/simulator-tests.yml`; locally, the same release. The zero-tap
test needs Restore Credentials' `largeBlob` (yschimke/android-simulator#618): until a release has
it, run it against that branch, as `simulator-ref` below or `SIM_CLI`:

```bash
./gradlew :app:assembleDebug
```

```bash
curl -fsSL https://github.com/yschimke/android-simulator/releases/download/v0.7.0/android-simulator-0.7.0.tar.gz | tar -xz -C ..
git clone --depth 1 --branch v0.7.0 https://github.com/yschimke/android-simulator ../android-simulator
```

```bash
export SIM_CLI=../android-simulator-0.7.0/bin/android-simulator
export PYTHONPATH=../android-simulator/clients/python
export COMPOSE_PREVIEW_SIMULATOR_JAVA=/path/to/jdk-21
python3 simulator/zero_tap_restore_test.py
```

To try an unreleased android-simulator, build its `main` (`./gradlew :simulator-cli:installDist`)
and point `SIM_CLI` at `simulator/cli/build/install/android-simulator/bin/android-simulator`.

Screenshots, the simulator's log and Home Assistant's log go to `simulator/build/`.

| Variable | Default | |
| --- | --- | --- |
| `HARC_BROWSER` | `host` | `device`: Home Assistant's real login page in the phone's own browser (`--browser device`), signed in to with taps and typing on its screen. `host`: the same page in the host's Chromium (`--browser host`), filled in over DevTools. `script`: no browser; the test completes the same login flow over the API the page uses and answers with the redirect (`--browser script`) |
| `HARC_APK` | `app/build/outputs/apk/debug/app-debug.apk` | the app under test |
| `HA_SERVE_CLIENT_ID` | unset | `1` in a sandbox whose Docker cannot reach github.io (see below) |
| `HARC_SIMULATOR_OUT` | `simulator/build` | evidence |

### The `client_id` page

Home Assistant approves the app's `rcha://auth-callback` redirect by fetching its `client_id` page
(`HaAuthService.CLIENT_ID`, published from `docs/terrazzo-auth/index.html`). On a GitHub runner the
instance fetches the real one. Where it cannot, `HA_SERVE_CLIENT_ID=1` serves the repo's copy under
the same name: a throwaway CA, a hosts entry and that CA in the container's trust stores, all set
before Home Assistant starts. Home Assistant itself is unchanged, and still does the check.

## What the zero-tap test shows

1. The app signs in and escrows its refresh tokens in a cloud-backed restore credential's
   `largeBlob`.
2. A cloud backup, then a restore on a new phone (a fresh simulator: an empty keystore, no
   `noBackupFilesDir`).
3. Between the backup and the restore, the dashboard is edited on Home Assistant
   (`lovelace/config/save`, as the dashboard editor does): a change the backup cannot hold.
4. The restored app reads the restore credential's `largeBlob` (Play's "restore key retrieval"),
   logs `Restored the sign-in to 1 instance(s) from the restore credential`, and with no taps shows
   the edited
   dashboard, connected: its session with Home Assistant is live, not the app's cache.
5. Home Assistant's auth store shows the old phone's refresh token used again after the restore.

The control, `reinstall` (an uninstall deletes the restore credential), opens on the pre-filled
sign-in screen ("…but not your sign-in").

This covers what `:app-container-tests` `BackupRestoreTest` does on an emulator, plus the new-phone
half that needs Play services' Restore Credentials, and needs no KVM.
