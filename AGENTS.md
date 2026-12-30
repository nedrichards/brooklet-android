# Android app development guidance

These instructions apply to this repository. Keep changes focused, follow the
existing module boundaries and UI patterns, and preserve the app's privacy and
offline-first behavior.

## Project structure

- `app` contains the phone application and its Compose UI.
- `app-wear` contains the Wear OS application and its Compose UI.
- `core-*` modules hold shared model, network, database, sync, design-system,
  and test code. Put behavior in the narrowest appropriate module and avoid
  introducing app-specific dependencies into shared modules.
- Follow the existing Kotlin, Jetpack Compose, Room, WorkManager, and
  dependency-injection patterns. Check nearby code before adding a new
  abstraction or dependency.

## Product and data boundaries

- Keep Room as the UI source of truth. Local actions must remain durable while
  offline, and synchronization must reconcile server state without discarding
  pending user actions.
- Do not add analytics, advertising, telemetry, remote configuration, or a
  Brooklet-operated backend.
- Keep credentials and signing material out of source control, generated
  artifacts, logs, screenshots, and test fixtures. Use synthetic fixtures for
  CI and instrumentation evidence.
- Preserve independent phone and Wear behavior, including Wear offline access,
  action delivery, and deletion boundaries.
- Make UI behavior accessible to TalkBack and usable across supported screen
  sizes, input methods, and device shapes. Keep UI state observable and avoid
  blocking the main thread.

## Android implementation and verification

- Use the repository Gradle wrapper and the configured JDK 25 toolchain. Do not
  change the Android Gradle Plugin, Kotlin, SDK, or dependency versions without
  checking compatibility across all affected modules and CI.
- Add or update focused unit, integration, or Compose tests for behavioral and
  security changes. Use deterministic fixtures and bounded state waits; avoid
  fixed sleeps when the expected UI or database state can be observed.
- Run the narrowest relevant checks while iterating. Before describing a change
  as verified, run the repository's full Android check command when practical:

  ```sh
  ./gradlew --no-daemon :core-model:test :core-network:test :core-sync:test \
    :app-phone:testDebugUnitTest :app-wear:testDebugUnitTest lintDebug lintRelease \
    :app-phone:assembleDebug :app-wear:assembleDebug \
    :app-phone:assembleRelease :app-wear:assembleRelease
  ```

- Emulator results do not establish physical-device behavior, battery use,
  direct Wi-Fi or LTE sync, or Bluetooth-independent delivery. State which
  device and runtime evidence was actually collected.
- Preserve existing security scanning, dependency submission and review,
  dependency caching, test coverage, workflow permissions, and action pinning
  when editing CI.

## Signing and distribution

- Keep production signing material outside the repository and out of ordinary
  pull-request workflows. Never describe a debug-signed or unsigned APK as a
  production release.
- Follow `docs/release.md` for release verification and signing. Verify phone
  and Wear versioning, signatures, checksums, and required device behavior
  before distribution.
- GitHub Releases are the home for distributable builds. Workflow artifacts
  are temporary review or test outputs and must follow the retention policy
  below.

## CI artifact storage policy

- All uploaded artifacts must have an explicit retention-days setting where supported.
- Temporary inter-job artifacts: 1 day.
- Android debug APKs: 2 days; upload on main, tags and manual runs, or when required by downstream tests.
- Development Flatpak bundles: 3 days.
- Release-build APKs: 1 day, unless required for distribution or downstream jobs.
- Test, lint and verification reports: 14 days.
- UI journey reports and screenshots: 7 days.
- Distributable builds belong in GitHub Releases.
- Preserve security scanning, dependency submission, dependency caching and test coverage.
- Before changing artifact upload conditions, verify all downstream download-artifact consumers.
- Do not increase artifact retention without a documented reason.
