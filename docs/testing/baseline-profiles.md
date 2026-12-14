# Baseline profiles and macrobenchmarks

`:app` and `:wear` each ship a baseline profile (plus a startup profile for DEX layout) and
apply `androidx.profileinstaller`, so sideloaded and non-Play installs get the AOT benefit too.
The profiles are produced, and the apps measured, by two `com.android.test` modules:

| Module | Target | Journeys |
| --- | --- | --- |
| `:app-benchmark` | `:app` | Cold start into demo mode, then switch to the 3D Printing, Meshcore and GitHub boards and fling each (the default Security board fits on one screen); then the 3D Printing board again with every section open, dragged |
| `:wear-benchmark` | `:wear` | Cold start onto the top-level list, seeded with a demo phone's pins (`terrazzo.test.seed_pins=true`), fling the pinned cards, open the pinned section, open Settings and fling it, open the dashboard library |

Each module has a `BaselineProfileGenerator`, a `StartupBenchmark` (`StartupTimingMetric`, cold)
and a `ScrollBenchmark` (`FrameTimingMetric`, i.e. jank), the latter two run with no compilation
and with the baseline profile so the profile's effect shows as the gap.

`:app-benchmark` also has `DashboardScrollJankBenchmark`, for the jank of cards coming on screen.
`ScrollBenchmark` flings with sections collapsed (the default), so few cards enter view; this one
opens every section (`terrazzo.test.expand_sections=true`) and drags the 3D Printing board down
and back at a steady pace, from a cold process each iteration: the way down meets every card for
the first time, the way back cards already played. Besides `FrameTimingMetric` it reports
`TraceSectionMetric` sums and counts for the app's `harc:cardTemplate`, `harc:captureDocument`
and `harc:decodeDocument` sections (`HarcTraceSections` in `rc-converter`), the main-thread work
a card does as it appears. Run it alone with
`-Pandroid.testInstrumentationRunnerArguments.class=ee.schimke.terrazzo.benchmark.DashboardScrollJankBenchmark`.

Both modules have a `MemoryBenchmark` (`MemoryUsageMetric`: Java heap, anonymous and file-backed
RSS), with the baseline profile and a fresh process each iteration. Its browse test (the phone's
expanded 3D Printing board dragged down and back; the watch's pins and pinned section flung)
reports the peak (`Max`) and where memory settles (`Last`). Its `trimInBackground` test browses
the same way in its setup, then goes home, sends `am send-trim-memory <package> BACKGROUND` and
waits for ART's background collection: `CardMemory` (in `rc-converter`, installed by the
phone, watch and TV `Application`s) drops every rebuildable card cache at that level, so `Last` there should sit
well below the browse's. While the UI is only hidden the document cache keeps its 32 most recent
documents, and Coil's decoded bitmaps stay warm for a quick return. Coil clears them itself at
`BACKGROUND`, and so does `CardMemory`'s full release. While the experimental `MonitoringService`
runs, Android sends no `UI_HIDDEN`, so the service does that trim itself on UI stop and clears
Coil's memory cache too. Whether 32 is enough is measured in the field: on
phone builds with the Firebase backend each document-cache trim logs a `card_cache_trim`
Analytics event (`level`, `size_before`, `kept`, `keep_limit`, and for the trim before it
`prev_level`, `prev_dropped` and `prev_rerequested`: how many of the documents it dropped were
asked for again before this trim, each a re-encode). A high `prev_rerequested` after a
`UI_HIDDEN` (20) trim means the app should keep more. The watch has no Analytics.

## Memory budgets (Android 17 QPR2)

Release builds of both apps declare `<memory-budget>` clauses in `src/release/AndroidManifest.xml`
(phone 176 MB perceptible and background, calibrated below; watch 64 / 48 MB, not yet measured;
foreground unconstrained), read
from Android 17 QPR2 (API 37.2) on. `CardMemory.install` registers a `MemoryBudgetManager`
over-budget listener for both the **package** budget and the **process** budget. Manifest clauses
land on the package budget; a runtime `setProcessBudgetBytes` or `am memory-limiter manual -p`
lands on the process budget. Each callback runs a `RUNNING_CRITICAL` trim and the host's
`release`, at most once every 30 s (`OverBudgetReleaseGate`). Every callback is still reported.
On the phone with the Firebase backend, each reported window logs `memory_over_budget`: `scope`
(`package` or `process`), `count`, `usage_mb`, `peak_usage_mb`, `budget_mb`, `window_s`. The first
breach in a burst reports straight away; later ones back off exponentially (1 min doubling to
30 min, reset after 10 quiet minutes). `budget_mb` is the budget the callback receives.

What the emulators showed, December 2026
([#1936](https://github.com/yschimke/homeassistant-remotecompose/issues/1936)). Phone images were
4 GB. The phone test used `benchmarkRelease`: non-debuggable, minified, with `minorApiLevel = 2`.

| Image | Background clause | Foreground clause (100 MB test) |
| --- | --- | --- |
| `android-37.2;google_apis_ps16k` rev 7 (built 5 Oct) | Not enforced: package budget 0, UID `memory.high` `max` | Enforced; after one callback the limiter raised the limit by 100 MB |
| `android-canary-20261104` rev 18 (37.2, built 28 Oct) | Enforced: package budget 80 MB, UID `memory.high` 80 MB, package callback on Home and in a job-started process | Enforced; repeated callbacks at 100 MB, no raise |
| `android-38.0-beta1` (Android 18 Beta 1, reports 37.2, built 29 Nov) | Enforced, as Canary | Enforced, as Canary |
| `android-37.2;android-wear-signed` (Wear OS 7.1) | Not enforced; the memory limiter is off on this image (`am memory-limiter status`: `limits=false`) | Not tested |

- Rev 7 is stale. It disagrees with the
  [budgets guide](https://developer.android.com/topic/performance/memory/app-memory-budgets),
  which says a cached process keeps its `background` budget; the two newer images agree with it.
- Manifest clauses are the **package** budget on every image. `getProcessBudgetBytes` read 0 on
  the newer images. On rev 7 it read 2048 MB visible and 1024 MB hidden: the Memory Limiter's
  ceilings for a 4 GB device. The limiter is a separate Android 17 mechanism that kills a process
  that runs away (`REASON_MEMORY_LIMITER` from 37.2, `REASON_OTHER` with `MemoryLimiter:AnonSwap`
  before). A budget only reclaims. `ProcessExitDiagnostics` reports both forms of limiter kill as
  `process_exit_memory`.
- On the newer images a process held over budget gets callbacks again and again, which is what
  `OverBudgetReleaseGate` is for. Usage was held at the budget by reclaim, and no process was
  killed.
- After Home the 80 MB budget fired once (usage 116 MB) before the process was frozen. Reclaim
  then held the cached process at 62–77 MB. A WorkManager widget refresh, which peaks around
  120 MB unconstrained, ran capped at 80 MB and finished.
- Android 18 Beta 1 sent no `RUNNING_LOW` or `RUNNING_CRITICAL` with the soft limit, only
  `UI_HIDDEN` (20) and `BACKGROUND` (40). The Beta 1 post says later betas will.
- Once the callback has fired, a cached process is frozen, so no further callback runs there.
  The kernel reclaims against `memory.high` without the app.
- Background sweep, phone. Each run: the expanded 3D Printing board browsed, Home, a
  `BACKGROUND` trim, then `am memory-limiter manual -p` at the candidate for 15 s. Three
  interleaved runs. Before the limit the process sat at 79–116 MB `memory.current`.
  - 120 MB: no swap.
  - 100 MB: one run of three swapped.
  - 80 and 60 MB: every run swapped (10–60 MB), with 2,600–11,200 anonymous refaults.

  No run killed the process, and warm resume stayed at 1.03–1.10 s. The knee is between 80 and
  100 MB, so the guide's 10–20 % headroom gives about 100–115 MB rather than the declared 80. This
  sweep ran on rev 7 with `am memory-limiter manual`, which also sets `memory.max`. Repeat it
  against the manifest budget on an image that enforces it before changing the size.

### Calibration on Android 18 Beta 1 (phone)

This follows the [budgets guide](https://developer.android.com/topic/performance/memory/app-memory-budgets)'s
method on the `android-38.0-beta1` emulator (4 GB): one `benchmarkRelease` build per background
`maxMb`, three interleaved runs of each candidate, all in demo mode with no network. With the
background clause removed, the 128 MB perceptible clause applied in the background too, so the
baseline is 128 MB.

Return from Home: the 3D Printing board browsed, Home, 15 s under the budget, then a warm resume.
Figures are medians of three runs.

| Background `maxMb` | `memory.current` | Swap | Anon refaults | CPU vs baseline | Warm resume |
| --- | --- | --- | --- | --- | --- |
| 128 (baseline) | 122 MB | 0 | 84 | — | 52 ms |
| 120 | 111 MB | 5 MB | 103 | 0 % | 47 ms |
| 105 | 81 MB | 14 MB | 4,009 | +38 % | 50 ms |
| 90 | 77 MB | 19 MB | 7,017 | +88 % | 49 ms |
| 80 | 78 MB | 33 MB | 10,935 | +117 % | 51 ms |
| 70 | 69 MB | 45 MB | 4,020 | +83 % | 57 ms |

Widget refresh: the process killed, then `WidgetRefreshWorker` forced with `cmd jobscheduler run`
in a fresh process and measured for 15 s.

- **No widgets:** the job peaks at about 101 MB. Refaults start at 90 MB.
- **Three launcher widgets pinned** (garage door, camera, printer): a run that renders peaks at
  about 120 MB. At 105 MB a render costs about 2,500 refaults and 14 % more CPU; at 120 MB, about
  500.

Both flows have their knee near 120 MB. The guide's 10–20 % headroom gives 132–144 MB, so the
phone first declared 136 MB for perceptible and background; the real-server round below raised it. No candidate killed the process. Warm resume
stayed at 45–60 ms, so the cost of a tight budget showed only in refaults and CPU.

### Calibration against a real server (phone)

The same emulator, signed in over HTTPS to a local Home Assistant: the integration reference
dashboard plus HA's `demo:` cameras, behind Caddy with an internal CA that the emulator trusts as a
user CA. `adb reverse` serves it as `https://localhost:8443`. Three camera widgets were pinned. Each
candidate is the current code: `benchmarkRelease` with no budget, or with 136 MB. Three
interleaved runs each.

- **Return from Home** (every view browsed, camera cards included, then Home, 15 s, warm resume):
  the foreground peaks at 200–245 MB with live data, twice demo mode. On Home the app releases its
  caches: 85 MB resident with no budget, 62–69 MB at 136 MB, with no refaults in either case. Warm
  resume took 45–51 ms. The first run after install did read back about 20,000 pages at 136 MB.
- **`WidgetRoutineRefreshWorker`** (the process killed, the clock moved past the periodic due time,
  the job forced): it refreshes a token, loads the snapshot over the websocket, and renders the three
  widgets. That costs three `camera_proxy` frames, about 340 KB. With no budget the process peaks at
  **152–160 MB**. At 136 MB it is held at 130 MB: 72–569 `high` events and 2,300–31,000 anon
  refaults per run (median 3,476), and median CPU is 13 % above the unbudgeted runs.

So the network job, not the foreground return, sets the background need. Its 152–160 MB peak
plus the guide's 10–20 % headroom gives about 170–190 MB. Demo mode's 120 MB knee understated it:
demo has no websocket session or token refresh, and draws its camera frames locally.

At **176 MB**, the phone's budget now, three more runs from a build of a later `main`: the return
flow sat at 64–99 MB after Home with no anon refaults. The two job runs that rendered (three camera
frames each; the third found its periodic work not yet due) peaked at 167–170 MB. They had 8–34
`high` events, no anon refaults and 16–20 file refaults, and CPU matched the unbudgeted runs. That
peak is higher than the 152–160 MB measured on the earlier build, so the headroom over it is thin
(about 4 %), but reclaim at that size costs nothing measurable. If the job grows, cut its peak
(the snapshot and decoded frames held across all renders) rather than raise the budget again.

WorkManager declines a forced run of periodic work before its due time ("not doing any work and
rescheduling"), so the clock was moved forward with `cmd alarm set-time` (automatic time off)
before each forced run. On Android 17+, the app also needs `ACCESS_LOCAL_NETWORK` (the "nearby
devices" prompt) to reach a server on the local network.

To repeat this on an emulator, use a `benchmarkRelease` build (it merges `src/release`) and
`adb root`:

```sh
PID=$(adb shell pidof ee.schimke.harc)
CG=/sys/fs/cgroup$(adb shell "sed -n 's/^0:://p' /proc/$PID/cgroup")
adb shell "cat $CG/memory.current $CG/memory.high $CG/memory.events"   # per process
adb shell "cat ${CG%/pid_*}/memory.high"                               # per package (UID)
adb shell am memory-limiter manual -p $PID 100MB   # also sets memory.max: can kill
adb shell am memory-limiter manual -p $PID none
adb logcat -s MemoryLimiter MemoryBudgetWatcher
```

There is no shell getter for an app's budget. Read `MemoryBudgetManager.packageBudgetBytes` /
`processBudgetBytes` from inside the app.

### One process, not two

The budget belongs to the package: one UID cgroup `memory.high` covers every process the app
runs, so moving background work into its own process gives it no allowance of its own. It adds a
second runtime under the same 176 MB. We measured it anyway: a throwaway build of `main` put
WorkManager's services and the three widget receivers in `android:process=":bg"`. It ran against
the real server above with three camera widgets, three interleaved runs each. The UID cgroup's
`memory.current` was sampled every 0.25 s while the routine refresh was forced.

| Flow | One process | Split |
|---|---|---|
| Warm: browse, Home, 15 s, refresh forced while the UI is cached | UID max 79–95 MB, within 1 MB of before; no refaults | UID max 96–175 MB; 1,300–9,100 anon refaults every run; one run hit the budget (140 `high` events) |
| Cold: every process killed, refresh forced | UID max 125–128 MB | UID max 120–173 MB (`:bg` alone) |

A split saves nothing cold, because the background process is the whole app either way: a widget
render loads the same capture, Coil, OkHttp and session stack as the dashboard. Warm, it costs:
the refresh can't reuse the cached UI's classes and caches, and live widget redraws land in the
`:bg` process while the app is in use, so `:bg` peaked at 163–188 MB beside a 151–160 MB UI
process. Nothing in release outlives the UI long enough to want its own process
(`MonitoringService` is `experimental`-only), so the app stays in one process. A long-lived
service with a small footprint of its own would change that.

## Demo mode for the phone

The benchmarks launch `MainActivity` with `terrazzo.test.demo_mode=true`, which skips sign-in and
lands on the demo **Security** board, sections collapsed unless the launch also carries
`terrazzo.test.expand_sections=true`. The extras are honoured only where `BuildConfig.TEST_HOOKS`
is set: debug, and the `nonMinifiedRelease` / `benchmarkRelease` variants the baseline profile
plugin derives from `release`. Release and experimental builds ignore it.

In `benchmarkRelease`, demo mode runs over a Home Assistant of its own: `DemoHaServer`, a Ktor
server on `127.0.0.1` that serves the demo data over HA's WebSocket protocol. It handles token auth,
`get_states`, `state_changed` events, dashboards, registries, history and `call_service`, and serves
pictures encoded as HA sends them (camera frames as JPEG). The session keeps `demo://terrazzo` as
its identity and connects to the loopback address (`HaConfig.endpointUrl`). Pictures go through
Coil's network fetcher and disk cache, and the demo widget refresh reads a snapshot through the
server before it redraws. The binding (`DemoNetwork`) lives in `app/src/demoServer`, which only
`benchmarkRelease` compiles. Every other variant keeps demo mode in process, and R8 drops the server
from release.

In-process demo had understated background memory by about a third. Measured on the Android 18
Beta 1 emulator at 176 MB, with three camera widgets in demo mode, three interleaved runs each:

| Flow | Demo in process (`main`) | Demo over the loopback server | Real server (above) |
|---|---|---|---|
| Demo widget job, fresh process: peak | 124–125 MB | **150–152 MB** (1–3 `high` events, no anon refaults) | 152–170 MB |
| Security board browsed: foreground peak | 137–162 MB | 130–131 MB | 200–245 MB (every view) |
| After Home, 15 s | 100–114 MB | 80–88 MB | 64–99 MB |

The background job is now within a few MB of the real server's, so demo-mode calibrations of the
background budget can be trusted. The foreground still browses one board rather than every view,
so it stays lower than a full real-server browse.

The watch app has no demo of its own (the phone drives it over the data layer), so on an
unpaired emulator its journeys cover the top-level, Settings and dashboard-library screens only.
Seeding the watch's data layer would extend the profile to the card screens.

## Generating

For now the profiles come from emulators. `.github/workflows/baseline-profiles.yml` boots a
phone (API 36) and a Wear (API 33, `android-wear`) emulator, generates both profiles, runs the
benchmarks, prints a Perfetto breakdown of the scroll traces
(`scripts/analyze-benchmark-traces.py`: frame-timeline jank, where over-budget frames spent their
time, JIT activity) into the job log and summary, and uploads the profiles as `baseline-profiles-app` and
`baseline-profiles-wear`. It runs on PRs that touch the benchmark modules and on dispatch; commit
the artifacts' files over:

- `app/src/main/generated/baselineProfiles/` (merged into `main`, so `experimental` gets it too)
- `wear/src/release/generated/baselineProfiles/`

Locally, with an emulator running (API 33+):

```sh
./gradlew :app:generateBaselineProfile
./gradlew :wear:generateReleaseBaselineProfile
```

Or let Gradle manage the device (`pixel6Api35`, and `wearSmallRoundApi33` for Wear):

```sh
./gradlew :app:generateBaselineProfile -Pbenchmark.gmd=true
```

Normal builds never generate (`automaticGenerationDuringBuild = false`); they merge the
checked-in files.

## Benchmarking

```sh
./gradlew :app-benchmark:connectedBenchmarkReleaseAndroidTest
./gradlew :wear-benchmark:connectedBenchmarkReleaseAndroidTest
```

Macrobenchmark refuses emulators; pass
`-Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR` to run
on one anyway. Emulator numbers only catch large regressions; compare timings on a physical
device. Results (JSON and Perfetto traces) land in
`*-benchmark/build/outputs/connected_android_test_additional_output/`. Past device numbers are in
[scroll-benchmark-results.md](scroll-benchmark-results.md),
[startup-results.md](startup-results.md) and [wear-results.md](wear-results.md).
