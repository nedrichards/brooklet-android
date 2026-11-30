# Brooklet

Brooklet is an opinionated app for reading RSS and Atom feeds using the Miniflux server. It works with Android and it syncs and stores your articles offline if you're not always connected to your server. There's also an extra integration into Karakeep for bookmarking.

![The inbox, a list of unread articles](docs/inbox-screenshot.png "Application screenshot")

Brooklet is primarily maintained for its author's own use. It is free software:
fork it, adapt it, and maintain your own version if it is useful to you. There
is no promise of user support, compatibility, feature work, or response times.
Please read [SECURITY.md](SECURITY.md) before reporting a vulnerability, and
[CONTRIBUTING.md](CONTRIBUTING.md) before opening a non-security issue or pull
request.

![Library, to find and browse all articles](docs/library-screenshot.png "Application screenshot")

Brooklet is licensed under the GNU General Public License, version 3 or later;
see [COPYING](COPYING). The privacy policy is in [PRIVACY.md](PRIVACY.md), and
the release checklist for the Google Play Data Safety form is in
[docs/PLAY_DATA_SAFETY.md](docs/PLAY_DATA_SAFETY.md).
See [PERFORMANCE_TESTING.md](PERFORMANCE_TESTING.md) for the local optimized
release deployment path. This is not currently released on the play store and may not be.

![Reading an article](docs/article-screenshot.png "Application screenshot")

## Miniflux compatibility

Brooklet requires Miniflux 2.3.2 or newer. With Miniflux 2.3.6 or newer, the
Android reader’s article menu also offers **Manage public link** to share the
server’s copy of an article or revoke a previously created link. **Share URL**
shares the original article URL on all supported versions.

## Security and privacy model

Brooklet requires HTTPS for configured Miniflux and Karakeep services. Their
credentials are encrypted by Android Keystore; cached article text and metadata
remain in the app's local database for offline use. Credential-bearing API
requests do not follow redirects. Article images are transient, HTTPS-only,
redirect-free, and cannot resolve to local/private network addresses.

See [PRIVACY.md](PRIVACY.md) for the full data-handling description. This model
does not protect data from someone who can unlock or compromise the device, or
from a Miniflux/Karakeep server or article site chosen by the user.

## Keyboard and mouse

The phone/tablet app supports headline selection with Up/Down or J/K, Enter to
open, R for read/unread, and U for Undo. Mouse clicks select, double-click opens,
and right-click shows article actions. Touch tap/swipe behavior is retained.
Press F1 or use the workspace menu for shortcut help; see
[the complete keyboard and mouse guide](docs/KEYBOARD_AND_MOUSE.md).

## Build

You can build the app using Android Studio or any other Android dev tools. The
phone application is the `app-phone` Gradle module and the independently
packaged Wear OS application is `app-wear`.

```sh
JAVA_HOME=/path/to/jdk-17 \
GRADLE_USER_HOME="$PWD/.gradle-local" \
./gradlew :core-model:test :app-phone:assembleDebug :app-wear:assembleDebug
```

Set `JAVA_HOME` to a local JDK 17 installation; the path above is only an
example. Never commit `local.properties`, signing keys, emulator captures,
logs, or generated `build/` output. These are ignored by the repository and
may contain machine-specific paths or private test data.

Both applications compile and target API 37.1. The phone minimum is API 28;
the watch minimum is API 33 (Wear OS 4). Article images remain network-only on
the phone and are omitted entirely from the watch reader.

The phone and Wear launcher icons share editable SVG masters and a generator.
See [the launcher icon source and generation notes](docs/ANDROID_LAUNCHER_ICONS.md)
for adaptive, themed, development, and store artwork.

## Local article search

Search in Inbox, Saved, or Library includes titles, feed names, authors, and
article text retained on this device. It works offline and treats the query as
a literal phrase or substring, including punctuation. Library searches the whole
local cache; unread/read, Saved, and feed filters narrow the results.

Existing articles are prepared locally after an upgrade. Search cannot find
content omitted by a partial feed or removed by the storage policy, and it does
not fetch original pages.

## Article rendering

The phone reader preserves headings, links, emphasis, superscript/subscript,
strikethrough, code blocks, captions, nested lists and quotation paragraphs.
Tables retain headers, empty cells, links and merged cells in a horizontally
scrollable grid. Embedded audio, video and frames provide external links rather
than loading players inside the article. Source colours and active content are
removed. The structural HTML parser runs in the background; opening a cached
phone article uses the retained original HTML.

Wear uses the same parser with a text-first presentation: list nesting and
numbering remain, tables become text rows, and media links open on the phone.
Rich HTML and table layout metadata are omitted from stored watch bodies.
Existing normalized watch bodies gain parser improvements when fetched again.

## Pixel Watch reader

`app-wear` is a compact offline reader designed around the 41 mm Pixel Watch 2
profile. In release builds, initial setup starts automatically on the watch and
is confirmed from the Set up a watch section in phone Settings.
After that one-time credential transfer, the watch syncs directly with the
configured Miniflux HTTPS server; the phone does not relay article caches or
reading actions.

In the watch Inbox, turn the crown back past the top until “Ready to refresh”.
Refresh starts when the crown stops; turning forward before then cancels it.
A flowing ripple accompanies an explicit refresh. The Inbox holds its position
through queued and running work, then shows the completed result with one
settling movement. Further down, a new-articles button returns you to the latest
without interrupting your current position.
Offline background checks stay quiet. System Reduce motion disables the ripple
and arrival movement, and Sync & settings remains available without using the
crown gesture.

When both `brooklet.devMinifluxUrl` and `brooklet.devMinifluxToken` are present
in the ignored `local.properties`, the debug Wear build embeds those same local
development values and provisions itself directly. No phone interaction is
required for that debug-only path. Release builds always receive empty
development fields and never package these credentials.

The watch keeps at most 100 ordinary unread entries, 10 recently opened read
entries for 24 hours, and 25 MiB of normalized text bodies. Images are omitted,
useful alt text is retained, and individual bodies are capped at 256 KiB on a
block boundary. Pending read, star, and Miniflux-Karakeep actions are protected
from cache eviction. Search, notifications, complications, feed administration,
and direct Karakeep credentials are intentionally not part of the first Wear
release.

For local performance testing, an optimized release APK can be signed with the debug certificate by adding this ignored setting to `local.properties`:

```properties
brooklet.debugSignRelease=true
```

Build the matching pair with
`./gradlew :app-phone:assembleRelease :app-wear:assembleRelease`. These artifacts
are for local testing only and must not be uploaded to Play.

To run all the development checks Use JDK 17 and a repository-local Gradle cache:

```sh
JAVA_HOME=/path/to/jdk-17 \
GRADLE_USER_HOME="$PWD/.gradle-local" \
./gradlew :core-model:test :core-network:test :core-sync:test \
  :app-phone:testDebugUnitTest :app-wear:testDebugUnitTest lintDebug \
  :app-phone:assembleDebug :app-wear:assembleDebug
```

For the release rehearsal, follow [docs/release.md](docs/release.md). Do not commit generated artifacts, local configuration, signing keys, captures, or logs.

### CI APKs

The Android checks workflow builds every pull request and every commit pushed
to `main`. After all checks pass, its run summary contains a 14-day
`brooklet-debug-<commit>` artifact with an installable, debug-signed APK. The
workflow can also be run manually for any branch from GitHub's Actions tab.
GitHub does not run workflows for arbitrary commits that have not been pushed.

Treat CI APKs as short-lived test builds: they use the debug application ID and
debug signing certificate, are not optimized release binaries, and must not be
published to an app store. A contributor from a fork cannot obtain repository
secrets through this pull-request workflow.

For hosted checks and artifacts, see [continuous integration](docs/CI.md).
