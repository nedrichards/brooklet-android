# Android maintenance

Weekly Dependabot pull requests report obsolete Gradle dependencies and GitHub Actions. Kotlin/KSP and AndroidX updates are grouped for coherent review; upgrades still require passing checks. A dedicated main-branch workflow submits resolved dependencies to GitHub for vulnerability alerts. Dependency review blocks high-severity runtime vulnerabilities. CodeQL checks Kotlin weekly and on changes.

Run the same verification locally with the project wrapper:

```sh
./gradlew --no-daemon :core-model:test :core-network:test :core-sync:test :app-phone:testDebugUnitTest :app-wear:testDebugUnitTest lintDebug lintRelease :app-phone:assembleDebug :app-wear:assembleDebug :app-phone:assembleRelease :app-wear:assembleRelease
```

Pull requests retain test/lint reports for 14 days. Main pushes, `v*` tags and manual runs also upload installable debug APKs for 2 days; tagged runs need them for the draft development release. Release-build APKs are retained for 1 day because they exercise the release configuration and shrinking but are not production distribution artifacts. UI journey reports and fixture captures are retained for 7 days. Distributable builds belong in GitHub Releases.

Pushing a `v*` tag runs verification and creates a **draft development release** with explicitly labelled debug APKs and SHA-256 checksums. CI uses a disposable debug key, so installing over another build may require uninstalling it first. Review the draft before publishing. Production releases require the existing app-specific version code/name and production keystore procedure; never publish debug APKs as production-signed builds. No keystore or service credentials are needed by these workflows.

Reports upload even when verification fails. Brooklet emulator journeys remain advisory with retained reports; deterministic verification blocks failures.

The held-key journey dispatches Android key events directly to the focused Compose view. It checks that holding R marks just one article read, even after selection moves to the next row. It runs in the standard phone suite.

GitHub dependency review and CodeQL run on public repositories. Private repositories require GitHub Code Security; after enabling it, set repository variable `GH_CODE_SECURITY_ENABLED=true`. Otherwise CI explicitly reports the unavailable checks while Dependabot version updates, vulnerability alerts, dependency submission, tests and lint remain active.
