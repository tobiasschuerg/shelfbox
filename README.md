# ShelfBox

An Android Auto first client for [Audiobookshelf](https://www.audiobookshelf.org/) ([GitHub](https://github.com/advplyr/audiobookshelf)) servers.
Unofficial and not affiliated with the Audiobookshelf project.

I was missing some features in Android Auto, such as proper playback, storing progress and automatically playing the
next episode. I created a few pull requests for the [official app](https://github.com/advplyr/audiobookshelf-app), but its priorities are currently
elsewhere, so ShelfBox covers them in the meantime. It is ~~built~~ vibecoded from scratch, not a fork of the official app.

> [!NOTE]
> ShelfBox is a companion for listening in the car, not a replacement for the official app. It has my opinionated behavior built in.

## Compared to the [official app](https://github.com/advplyr/audiobookshelf-app)

|                                                            | ShelfBox                                                     | Official app                                                  | Upstream                                                                                                                                                                                                                                                                                                                                               |
| ---------------------------------------------------------- | ------------------------------------------------------------ | ------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Platform                                                   | Android, native Kotlin with Media3 and Jetpack Compose       | Android and iOS, Capacitor (Vue) with a native Android player |                                                                                                                                                                                                                                                                                                                                                        |
| Server behind Cloudflare Access (service token)            | ✅                                                            | ❌                                                             | [#254](https://github.com/advplyr/audiobookshelf-app/issues/254), [PR #1768](https://github.com/advplyr/audiobookshelf-app/pull/1768)                                                                                                                                                                                                                    |
| **Android Auto**                                           |                                                              |                                                               |                                                                                                                                                                                                                                                                                                                                                        |
| Unfinished episodes of all podcasts in one tab             | ✅                                                            | ❌                                                             | [#679](https://github.com/advplyr/audiobookshelf-app/issues/679), ⭐ [PR #2055](https://github.com/advplyr/audiobookshelf-app/pull/2055), [~~#1198~~](https://github.com/advplyr/audiobookshelf-app/issues/1198)                                                                                                                                          |
| Remaining time in *Continue*                               | ✅                                                            | ❌                                                             | ⭐ [PR #2054](https://github.com/advplyr/audiobookshelf-app/pull/2054)                                                                                                                                                                                                                                                                                  |
| Number of titles in the *Continue* tab                     | ✅                                                            | ❌                                                             |                                                                                                                                                                                                                                                                                                                                                        |
| Episode dates as today / yesterday / weekday               | ✅                                                            | ❌                                                             |                                                                                                                                                                                                                                                                                                                                                        |
| Next / previous buttons                                    | Chapter                                                      | Audio file                                                    | [#79](https://github.com/advplyr/audiobookshelf-app/issues/79), [~~#1406~~](https://github.com/advplyr/audiobookshelf-app/issues/1406), [~~#1750~~](https://github.com/advplyr/audiobookshelf-app/issues/1750)                                                                                                                                             |
| Current chapter shown on the car display                   | ✅                                                            | ❌                                                             | [#489](https://github.com/advplyr/audiobookshelf-app/issues/489), [~~#2050~~](https://github.com/advplyr/audiobookshelf-app/issues/2050)                                                                                                                                                                                                                 |
| Sleep timer in the car                                     | ✅                                                            | ❌                                                             |                                                                                                                                                                                                                                                                                                                                                        |
| Bookmark from the car                                      | ✅                                                            | ❌                                                             | [~~#548~~](https://github.com/advplyr/audiobookshelf-app/issues/548), [~~PR #1823~~](https://github.com/advplyr/audiobookshelf-app/pull/1823)                                                                                                                                                                                                              |
| Continue with the next episode when one ends               | Next unfinished of all podcasts, in the car and on the phone | Same podcast, in the car only                                 | [#473](https://github.com/advplyr/audiobookshelf-app/issues/473), [PR #1880](https://github.com/advplyr/audiobookshelf-app/pull/1880), [~~#323~~](https://github.com/advplyr/audiobookshelf-app/issues/323), [~~#742~~](https://github.com/advplyr/audiobookshelf-app/issues/742)                                                                          |
| Lists update while open                                    | ✅                                                            | ❌                                                             | [#1491](https://github.com/advplyr/audiobookshelf-app/issues/1491), [#1570](https://github.com/advplyr/audiobookshelf-app/issues/1570), ⭐ [PR #2056](https://github.com/advplyr/audiobookshelf-app/pull/2056), [~~#464~~](https://github.com/advplyr/audiobookshelf-app/issues/464)                                                                      |
| Shortcut to the folder last played from                    | ✅                                                            | ❌                                                             |                                                                                                                                                                                                                                                                                                                                                        |
| **Downloads**                                              |                                                              |                                                               |                                                                                                                                                                                                                                                                                                                                                        |
| Keep the newest unplayed episodes downloaded automatically | ✅                                                            | ❌                                                             | [#613](https://github.com/advplyr/audiobookshelf-app/issues/613), [~~#680~~](https://github.com/advplyr/audiobookshelf-app/issues/680), [~~#1132~~](https://github.com/advplyr/audiobookshelf-app/issues/1132), [~~#1686~~](https://github.com/advplyr/audiobookshelf-app/issues/1686), [~~#1912~~](https://github.com/advplyr/audiobookshelf-app/issues/1912) |
| Remove played episodes automatically                       | ✅                                                            | ❌                                                             | [#293](https://github.com/advplyr/audiobookshelf-app/issues/293), [PR #2058](https://github.com/advplyr/audiobookshelf-app/pull/2058), [~~#952~~](https://github.com/advplyr/audiobookshelf-app/issues/952), [~~#1031~~](https://github.com/advplyr/audiobookshelf-app/issues/1031), [~~#1300~~](https://github.com/advplyr/audiobookshelf-app/issues/1300)  |
| Storage limit for automatic downloads                      | ✅                                                            | ❌                                                             |                                                                                                                                                                                                                                                                                                                                                        |

Only differences are listed, based on the official app as of September 2026 (v0.14.2). *Upstream* links issues and
pull requests asking for the same in the official app, ⭐ marks my own pull requests, struck through
ones were closed without being implemented.

## Architecture

```
:core:api   OkHttp + kotlinx.serialization client for the server REST API, token refresh
:core:data  Account store, settings, Room response cache, progress queue (WorkManager)
:playback   Media3 MediaLibraryService: browse tree, ExoPlayer, chapters, session sync, downloads, cover provider
:app        Compose phone UI, talks to the service through a MediaBrowser like Android Auto does
```

Notable details:

- `SessionMediaSourceFactory` builds one `ConcatenatingMediaSource2` per title, so all positions are book time.
- `ShelfPlayer` (a `ForwardingSimpleBasePlayer`) maps next / previous (steering wheel buttons) to skipping seconds, jumps between
  chapters and applies smart rewind.
- `CoverProvider` serves covers as `content://` uris, which is what Android Auto requires, and caches them for offline.
- Downloads go into the same Media3 cache that streaming reads from, so downloaded and streamed titles share one
  code path.

## Building

```
./gradlew :app:assembleDebug
```

## Testing with the Desktop Head Unit

1. On the phone, open Android Auto settings, tap *Version* ten times to enable developer mode.
2. In the overflow menu, open *Developer settings* and enable *Unknown sources* (needed for apps not installed from Play).
3. In the overflow menu, choose *Start head unit server*.
4. On the computer:
   ```
   adb forward tcp:5277 tcp:5277
   $ANDROID_HOME/extras/google/auto/desktop-head-unit
   ```

## License

GPL-3.0, see [LICENSE](LICENSE).
