[English](README.md) | Deutsch | [Русский](README_RU.md)

# RSS Reader für Android

Ein kompakter RSS- und Atom-Reader für Android, der vollständig lokal arbeitet. Feeds, Artikel und
Favoriten liegen in der App; es gibt kein Konto und keinen Server.

[![Lizenz: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
![Plattform: Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-green.svg)
![Sprache: Kotlin](https://img.shields.io/badge/Kotlin-1.9-purple.svg)

## Bilder

<p>
  <img src="fastlane/metadata/android/de-DE/images/phoneScreenshots/01-feeds.jpg" width="200" alt="Feed-Übersicht">
  <img src="fastlane/metadata/android/de-DE/images/phoneScreenshots/02-articles.jpg" width="200" alt="Artikelliste">
  <img src="fastlane/metadata/android/de-DE/images/phoneScreenshots/03-reader.jpg" width="200" alt="Reader">
  <img src="fastlane/metadata/android/de-DE/images/phoneScreenshots/04-settings.jpg" width="200" alt="Einstellungen">
</p>

## Was die App macht

RSS Reader sammelt RSS- und Atom-Feeds in einer Liste, zeigt neue Artikel kompakt an und speichert
sie lokal. Artikel lassen sich im eingebauten Reader lesen, als Volltext von der Originalseite
nachladen, im Browser öffnen oder teilen. Hintergrundaktualisierungen sind optional und können neue
Artikel melden.

## Funktionen

**Feeds**
- RSS- und Atom-Feeds abonnieren, eigener Titel je Feed
- Feed-Übersicht mit Ungelesen-/Gesamt-Zählern, Sortierung neueste oder älteste zuerst, Verschiebemodus
- OPML-Dateien importieren und exportieren; Dubletten werden anhand der URL erkannt
- Aktionen je Feed: aktualisieren, alle als gelesen/ungelesen, gelesene bzw. nicht favorisierte
  Artikel löschen, Feed löschen

**Lesen**
- Artikelliste mit seitenweisem Nachladen beim Scrollen, Ungelesen-Filter je Feed
- Reader mit Text und Bildern, einstellbare Artikel-Schriftgröße (-2 … +2), Wischen zum nächsten Artikel
- Volltextmodus: lädt den Artikeltext von der Originalseite und entfernt einen doppelten Titel
- Relative Zeitangaben, Lesestatus und Wiederherstellung der Scrollposition beim Zurückkehren

**Suche und Organisation**
- Volltextsuche über alle gespeicherten Artikel
- Favoriten als eigener virtueller Feed, geschützt vor „gelesene Artikel löschen"
- Artikel teilen und Originallinks öffnen

**Einstellungen**
- Farbschema: System, hell oder dunkel
- Intervall der Hintergrundaktualisierung: manuell, 15 Minuten, stündlich, alle 3/6/12 Stunden oder täglich
- Beim Start aktualisieren, Aktualisierung nur über WLAN, Benachrichtigungen bei neuen Artikeln
- Diagnose-Dialog mit Version, Feed-/Artikelzahl, letzter Aktualisierung, letztem Import und Logpfad

## Installation

- **F-Droid:** <https://f-droid.org/packages/de.lolo.rssreader/> — die F-Droid-Version kann hinter
  den GitHub-Releases zurückliegen, weil der Store jede Version selbst neu baut und signiert.
- **GitHub-Releases:** <https://github.com/immerzu/lolo-rssreader-android/releases> — signierte APKs
  (gleicher Signaturschlüssel wie die F-Droid-Builds).
- **Aus dem Quellcode:** Repository-Wurzel in Android Studio öffnen und `gradlew.bat assembleDebug` ausführen.

Voraussetzung: Android 8.0 (API 26) oder neuer.

## Datenschutz und Berechtigungen

- Alle Feeds, Artikel und Favoriten bleiben in der lokalen Datenbank der App. Kein Konto, keine
  Cloud-Synchronisierung, keine Analyse, keine Werbung.
- In der installierten APK deklarierte Berechtigungen:
  - `INTERNET` und `ACCESS_NETWORK_STATE` — Abruf von Feeds und Artikelseiten.
  - `POST_NOTIFICATIONS` (Android 13+) — optionale Benachrichtigungen bei neuen Artikeln.
  - `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED` und `FOREGROUND_SERVICE` — von WorkManager ergänzt,
    damit die optionale Hintergrundaktualisierung auch im Ruhezustand läuft und nach einem Neustart
    wieder aufgenommen wird.
  - `de.lolo.rssreader.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` — Signatur-Berechtigung aus
    AndroidX, die dynamisch registrierte Broadcast-Empfänger in der App hält.
- Unverschlüsseltes HTTP ist deaktiviert; Feeds müssen über HTTPS erreichbar sein.

## Technischer Überblick

- Kotlin 1.9, Jetpack Compose (Material 3), Navigation Compose
- Room-Datenbank (Schema v11) mit KSP, FTS-Index für die Suche
- WorkManager für optionale Hintergrundaktualisierungen
- Coil für Feed-Symbole, OkHttp für Netzwerkzugriffe
- Repository-Pattern (`FeedRepository`, `SettingsRepository`), DataStore für Einstellungen
- Einmoduliges Gradle-Projekt, `minSdk 26`, `targetSdk 36`, Java-Bytecode 17

## Entwicklung

```bash
gradlew.bat testDebugUnitTest          # Unit-Tests (JUnit 4 + Robolectric)
gradlew.bat lintDebug                  # Android Lint
gradlew.bat assembleDebug              # Debug-APK
gradlew.bat exportReleaseApk           # signierte Release-APK (Maintainer)
```

- Die Kotlin-Toolchain ist auf **JDK 21** festgelegt; Nachweis mit `gradlew.bat -q javaToolchains --no-daemon`.
- CI (`.github/workflows/ci.yml`) führt Unit-Tests und Android Lint bei jedem Push und Pull Request
  auf `main` aus; der Emulator-Job für instrumentierte Tests läuft nur manuell (`workflow_dispatch`).
- Release-Signierung: `keystore.properties` liegt nur lokal und wird nie committet. Passwörter
  kommen aus dem Windows-Credential-Manager über `tools/get-signing-secret.ps1`. Details in
  [RELEASE_CHECKLIST_RSS_READER_DE.md](RELEASE_CHECKLIST_RSS_READER_DE.md).
- Debug-Builds werden mit demselben Schlüssel signiert wie Release-Builds, sofern
  `keystore.properties` vorhanden ist; dadurch funktioniert `adb install -r` ohne Deinstallation.
- **R8/Minify und Resource-Shrinking sind dauerhaft deaktiviert** und dürfen nicht aktiviert werden.
- Ausgemusterte Dokumente liegen in `_archiv/` und `docs/archiv/`; sie werden nicht gepflegt.

## Mitwirken

Fehlerberichte und Wünsche bitte über die
[GitHub-Issues](https://github.com/immerzu/lolo-rssreader-android/issues). Hilfreich sind
Android-Version, App-Version (Einstellungen → Diagnose) und die Schritte zum Nachstellen.

## Lizenz

Apache License 2.0 — siehe [LICENSE](LICENSE).
