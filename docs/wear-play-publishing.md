# Wear Play publishing

`:wear` ships in the **same Play app as the phone** (`ee.schimke.harc`), as a
Wear OS form-factor release. It publishes with Gradle Play Publisher (GPP) to
the dedicated `wear:internal` track, so a Wear upload never replaces the phone
bundle on the shared `internal` track.

| | Phone (`:app`) | Wear (`:wear`) |
|---|---|---|
| Package | `ee.schimke.harc` | `ee.schimke.harc` |
| `versionCode` | `MMmmpp * 10` (e.g. `1450` for 0.1.45) | `MMmmpp * 10 + 2` (e.g. `1452`) |
| Play track | `internal` | `wear:internal` |
| Upload key | `HARC_*` keystore | same keystore (one key lineage per Play app) |
| Release notes | `app/src/main/play/release-notes/en-GB/internal.txt` | `wear/src/main/play/release-notes/en-GB/default.txt` |
| Listing text and graphics | `app/src/main/play/listings/en-GB/` | none: the listing is shared, so Wear screenshots go in the app's `graphics/wear-screenshots/` |

The shared code base keeps every release's phone code above the previous
release's Wear code. Play Publisher refuses an upload whose code is not above
the app's highest existing one, across all tracks, so a per-module scheme
would break the phone upload after the first Wear release. (0.1.44 and
earlier phone builds used plain `MMmmpp`; the ×10 jump is monotonic.)

The listing is shared too, so `full-description.txt` there must mention
Wear OS: Google rejects Wear releases whose description doesn't.

Both versions follow release-please (`x-release-please-version`), so a release
bumps them together; nothing to bump by hand.

## Data safety form

The phone and Wear apps share one Play listing, so one data safety form.
Since template usage tracking
([template-usage-tracking.md](followups/template-usage-tracking.md),
[privacy policy](privacy.md)) it declares:

| Data type | Collected | Shared | Optional | Purpose | Notes |
| --- | --- | --- | --- | --- | --- |
| App activity → Other app activity | Yes | No | Yes (opt-in, off by default) | Analytics | Anonymous, aggregate: which card designs drew cards, bucketed counts, no identifiers |

Data is encrypted in transit (HTTPS) and users can turn it off in
Settings; pending counts are deleted when they do. On the phone the one
setting covers the dashboard and its home-screen widgets (rows tagged
`surface` `phone` or `widget`); the Wear app collects nothing, so the
Wear form factor adds nothing to this table. Design downloads also
send a fixed per-release User-Agent that the server counts; that is not
user data (it is the same for every install of a release), so it needs
no row. Update this table and the form together.

## One-time Play Console setup

1. In the existing **Terrazzo** Play app, open **Test and release → Advanced
   settings → Form factors**, add **Wear OS** and accept its terms. That
   creates the Wear form-factor tracks, `wear:internal` among them.
2. Under **Testing → Internal testing**, switch the form-factor selector to
   **Wear OS only** and add your tester list.
3. Get Wear screenshots onto the store listing; Play won't review the Wear
   release without one. They're rendered from the `Play_Wear_*` previews in
   `wear/.../ui/WearPreviews.kt` into
   `app/src/main/play/listings/en-GB/graphics/wear-screenshots/` by
   `scripts/render-play-screenshots.sh` (the **Play Store graphics** workflow
   reruns it weekly). Upload them by setting `PLAY_PUBLISH_LISTING=true`, so
   releases run `:app:publishReleaseListing`, or upload them by hand in the Console.
4. The service account in `PLAY_SERVICE_ACCOUNT_JSON` already has access to
   this app for the phone; it needs **Release to testing tracks** (or Release
   manager), which covers the Wear tracks too.
5. Set the repository variable `PLAY_PUBLISH_WEAR=true`
   (**Settings → Secrets and variables → Actions → Variables**).

## Releasing

Once `PLAY_PUBLISH_WEAR` is `true`, every release the release-please PR cuts
also runs `:wear:publishReleaseBundle`. Both bundles go out as **completed**
releases (`releaseStatus = COMPLETED`), so merging the release-please PR is the
only manual step: the phone build reaches `internal` testers and the Wear build
`wear:internal` testers without a Console visit.

A day after a release reaches internal testing, **Play promote (scheduled)**
(`play-promote-scheduled.yml`, hourly) promotes it on to closed testing (`alpha` /
`wear:alpha`) with **Play promote** (`play-promote.yml`), without rebuilding. Only
the latest GitHub release is promoted: one superseded within its day is skipped,
and the newer one gets its own full day. The day counts from the Play upload:
the release job attaches `play-internal.json` to the GitHub release when the
upload succeeds, listing which apps it uploaded, and only those are promoted. A
release without it (upload failed or skipped) is never promoted, and a later
re-upload for the same tag (e.g. Wear only) adds its app and restarts the day.
Closed testing goes through Play review
before testers get it. Repository variables control it:

| Variable | Effect |
| --- | --- |
| `PLAY_AUTO_CLOSED_TESTING` | `false` stops releases at internal testing. Unset or anything else promotes to `alpha`. |
| `PLAY_PROMOTE_DELAY_HOURS` | Hours on internal before promoting. Default `24`. |
| `PLAY_AUTO_PRODUCTION` | `true` also promotes `alpha` → `production` (and `wear:production`) in the same run. Set it once Play has granted production access. Play reviews it, then it goes live (or waits for **Publish** if managed publishing is on). |
| `PLAY_PRODUCTION_USER_FRACTION` | e.g. `0.2` makes the production release a staged rollout to that fraction instead of 100%. |

Each upload is dispatched once. To retry a failed promotion, or promote early,
run **Actions → Play promote**.

Without the variable, publish one release by hand: **Actions → Release → Run
workflow** with the tag and **publish_wear** ticked. For a version whose phone
bundle is already on Play (any tag a release-please run already published),
also untick **publish_app**: Play Publisher refuses to upload the same phone
version code twice, and that failure would stop the job before the Wear step.

The Wear step needs the same secrets as the phone upload
(`SIGNING_KEYSTORE`, `HARC_KEYSTORE_PASSWORD`, `HARC_KEY_ALIAS`,
`HARC_KEY_PASSWORD`, `PLAY_SERVICE_ACCOUNT_JSON`); without any of them it is
skipped and the run summary says so.

## Locally

```sh
export HARC_KEYSTORE_PATH=/path/upload.jks HARC_KEYSTORE_PASSWORD=… HARC_KEY_ALIAS=… HARC_KEY_PASSWORD=…
./gradlew :wear:bundleRelease                      # signed AAB under wear/build/outputs/bundle/release/
ANDROID_PUBLISHER_CREDENTIALS="$(cat key.json)" ./gradlew :wear:publishReleaseBundle
```

Without `ANDROID_PUBLISHER_CREDENTIALS` the Play tasks are disabled; without
`HARC_KEYSTORE_PATH` the bundle is unsigned and Play will reject it.
