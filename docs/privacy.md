# ShelfBox privacy policy

[Deutsche Fassung](#datenschutzerklärung-für-shelfbox) · Last updated: 30 December 2026

This policy covers the Android app **ShelfBox for Audiobookshelf**, developed by Tobias Schürg, Germany. Address and contact: [tobiasschuerg.de/impressum](https://tobiasschuerg.de/impressum/).

**In short:** ShelfBox connects to the Audiobookshelf server you enter. I don't run a server for the app and don't receive any of your data. The app has no ads, and I don't track how you use it. Only the Google Cast library in the app sends anonymized usage data to Google.

## What is sent to your server

- Your username and password when you log in. The password is not stored. With OpenID you sign in in the browser instead, at the provider your server uses.
- What you play, your progress, listening time and bookmarks.
- What you type into the search.
- A random id for this installation, the app version, the device manufacturer and model, and the Android version. The server uses them to tell listening sessions apart.
- If you enter one, the Cloudflare Access service token.

Whoever runs the server is responsible for the data on it, including its deletion. If the server is only reachable over plain `http`, the connection is not encrypted. Use `https` outside your home network.

## What is stored on your device

The server address, username, login tokens, settings, cached lists and covers, progress that wasn't sent yet, and your downloads. This data is excluded from Android backups.

Logging out removes the login tokens, cached lists and unsent progress. The server address, username, service token, settings, installation id, covers and downloads stay. Uninstalling the app or clearing its data removes everything.

## Watch

When you log in on the watch from the phone, the phone sends the server address, your username, login tokens made for the watch and, if you use one, the Cloudflare Access service token to ShelfBox on your watch. Your password is not sent to the watch. When you open the settings on the phone, the watch sends back the username and server address it is logged in with, its app version and how much space its downloads use. This uses the connection between phone and watch of Google Play services, which according to Google is encrypted, also when it goes over Google's servers. The watch then talks to your server itself.

## TV

When you log in on the TV from the phone, you take a photo of a QR code on the TV with the camera app of the phone. ShelfBox only looks for the code in it, sends the photo nowhere and deletes it right after. The phone then sends the server address, your username, login tokens made for the TV and, if you use one, the Cloudflare Access service token to ShelfBox on your TV. This goes directly through your home network, encrypted with a one-time key from the QR code. Your password is not sent to the TV. The TV then talks to your server itself.

## Casting

When you cast, the Cast device gets the title, the cover and a link with an access token, so it can load the files from your server.

Casting uses the Google Cast library, which starts with the app. According to Google it sends [anonymized data](https://developers.google.com/cast/docs/android_sender/data_disclosure) about the search for Cast devices, casting sessions, the mobile device and the app to Google, encrypted and without identifiers that lead back to you. Neither you nor I can turn that off. [Google's privacy policy](https://policies.google.com/privacy) applies.

## Permissions

- **Nearby devices / local network:** to reach a server or your TV in your home network.
- **Notifications:** for playback controls and download progress.

## Google Play

If you install the app from Google Play, Google processes data under its own privacy policy. Depending on your device settings, Google may show me crash statistics without your name or account.

## Your rights

You have the rights given by the GDPR, including access, deletion and complaint to a supervisory authority. As I don't hold data from the app, requests about your listening data go to whoever runs your server.

---

# Datenschutzerklärung für ShelfBox

Stand: 30. Dezember 2026

Diese Erklärung gilt für die Android-App **ShelfBox für Audiobookshelf**, entwickelt von Tobias Schürg, Deutschland. Anschrift und Kontakt: [tobiasschuerg.de/impressum](https://tobiasschuerg.de/impressum/).

**Kurzfassung:** ShelfBox verbindet sich mit dem Audiobookshelf-Server, den du einträgst. Ich betreibe keinen Server für die App und erhalte keine deiner Daten. Die App enthält keine Werbung, und ich werte nicht aus, wie du sie nutzt. Nur die Google-Cast-Bibliothek in der App sendet anonymisierte Nutzungsdaten an Google.

## Was an deinen Server gesendet wird

- Benutzername und Passwort bei der Anmeldung. Das Passwort wird nicht gespeichert. Mit OpenID meldest du dich stattdessen im Browser bei dem Anbieter an, den dein Server verwendet.
- Was du abspielst, dein Fortschritt, die Hördauer und Lesezeichen.
- Was du in die Suche eingibst.
- Eine zufällige Kennung dieser Installation, die App-Version, Hersteller und Modell des Geräts und die Android-Version. Der Server unterscheidet damit Hörsitzungen.
- Falls du einen einträgst, der Service-Token für Cloudflare Access.

Für die Daten auf dem Server und ihre Löschung ist verantwortlich, wer ihn betreibt. Ist der Server nur über einfaches `http` erreichbar, ist die Verbindung nicht verschlüsselt. Nutze außerhalb deines Heimnetzes `https`.

## Was auf deinem Gerät gespeichert wird

Serveradresse, Benutzername, Anmelde-Token, Einstellungen, zwischengespeicherte Listen und Cover, noch nicht gesendeter Fortschritt und deine Downloads. Diese Daten sind von Android-Backups ausgenommen.

Beim Abmelden werden Anmelde-Token, zwischengespeicherte Listen und nicht gesendeter Fortschritt gelöscht. Serveradresse, Benutzername, Service-Token, Einstellungen, Installationskennung, Cover und Downloads bleiben erhalten. Wenn du die App deinstallierst oder ihre Daten löschst, wird alles entfernt.

## Uhr

Meldest du die Uhr über das Handy an, sendet das Handy die Serveradresse, deinen Benutzernamen, eigens für die Uhr erstellte Anmelde-Token und, falls vorhanden, den Service-Token für Cloudflare Access an ShelfBox auf deiner Uhr. Dein Passwort wird nicht an die Uhr gesendet. Öffnest du die Einstellungen auf dem Handy, sendet die Uhr den Benutzernamen und die Serveradresse, mit denen sie angemeldet ist, ihre App-Version und den Speicherplatz ihrer Downloads zurück. Dafür wird die Verbindung zwischen Handy und Uhr der Google Play-Dienste verwendet, die laut Google verschlüsselt ist, auch wenn sie über Server von Google läuft. Danach spricht die Uhr selbst mit deinem Server.

## Fernseher

Meldest du den Fernseher über das Handy an, fotografierst du mit der Kamera-App des Handys einen QR-Code auf dem Fernseher. ShelfBox sucht darin nur den Code, sendet das Foto nirgendwohin und löscht es sofort danach. Das Handy sendet dann die Serveradresse, deinen Benutzernamen, eigens für den Fernseher erstellte Anmelde-Token und, falls vorhanden, den Service-Token für Cloudflare Access an ShelfBox auf deinem Fernseher. Das geschieht direkt über dein Heimnetz, verschlüsselt mit einem einmaligen Schlüssel aus dem QR-Code. Dein Passwort wird nicht an den Fernseher gesendet. Danach spricht der Fernseher selbst mit deinem Server.

## Streamen auf Cast-Geräte

Beim Streamen erhält das Cast-Gerät Titel, Cover und einen Link mit einem Zugriffstoken, damit es die Dateien von deinem Server laden kann.

Dafür wird die Google-Cast-Bibliothek verwendet, die mit der App startet. Laut Google sendet sie [anonymisierte Daten](https://developers.google.com/cast/docs/android_sender/data_disclosure) über die Suche nach Cast-Geräten, Cast-Sitzungen, das Mobilgerät und die App an Google, verschlüsselt und ohne Kennungen, die zu dir zurückführen. Weder du noch ich können das abschalten. Es gilt die [Datenschutzerklärung von Google](https://policies.google.com/privacy).

## Berechtigungen

- **Geräte in der Nähe / lokales Netzwerk:** um einen Server oder deinen Fernseher in deinem Heimnetz zu erreichen.
- **Benachrichtigungen:** für die Wiedergabesteuerung und den Downloadfortschritt.

## Google Play

Installierst du die App über Google Play, verarbeitet Google Daten nach der eigenen Datenschutzerklärung. Je nach deinen Geräteeinstellungen zeigt mir Google Absturzstatistiken ohne deinen Namen oder dein Konto.

## Deine Rechte

Dir stehen die Rechte der DSGVO zu, darunter Auskunft, Löschung und Beschwerde bei einer Aufsichtsbehörde. Da mir keine Daten aus der App vorliegen, richtest du Anfragen zu deinen Hördaten an den Betreiber deines Servers.
