<img src="docs/icon.svg" alt="" width="96" align="right">

# ShelfBox for Audiobookshelf

An unofficial, Android Auto first client for [Audiobookshelf](https://www.audiobookshelf.org/), the self-hosted audiobook and podcast server.

I mostly use Audiobookshelf in the car, and needed some features there which the
[official app](https://github.com/advplyr/audiobookshelf-app) did not provide, such as
reliable playback and progress, continuing with the next episode on its own, and reaching a server behind Cloudflare Access. I first opened pull requests there
([#2054](https://github.com/advplyr/audiobookshelf-app/pull/2054), [#2055](https://github.com/advplyr/audiobookshelf-app/pull/2055), [#2056](https://github.com/advplyr/audiobookshelf-app/pull/2056)), but they haven't been reviewed so far, so I started ShelfBox.
It is ~~built~~ *vibecoded* from scratch, not a fork.

> [!NOTE]
> ShelfBox started out for the car, but by now works well as a player on the phone too. Its focus is on listening, not on
> managing the library, for which I use the web interface. It has my opinionated behavior built in and is not affiliated with
> the Audiobookshelf project.

<p>
  <img src="docs/screenshots/car-player.png" alt="Player on the car display with the current chapter and buttons for chapters, speed, sleep timer and bookmarks" width="63%">
  <img src="docs/screenshots/phone-continue.png" alt="Started titles with their remaining time on the phone" width="16%">
  <img src="docs/screenshots/phone-player.png" alt="Player on the phone" width="16%">
</p>

<p>
  <img src="docs/screenshots/tv-library.png" alt="Covers of recently added books on the TV" width="49%">
  <img src="docs/screenshots/tv-player.png" alt="Player on the TV" width="49%">
</p>

<p>
  <img src="docs/screenshots/watch-player.png" alt="Player on the watch" width="24%">
  <img src="docs/screenshots/watch-continue.png" alt="Started titles on the watch" width="24%">
</p>

<sub>Public domain recordings from [LibriVox](https://librivox.org/), except for the made-up "Night Train to the Moon".</sub>

## Features the official app doesn't have

**In the car**
- One tab with the unfinished episodes of all podcasts
- Continues with the next unfinished episode of any podcast when one ends
- Buttons for chapters, sleep timer and bookmarks
- Shows the current chapter, and the remaining time of started titles
- Lists update while they are open

**On the phone**
- Keeps the newest episodes downloaded and removes them after they were played, within a storage limit
- Built-in support for servers behind Cloudflare Access, with a service token

**On the TV**
- An app of its own for Android TV and Google TV, made for the remote control
- Browse, play, sleep timer, speed and bookmarks. It only streams
- Log in from the phone through a QR code, with a password or OpenID, or type the password on the TV

**On the watch**
- An app of its own for Wear OS, which plays on headphones connected to the watch and doesn't need the phone
- Downloads for offline listening, over Wi-Fi, and syncs the progress later
- Chapters, sleep timer, speed and bookmarks, with the volume on the crown
- Log in from the phone with a password or OpenID, or type the password on the watch

See the [full comparison](docs/comparison.md).

## Also included

- Browse, play and download audiobooks and podcasts, in English and German
- Plays downloads offline and syncs the progress later
- Next / previous on the steering wheel skip seconds instead of jumping to another title
- Adjustable playback speed, also in the car
- Casts to Chromecast and other Cast devices
- Log in with a password or OpenID, for example through [authentik](https://goauthentik.io/)

## Getting started

You need Android 8.0 or newer and an Audiobookshelf server. Get ShelfBox on [Google Play](https://play.google.com/store/apps/details?id=com.tobiasschuerg.shelfbox),
or download the APK from the [latest release](https://github.com/tobiasschuerg/shelfbox/releases/latest) and open it on the phone.

To build the app yourself, you need JDK 17 or newer and the Android SDK. This installs it on a connected phone:

```
./gradlew :app:installDebug
```

The TV app is `:tv:installDebug`, on a TV or an emulator connected with `adb`. The watch app is `:wear:installDebug`, for Wear OS 3
or newer. To log in on the watch from the phone, open *Settings* → *Watch* there. Both apps have to come from the same build, Play
services only connects apps with the same signature. To log in on the TV from the phone, choose *Log in with the phone* there and
photograph the QR code in *Settings* → *TV*, with both in the same network. The TV can use the local address of the server there.

**Android Auto** hides apps that weren't installed from the Play Store. To show ShelfBox:

1. On the phone, open the Android Auto settings and tap *Version* ten times to enable developer mode.
2. In the overflow menu, open *Developer settings* and enable *Unknown sources*.

**OpenID** needs `shelfbox://oauth` in the *Allowed Mobile Redirect URIs* of the server's OpenID settings.

**Cloudflare Access** needs a service token that a policy of the Access application allows. The app asks for it when Access
blocks the login. Cast devices load the files themselves and can't send the token, so casting needs a server address they can reach
without it.

## Development

```
:core:api   REST client for the server, token refresh (OkHttp, kotlinx.serialization)
:core:data  Accounts, settings, response cache (Room), progress queue (WorkManager)
:playback   Media3 MediaLibraryService: browse tree, player, chapters, sync, downloads, Cast, covers
:common     Shared by the phone, TV and watch app: login, connection to the service, colors, texts
:app        Phone UI (Compose), talks to the service through a MediaBrowser like Android Auto does
:tv         TV UI (Compose for TV), without Cast and downloads
:wear       Watch UI (Compose for Wear OS), takes its login from the phone, turns on Wi-Fi for downloads
```

- `SessionMediaSourceFactory` builds one `ConcatenatingMediaSource2` per title, so all positions are book time.
- `ShelfPlayer` maps next / previous of media buttons to skipping seconds, jumps between chapters and applies smart rewind.
- `CoverProvider` serves covers as `content://` uris, which Android Auto requires, and caches them for offline.
- Downloads go into the same cache that streaming reads from, so both share one code path.

Run the tests and lint with `./gradlew test lintDebug`.

To try the app without a car, use the [Desktop Head Unit](https://developer.android.com/training/cars/testing/dhu): choose
*Start head unit server* in the overflow menu of the Android Auto settings, then run on the computer:

```
adb forward tcp:5277 tcp:5277
$ANDROID_HOME/extras/google/auto/desktop-head-unit
```

## License

[GPL-3.0](LICENSE)
