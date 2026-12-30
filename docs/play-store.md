# Play Store release

Texts, icon and feature graphic are in [fastlane/metadata/android](../fastlane/metadata/android), default language `en-US`. Images are only there, other languages fall back to them.

## Before the first upload

- [x] Upload key, see [Signing](#signing). Without it the release build is signed with the debug key, which Play rejects.
- [ ] Check `versionCode` / `versionName`. The release notes are named after the version code (`changelogs/2.txt`).
- [ ] Test the minified release build: login, OpenID, playback, downloads, Android Auto, Cast.
- [ ] App access for the Play review: the official Audiobookshelf demo server https://audiobooks.dev, login in the [Audiobookshelf readme](https://github.com/advplyr/audiobookshelf#demo). Its operator offers permanent test accounts for apps, ask for one before the production release.
- [ ] Phone screenshots with public domain or made-up titles only, 2 to 8 per language, into `<language>/images/phoneScreenshots/`. The long side may be at most 2.3 times the short one. No covers of commercial titles.
- [ ] Videos for the foreground service declarations.
- [x] Link to the privacy policy in the app settings, Play requires it there too.
- [x] App content declarations in the Play Console, as listed below. The foreground service ones follow with the first upload.
- [ ] README: link to the Play Store and drop the *Unknown sources* steps once the app is public there.

Personal developer accounts created after 13 November 2023 first need a closed test with 12 testers for 14 days in a row.

## Signing

The release build reads the upload key from `~/.shelfbox/`, outside the repository. Create it once in PowerShell, it asks for a new password of at least 6 characters:

```powershell
$dir = "$HOME\.shelfbox"
if (Test-Path "$dir\upload.jks") { throw "There already is an upload key in $dir" }
$env:SHELFBOX_PW = [Net.NetworkCredential]::new('', (Read-Host 'New password' -AsSecureString)).Password
New-Item -ItemType Directory -Force $dir | Out-Null
& "$env:ProgramFiles\Android\Android Studio\jbr\bin\keytool.exe" -genkeypair -keystore "$dir\upload.jks" -alias upload -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=ShelfBox" -storepass:env SHELFBOX_PW
[IO.File]::WriteAllText("$dir\keystore.properties", "storeFile=upload.jks`nkeyAlias=upload`nstorePassword=$($env:SHELFBOX_PW.Replace('\', '\\'))`n")
Remove-Item Env:SHELFBOX_PW
```

Back up the folder, for example in the password manager. If the key gets lost, Google can reset it as long as Play App Signing is used.

`./gradlew :app:bundleRelease` then writes the signed bundle to `app/build/outputs/bundle/release/`.

## TV app

`:tv` has the same application id as the phone app, so both share one store listing, see [Version codes](#version-codes). `./gradlew :tv:bundleRelease` writes the bundle to `tv/build/outputs/bundle/release/`.

- [x] Add the *Android TV* form factor under *Advanced settings*, the bundle goes into its own track.
- [x] TV banner (1280 x 720) and at least one TV screenshot. The launcher banner comes from [tv-banner.svg](tv-banner.svg).

## Watch app

`:wear` has the same application id too, which logging in from the phone also requires. `./gradlew :wear:bundleRelease` writes the bundle to `wear/build/outputs/bundle/release/`.

- [ ] Add the *Wear OS* form factor under *Advanced settings*, the bundle goes into its own track.
- [x] Mention Wear OS in the store description, Play requires it.
- [x] At least one watch screenshot, square and without a device frame, only with public domain titles.
- [ ] Test on a real watch: Bluetooth headphones, downloads while connected to the phone, logging in from the phone, battery use.

## Version codes

All bundles need different codes. The remainder modulo 3 tells the app, and each app adds 3 per release:

| App | Modulo 3 | 1.0.0 | 1.1.0 | Next |
| --- | --- | --- | --- | --- |
| Phone | 2 | 2 | 5 | 8 |
| TV | 0 | 3 | 6 | 9 |
| Watch | 1 | 4 | | 7 |

The version names end with the device class, set as `versionNameSuffix`: `1.0.0-phone`, `1.0.0-tv`, `1.0.0-wear`. Phone and TV 1.0.0 were released without it.

## Store settings

| Field | Value |
| --- | --- |
| App or game, price | App, free |
| Category | Music & Audio |
| Website | https://github.com/tobiasschuerg/shelfbox |
| Contact | Same email address as the other apps |
| Privacy policy | https://github.com/tobiasschuerg/shelfbox/blob/main/docs/privacy.md |
| Form factors | Add Android Auto, Android TV and Wear OS |

## App content

| Declaration | Answer |
| --- | --- |
| Ads | No |
| App access | Restricted: users need their own Audiobookshelf server, reviewers use the official demo server |
| Target audience | 18 and over, not designed for children |
| Content rating | All answers No. Online content too: Google's [help page](https://support.google.com/googleplay/android-developer/answer/11070055) lists podcast players without content of their own that way |
| Account creation in the app | No, accounts are created on the server |
| Government app, financial features, health features | No |
| Foreground service `mediaPlayback` | Plays audiobooks and podcasts while the app is in the background |
| Foreground service `dataSync` | Downloads titles for offline listening, started by the user or by the automatic download setting |

## Data safety

Play counts everything sent off the device as collected, also when it doesn't go to the developer. The help page has no clear exception for a server the user runs, so this is the cautious answer:

| Data type | Collected | Shared | Purpose |
| --- | --- | --- | --- |
| User IDs (username) | Yes, required | No | App functionality, account management |
| App interactions (progress, listening time, bookmarks) | Yes, required | No | App functionality, analytics (Cast SDK) |
| In-app search history (search terms go to the server) | Yes, optional | No | App functionality |
| Device or other IDs (random installation id) | Yes, required | No | App functionality |

- Encrypted in transit: **No**, because servers over plain `http` are allowed.
- Users can request deletion: **No**, the data is on their own server.
- The Cast SDK sends anonymized app activity and device information to Google, encrypted, with no way to opt out ([disclosure](https://developers.google.com/cast/docs/android_sender/data_disclosure)). This adds the purpose *Analytics* to app interactions.
- Advertising ID: **No**, the merged release manifest has no `AD_ID` permission.
