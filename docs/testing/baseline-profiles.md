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
waits for ART's background collection: `CardMemory` (in `rc-converter`, installed by both
`Application`s) drops every rebuildable card cache at that level, so `Last` there should sit
well below the browse's. While the UI is only hidden the document cache keeps its 32 most recent
documents; Coil trims its own memory cache. Whether 32 is enough is measured in the field: on
phone builds with the Firebase backend each document-cache trim logs a `card_cache_trim`
Analytics event (`level`, `size_before`, `kept`, `keep_limit`, and for the trim before it
`prev_level`, `prev_dropped` and `prev_rerequested`: how many of the documents it dropped were
asked for again before this trim, each a re-encode). A high `prev_rerequested` after a
`UI_HIDDEN` (20) trim means the app should keep more. The watch has no Analytics.

## Memory budgets (Android 17 QPR2)

Release builds of both apps declare `<memory-budget>` clauses in `src/release/AndroidManifest.xml`
(phone 128 MB perceptible / 80 MB background, watch 64 / 48 MB; foreground unconstrained), read
from Android 17 QPR2 (API 37.2) on. `CardMemory.install` registers a `MemoryBudgetManager`
over-budget listener for both the **package** budget and the **process** budget. Manifest clauses
land on the package budget; a runtime `setProcessBudgetBytes` or `am memory-limiter manual -p`
lands on the process budget. Each callback runs a `RUNNING_CRITICAL` trim and the host's
`release`, at most once every 30 s (`OverBudgetReleaseGate`). Every callback is still reported.
On the phone with the Firebase backend, each reported window logs `memory_over_budget`: `scope`
(`package` or `process`), `count`, `usage_mb`, `peak_usage_mb`, `budget_mb`, `window_s`. The first
breach in a burst reports straight away; later ones back off exponentially (1 min doubling to
30 min, reset after 10 quiet minutes). `budget_mb` is the limit the callback receives. On the
37.2 emulator that is the limit after the memory limiter raised it in response: a 100 MB budget
crossed reports 200.

What a 37.2 emulator (`system-images;android-37.2;google_apis_ps16k;x86_64` rev 7) showed,
December 2026 ([#1936](https://github.com/yschimke/homeassistant-remotecompose/issues/1936)):

- `PackageManager.getMemoryBudgets` returns the declared clauses. A clause with no `state`
  (foreground) is enforced: it becomes the UID cgroup's `memory.high` and
  `getPackageBudgetBytes`. The `perceptible` and `background` clauses were **not** enforced, in a
  cached process or in one cold-started by a WorkManager job (`getPackageBudgetBytes` read 0 and
  the UID cgroup `memory.high` read `max`). So on this image the declared budgets never fire.
  The [budgets guide](https://developer.android.com/topic/performance/memory/app-memory-budgets)
  says otherwise. A clause with no `state` cascades to `perceptible` and `background`, and a
  cached process keeps its `background` budget. The build met the guide's prerequisites: a
  non-debuggable, minified build with `minorApiLevel = 2`. Treat it as an image issue until a
  newer 37.2 image says otherwise.
- `getProcessBudgetBytes` read 2048 MB visible and 1024 MB hidden. Those are the Memory Limiter's
  ceilings, which the guide gives as 2 GB and 1 GB on a 4 GB device (the AVD had 4 GB). The
  limiter is a separate Android 17 mechanism: it kills a process that runs away
  (`REASON_MEMORY_LIMITER` from 37.2, `REASON_OTHER` with `MemoryLimiter:AnonSwap` before), where
  a budget only reclaims. `ProcessExitDiagnostics` reports both forms as `process_exit_memory`.
- After a breach the limiter raises the limit by 100 MB on its own (`MemoryLimiter:
  onLimitExceeded … limit=100MB` in logcat, then `memory.high` = 200 MB). Sustained pressure
  doesn't produce a callback every second; the next one comes only when usage crosses the
  raised limit.
- A cached process is frozen, so no callback runs there. The kernel reclaims against
  `memory.high` without the app.
- Background sweep, phone. Each run: the expanded 3D Printing board browsed, Home, a
  `BACKGROUND` trim, then `am memory-limiter manual -p` at the candidate for 15 s. Three
  interleaved runs. Before the limit the process sat at 79–116 MB `memory.current`.
  - 120 MB: no swap.
  - 100 MB: one run of three swapped.
  - 80 and 60 MB: every run swapped (10–60 MB), with 2,600–11,200 anonymous refaults.

  No run killed the process, and warm resume stayed at 1.03–1.10 s. The knee is between 80 and
  100 MB, so the guide's 10–20 % headroom gives about 100–115 MB rather than the declared 80. Leave
  the size alone until a `background` clause is actually enforced and the sweep can run against
  it.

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

## Demo mode for the phone

The benchmarks launch `MainActivity` with `terrazzo.test.demo_mode=true`, which skips sign-in and
lands on the demo **Security** board, sections collapsed unless the launch also carries
`terrazzo.test.expand_sections=true`. The extras are honoured only where `BuildConfig.TEST_HOOKS`
is set: debug, and the `nonMinifiedRelease` / `benchmarkRelease` variants the baseline profile
plugin derives from `release`. Release and experimental builds ignore it.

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
