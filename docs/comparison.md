# ShelfBox compared to the official app

This is a one-sided view: it goes into detail where ShelfBox does better, and only sums up what the
[official app](https://github.com/advplyr/audiobookshelf-app) has on top. As of September 2026 (v0.14.2 of the official app).
⭐ marks my own pull requests.

| | ShelfBox | Official app | Requested upstream |
| --- | --- | --- | --- |
| Native user interface | ✅ | ❌ (web view) |  |
| Server behind Cloudflare Access (service token) | ✅ | ❌ | [#254](https://github.com/advplyr/audiobookshelf-app/issues/254), [PR #1768](https://github.com/advplyr/audiobookshelf-app/pull/1768) |
| **Android Auto** |  |  |  |
| Unfinished episodes of all podcasts in one tab | ✅ | ❌ | [#679](https://github.com/advplyr/audiobookshelf-app/issues/679), ⭐ [PR #2055](https://github.com/advplyr/audiobookshelf-app/pull/2055) |
| Remaining time in *Continue* | ✅ | ❌ | ⭐ [PR #2054](https://github.com/advplyr/audiobookshelf-app/pull/2054) |
| Episode dates as today / yesterday / weekday | ✅ | ❌ |  |
| Next / previous on the car display | Chapter, or episode if there are no chapters | Audio file | [#79](https://github.com/advplyr/audiobookshelf-app/issues/79) |
| Current chapter shown on the car display | ✅ | ❌ | [#489](https://github.com/advplyr/audiobookshelf-app/issues/489) |
| Sleep timer in the car | ✅ | ❌ |  |
| Bookmark an audiobook from the car | ✅ | ❌ | [#548](https://github.com/advplyr/audiobookshelf-app/issues/548) (closed) |
| Continue with the next episode when one ends | Next unfinished of all podcasts, in the car and on the phone | Same podcast, in the car only | [#473](https://github.com/advplyr/audiobookshelf-app/issues/473), [PR #1880](https://github.com/advplyr/audiobookshelf-app/pull/1880) |
| Lists update while open | ✅ | ❌ | [#1491](https://github.com/advplyr/audiobookshelf-app/issues/1491), [#1570](https://github.com/advplyr/audiobookshelf-app/issues/1570), ⭐ [PR #2056](https://github.com/advplyr/audiobookshelf-app/pull/2056) |
| Shortcut to the folder last played from | ✅ | ❌ |  |
| **Downloads** |  |  |  |
| Keep the newest unplayed episodes downloaded automatically | ✅ | ❌ | [#613](https://github.com/advplyr/audiobookshelf-app/issues/613) |
| Remove played episodes automatically | ✅ | ❌ | [#293](https://github.com/advplyr/audiobookshelf-app/issues/293), [PR #2058](https://github.com/advplyr/audiobookshelf-app/pull/2058) |
| Storage limit for automatic downloads | ✅ | ❌ |  |
| **Watch** |  |  |  |
| Wear OS app with streaming and downloads, works without the phone | ✅ | ❌ |  |
| **Only in the official app** |  |  |  |
| Manage the library: add podcasts and episodes, remove episodes from the server, open RSS feeds | ❌ (use the web interface) | ✅ |  |
| Create and play playlists | ❌ | ✅ |  |
| Read ebooks and comics | ❌ | ✅ |  |
| Listening statistics | ❌ | ✅ |  |
| Several servers or accounts | ❌ | ✅ |  |
| Home screen widget | ❌ | ✅ |  |
| iOS | ❌ | ✅ (beta) |  |
