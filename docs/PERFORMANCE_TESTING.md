# Performance testing

Brooklet's optimized release APK is intentionally non-debuggable. For local
testing only, `local.properties` may opt the release build into the Android
debug signing key:

```properties
brooklet.debugSignRelease=true
```

Build and install it directly with the Android SDK tools:

```sh
./gradlew :app-phone:assembleRelease :app-wear:assembleRelease
adb install -r app/build/outputs/apk/release/app-phone-release.apk
adb shell cmd package compile -m speed-profile -f com.nedrichards.brooklet
```

Install `app-wear/build/outputs/apk/release/app-wear-release.apk` on the watch.
The optimized release pair deliberately contains no development credentials,
so first-time watch setup is approved from the phone. For credential-injected,
phone-free local setup use matching debug builds instead.

The final command asks ART to compile the packaged profile immediately. Without
it, a newly installed release can correctly report `status=verify` until the
device's background dex optimiser runs. Android Studio may report
`INSTALL_BASELINE_PROFILE_FAILED` if it checks that status before background
compilation has happened; this does not mean that APK installation failed.

Use the debug variant for ordinary Run/Debug sessions. Do not upload a
debug-signed APK or this local `local.properties` setting to Google Play.

## Baseline Profile and Macrobenchmark

The `baseline-profile` module contains Brooklet-specific startup, inbox-scroll,
reader-open, swipe-and-undo, and image-heavy-reader journeys. Use a spare or
snapshotted API 33+ device: these tasks install the production application ID
and can replace an existing Brooklet installation if its signing key matches.

Generate and copy the profile into the release source set with:

```sh
ANDROID_SERIAL=<device-serial> ./gradlew :app-phone:generateReleaseBaselineProfile
```

Run the cold-start comparison and interaction frame benchmarks with:

```sh
ANDROID_SERIAL=<device-serial> ./gradlew \
  :baseline-profile:connectedBenchmarkReleaseAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.nedrichards.brooklet.baselineprofile.StartupBenchmark
```

On a clean device only the startup journey is meaningful. Configure the
benchmark device with a Miniflux account and cached entries before generating
the full profile; the image journey also needs at least one cached read article
containing an image. Keep generated profiles in source control only after
comparing `CompilationMode.None` with the Baseline Profile result on physical
hardware.

## Library scale and interaction regressions

The phone Library targets 10,000–20,000 cached articles. Its root uses database
counts, and selecting a feed or read scope loads only matching body-free
summaries through existing indexes. All-article browsing retains ordinary summary lists at this scale. Local content
search uses SQLite `instr` on normalised text for literal substring matches,
applies scope/filters before a
501-row query limit, and displays up to 500 body-free summaries. Reader
next/previous and keyboard navigation keep the displayed result order. Search
text is prepared in resumable batches after a schema upgrade; status-only sync
updates reuse the derived body. There is no inverted full text index.

`ArticleSearchDaoTest` includes a 20,000-article body fixture and logs cold/warm
query timings under the `ArticleSearch` log tag. Run it alongside the migration
tests before changing search storage or query semantics. Emulator timings are
regression signals; physical-phone search latency requires device measurements.

Run the database regression, including a 20,000-article fixture, with:

```sh
./gradlew :core-database:connectedDebugAndroidTest
```

Reader position tests cover settled-scroll checkpoints, immediate saves when
the app stops, and switching articles without applying a previous article's
position. WorkManager tests cover a fixed two-second action window, coalescing
pending delivery, and preserving existing refresh work on foreground entry.
These are correctness checks; use the release frame benchmarks above to
measure reader opening and swipe/Undo. Emulator timing is a regression signal,
not evidence of physical-device battery or frame improvements.

## Inbox list CPU workload

Use a disposable phone emulator with the debug app and test APK installed.
The opt-in workload creates synthetic summaries in memory. It needs no account.
Run it separately from other instrumentation and builds on the device.

```sh
adb -s "$PHONE" shell am instrument -w -e listWorkload true \
  -e class com.nedrichards.brooklet.ArticleListWorkloadTest \
  com.nedrichards.brooklet.dev.test/androidx.test.runner.AndroidJUnitRunner
adb -s "$PHONE" logcat -d -s BrookletList:I
```

Each sample removes one leading article. The workload discards five warmups,
then takes 100 samples for lists starting at 150, 1,000 and 5,000 articles
and 20 samples at 20,000. It reports p50/p95 thread CPU microseconds for
preparing dates and indexes, rebuilding the ID set for arrival detection,
and reusing the existing ordered index. Both detection paths see the same
lists and alternate which runs first. Compare multiple runs on the same
runtime. These timings exclude Room, rendering, scheduling and network work.

## Wear Baseline Profile

Use an unlocked English-language API 33+ Wear emulator on the default ADB
server. On the API 37 Wear image use four cores (`-cores 4`) so the compiler
can use CPUs 2 and 3. The profile producer
uses `com.nedrichards.brooklet.profile`, a separate app with synthetic stories.
It needs no phone or account. The synthetic activity is available only in
the non-minified profile generation variant.

```sh
ANDROID_SERIAL=<wear-emulator> ./gradlew :app-wear:generateReleaseBaselineProfile
grep -q 'MainActivity' app-wear/src/release/generated/baselineProfiles/startup-prof.txt
grep -q 'ReaderScreen' app-wear/src/release/generated/baselineProfiles/baseline-prof.txt
```

Confirm both generator tests ran. Gradle can finish successfully with no
rules if its test output collector cannot reach the emulator.
Review the generated rules in `app-wear/src/release/generated/baselineProfiles/`
after changing navigation, the inbox or the reader. The launcher exercise
covers cold startup. The second exercise swipes an article, undoes the
mark-read action, opens the cached reader, scrolls, returns and requests sync.
It exercises local UI and scheduling only. The normal release build consumes
the checked-in rules without a connected watch.

### Interpreting the first tap

On a Pixel Watch 2 the first tap on a card produced a 280 ms render-thread
shader compile. Perfetto showed a Skia `CircleOp` cache miss on the draw
submitted before the first reader layout. The trace cannot identify which
component drew the circle. Check driver compile and link slices separately
from Compose layout and recomposition. ART profiles target managed code and
cannot precompile GPU shaders.

## Synthetic watch checks

Use a disposable debug install with no account. The reading journey leaves
its fixture and pending actions on that install for inspection. Keep the
production package and any configured development install separate.

```sh
./gradlew -Pbrooklet.devMinifluxUrl= -Pbrooklet.devMinifluxToken= \
  :app-wear:assembleDebug :app-wear:assembleDebugAndroidTest
adb -s "$WATCH" install app-wear/build/outputs/apk/debug/app-wear-debug.apk
adb -s "$WATCH" install app-wear/build/outputs/apk/androidTest/debug/app-wear-debug-androidTest.apk
adb -s "$WATCH" shell am instrument -w -e offlineJourney true \
  -e class com.nedrichards.brooklet.wear.OfflineReadingJourneyTest \
  com.nedrichards.brooklet.dev.test/androidx.test.runner.AndroidJUnitRunner
```

The journey opens ten short articles, queues two saves and one integration
send through the repository, then reopens the last article from Recently read.
It also checks that inspecting a failed Keep unread action preserves it.
The test keeps the display awake while the reading screen is active.
Use `OfflineWorkloadTest` instead for a screen-independent, in-memory Room
check of ten reads and a repeated 100-article page. CPU time includes test
overhead. Neither test measures live synchronization or battery life.
