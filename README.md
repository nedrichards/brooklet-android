# Brooklet

Read your RSS and Atom feeds on Android and Wear OS. Brooklet syncs with
[Miniflux](https://miniflux.app/) so you can catch up on the train, even when
your server is out of reach.

![The inbox, a list of unread articles](docs/inbox-screenshot.png "Application screenshot")

## Get started

Connect to a Miniflux server running **2.3.2 or later over HTTPS**. Open the
Inbox for unread articles or search the [Library](docs/library-screenshot.png)
for a story you remember. Search works offline on articles stored on the device.
[Article images](docs/article-screenshot.png) need a connection on the phone.
The watch shows text only.

If you use Karakeep, connect it over HTTPS to bookmark articles.
On Miniflux 2.3.6 or later, **Manage public link** lets you share the server’s
copy of an article and revoke the link later.

## Read on your watch

Open Brooklet on the watch and confirm setup under **Settings → Set up a watch**
on the phone in release builds. The watch then syncs directly with Miniflux.

## Get a build

Brooklet isn’t on Google Play. See the [build instructions](docs/guide.md#build)
for the phone and watch apps or [GitHub Actions](docs/guide.md#ci-apks) for
temporary debug builds. The [guide](docs/guide.md) also covers keyboard shortcuts,
offline storage and the watch reader.

Brooklet is primarily maintained for its author's own use. It is free software:
fork it, adapt it, and maintain your own version if it is useful to you. There
is no promise of user support, compatibility, feature work, or response times.
Please read [SECURITY.md](SECURITY.md) before reporting a vulnerability, and
[CONTRIBUTING.md](CONTRIBUTING.md) before opening a non-security issue or pull
request.

Brooklet is licensed under the GNU General Public License, version 3 or later;
see [COPYING](COPYING). The privacy policy is in [PRIVACY.md](PRIVACY.md), and
the release checklist for the Google Play Data Safety form is in
[docs/PLAY_DATA_SAFETY.md](docs/PLAY_DATA_SAFETY.md).

See [performance testing](docs/PERFORMANCE_TESTING.md) for optimised local builds.
