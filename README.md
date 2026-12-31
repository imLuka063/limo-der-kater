# Limo der Kater

IPTV-Player für Android TV, Google TV, Fire TV und TV-Boxen ab Android 8 (API 26). Alles auf Deutsch, gemacht für die Fernbedienung.

**Limo der Kater ist ein neutraler Player.** Die App enthält keine Sender, Playlists oder Zugänge. Nutze nur Quellen, für die du die Rechte oder ein Abo hast.

## Vom Code auf den Fernseher

### 1. Projekt zu GitHub hochladen

Lege auf GitHub ein **öffentliches** Repository an, zum Beispiel `limo-der-kater`. Bei einem privaten kann der Fernseher die APK nicht herunterladen. Dann im Projektordner:

```powershell
git init -b main
git add .
git commit -m "Limo der Kater 1.0.0"
git remote add origin https://github.com/imLuka063/limo-der-kater.git
```

Hinterlege **vor dem ersten Push** den Signierschlüssel. Nur mit gleichbleibendem Schlüssel lassen sich spätere Versionen über die alte installieren:

```powershell
powershell -ExecutionPolicy Bypass -File tools\github_geheimnisse.ps1 -Repo imLuka063/limo-der-kater
git push -u origin main
```

Fehlt der Ordner `signing`, erstellt `tools\schluessel_erstellen.ps1` einen neuen Schlüssel. **Bewahre den Ordner `signing` zusätzlich sicher auf.** Er liegt absichtlich nicht in Git.

GitHub baut jetzt die APK (Reiter **Actions**) und legt sie unter **Releases** ab. Dieser Link zeigt immer auf die neueste Version:

```
https://github.com/imLuka063/limo-der-kater/releases/latest/download/LimoDerKater.apk
```

### 2. Downloader-Code erzeugen

1. Öffne `https://go.aftvnews.com` im Browser.
2. Füge den Link von oben ein und lass den Code erzeugen.
3. Schreib dir die Ziffern auf. Weil der Link gleich bleibt, gilt der Code auch für spätere Versionen.

### 3. Auf der Box installieren

1. **Downloader** (von AFTVnews) aus dem App-Store der Box installieren und öffnen.
2. Dem Downloader die Installation erlauben:
   - Fire TV: Einstellungen → Mein Fire TV → Entwickleroptionen → Unbekannte Apps installieren → Downloader. Fehlen die Entwickleroptionen, unter „Info“ siebenmal auf den Gerätenamen drücken.
   - Android TV und Google TV: Einstellungen → Apps → Sicherheit & Einschränkungen → Unbekannte Quellen → Downloader.
3. Im Downloader den Zahlencode eingeben und auf **Go** drücken.
4. **Installieren** wählen, danach **Öffnen**.
5. In der App „Mit dem Smartphone“ wählen, QR-Code scannen und die eigene Quelle am Handy eintragen.

Neue Versionen findet die App selbst: Einstellungen → System & Diagnose → Nach Update suchen.

### Neue Version veröffentlichen

Jeder Push auf `main` zählt die Version um eins hoch. Eine bestimmte Version vergibst du mit einem Tag:

```powershell
git tag v1.1.0
git push origin v1.1.0
```

## Fernbedienung

| Taste | Wirkung |
| --- | --- |
| Hoch, Runter oder Kanal +/− | Sender wechseln |
| OK | Info und Steuerung einblenden; in Listen öffnen |
| OK lang drücken | Kontextmenü |
| Zifferntasten | Sendernummer direkt eingeben |
| Links (bei Live-TV) | Senderliste über dem Bild |
| Menü | Tonspur, Untertitel, Bildformat, Sleep-Timer und mehr |
| Rot, Grün, Gelb, Blau | Aufnahme, Tonspur, Bildformat, letzter Sender |
| Zurück | Eine Ebene zurück, im TV-Guide zuerst zurück zu „Jetzt“ |

## Aufbau

```
Oberfläche (ui)         Compose for TV, ein ViewModel je Bildschirm
      │
Fachlogik (domain)      Modelle ohne Android-Abhängigkeit
      │
Daten (data)            Repositories, Room, DataStore, Xtream / M3U / Stalker, XMLTV,
      │                 Aufnahme (Gerät, USB, SMB), Backup, Handy-Seite, Update
Player (player)         Media3 / ExoPlayer, Puffer, Decoder, Bildrate, externe Player
Dienste (work)          Aufnahmedienst, Wecker, Autostart, automatische Aktualisierung
```

- **Technik:** Kotlin, Compose for TV, Coroutines/Flow, Hilt, Room mit Paging, DataStore, Retrofit/OkHttp, Media3, Coil.
- **Große Listen:** Playlists und Guide werden als Datenstrom gelesen und in einer Transaktion gespeichert. Die Oberfläche lädt nur sichtbare Seiten.
- **Eigene Anpassungen** (Namen, Reihenfolge, Ausgeblendetes, Sperren) hängen an stabilen Schlüsseln und überstehen jede Aktualisierung.
- **Zugangsdaten** bleiben auf dem Gerät. Backups sind mit AES-256 verschlüsselt, Protokolle geschwärzt.

## Selbst bauen

Nötig sind JDK 21 und das Android SDK.

```powershell
.\gradlew.bat :app:assembleRelease
```

Die Tests bedienen die echte App gegen einen erfundenen Anbieter und legen Bildschirmfotos in `app/build/bilder` ab:

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

Symbol und Banner entstehen mit `python tools\symbole_erzeugen.py`.

## Bekannte Grenzen

- „Software-Decoder“ nutzt die Software-Codecs des Geräts. Tonformate wie Dolby Digital oder DTS spielt die App nur, wenn Gerät, Fernseher oder Receiver sie beherrschen.
- HLS-Sender mit getrennter Tonspur lassen sich ansehen, aber nicht aufnehmen.
- Kopiergeschützte Streams (DRM) werden nicht unterstützt.
- Manche Fire-TV-Geräte sperren Autostart und „Über anderen Apps anzeigen“.

## Lizenzen

Schrift: Atkinson Hyperlegible Next, SIL Open Font License, siehe `docs/Schriftlizenz_OFL.txt`.
