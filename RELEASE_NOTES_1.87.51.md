# RSS Reader Android 1.87.51

## Kurzfassung
Korrektur-Release: Zwei Reader-Regressionen, die durch die Sicherheitskorrekturen von 1.87.50
entstanden waren, sind behoben. Die Sicherheitskorrekturen selbst bleiben unverändert wirksam.

## Änderungen

### Reader
- **Blauer Artikeltitel:** Öffnet den Originalartikel wieder zuverlässig im Browser. Der Titel-Link
  läuft jetzt über das app-eigene Schema (`rssreader-article://open?url=…`) und wird vom
  WebViewClient auch ohne JavaScript behandelt. Ursache: Der Link zeigte auf die Artikel-URL
  selbst (= Basis-URL der WebView), ein Klick darauf löste keine Navigation aus.
- **YouTube-Videos:** Eingebettete Videos werden wieder angezeigt und abgespielt. JavaScript wird
  gezielt für tatsächliche Medien-Tags (`iframe`/`video`/`embed`/`object`) im bereits bereinigten
  HTML aktiviert. Ursache: Die reduzierte JavaScript-Heuristik erkannte Medien nicht, der Player
  meldete „aktiviere JavaScript".

### Sicherheit unverändert
- HTML-Bereinigung, Sperre gefährlicher Subressourcen-Schemata und Navigationskontrolle
  (einschließlich Unterframe-Sperre) gelten weiter unabhängig von JavaScript.

## Prüfung
- 494 Unit-Tests / 0 Fehler / 1 übersprungen (52 Suiten), Lint 0 Fehler / 25 Warnungen.
- Gerätetest (Redmi Note 9S / vivo): YouTube-Wiedergabe (0:01–0:57, Szenenwechsel), Titel-Link,
  Textlink, Bild-Tipp, Volltext, Wisch-Navigation.

## Artefakt
- `RSS-Reader-v1.87.51-release.apk`, 13.083.541 Bytes,
  SHA-256 `7145CE37A4BAAAFB172103C052D014AF88AF3AB0211BC39908FB3A9381585670`,
  Signatur `2fb2657d…`.
- F-Droid: Index 180 (1.87.51/180), ausgeliefert.
