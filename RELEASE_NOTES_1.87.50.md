# RSS Reader Android 1.87.50

## Kurzfassung
Dokumentationsrelease: Die Projektbeschreibung auf GitHub liegt jetzt vollständig und dreisprachig
vor (Deutsch, Englisch, Russisch). Am App-Verhalten ändert sich nichts — der Produktionscode ist
identisch mit 1.87.49.

## Änderungen

### Dokumentation
- `README.md` (Englisch), `README_DE.md` (Deutsch) und **neu** `README_RU.md` (Russisch) beschreiben
  die App vollständig: Zweck, Funktionsumfang, Installation, Datenschutz und Berechtigungen,
  technischer Aufbau, Entwicklung und Lizenz.
- Die bisherige README war eine knappe Entwicklernotiz mit sieben Stichworten und ohne
  Produktbeschreibung, Screenshots oder Downloadhinweis.
- Screenshots aus den Store-Metadaten sind eingebunden (Deutsch/Englisch); die russische Fassung
  verweist auf die englischen Bilder und sagt das ausdrücklich.
- Verlinkt sind F-Droid-Seite und GitHub-Releases, mit dem Hinweis, dass die F-Droid-Version hinter
  den Releases zurückliegen kann.
- Berechtigungen sind exakt benannt (`INTERNET`, `ACCESS_NETWORK_STATE`, `POST_NOTIFICATIONS`);
  Datenschutzaussagen beschränken sich auf Belegbares (lokale Datenbank, kein Konto, keine Analyse).

### Unverändert
- Keine Änderung an Funktionen, Oberfläche, Datenbank (v11), Abhängigkeiten, Signierung oder
  Toolchain. Keine Leistungsaussagen in diesem Release.

## Technische Hinweise
- Version: 1.87.50
- Version Code: 179
- Die APK entspricht funktional 1.87.49; nur die Versionskennung ist neu.

## Validierung
- `testDebugUnitTest`: 461 Tests, 0 Fehler, 0 Errors, 1 übersprungen (48 Suiten).
- `lintDebug`: 0 Fehler, 24 Warnungen (unverändert).
- `assembleDebug` und signierter Release-Build erfolgreich; alle Bild- und Dateipfade der drei
  README-Dateien geprüft.
