# Continuous integration

Actions use immutable action revisions, read-only repository permissions by
default, bounded jobs, cancellation of obsolete development runs, and grouped
Dependabot action updates. Workflow syntax and shell snippets are checked with
checksum-pinned actionlint on native x86_64 and aarch64 runners. Dependency repair
jobs retain their existing narrowly scoped write access and trusted generators.

Tested development artifacts are for review, with source provenance and checksums;
diagnostics are retained even when tests fail. Reports and captures must use
fixtures, never account credentials, personal data or hardware identifiers.
Android debug APKs are uploaded on `main`, tags and manual runs for 2 days;
release-build APKs are retained for 1 day, verification reports for 14 days, and
UI journey reports and screenshots for 7 days. Temporary inter-job artifacts
use 1-day retention. Distributable builds belong in GitHub Releases.
Where a release workflow is configured, it attests verified files and prepares
drafts for manual publication. Native Flatpak release packaging requires both targets. CI signing establishes
build provenance; it does not replace release signing or human acceptance.

The Android build retains its phone and Wear verification. Existing phone keyboard journeys and a separate Wear inbox refresh journey preserve JUnit, logcat and fixture diagnostics. Native x86_64 and aarch64 runners validate workflow tooling; emulator journeys use supported x86_64 hardware acceleration.

Workflow syntax and shell snippets are checked locally before publication. Hosted
execution provides the architecture and installed-artifact evidence; generated
captures still require human visual review. No release or tag is created by this
maintenance change.
