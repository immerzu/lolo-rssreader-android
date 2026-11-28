# RSS Reader Android 1.87.49

## Kurzfassung
Wartungsrelease mit messbaren Leistungsverbesserungen: Die Startseite zeigt die gespeicherte
Feed-Übersicht früher und wird beim Start weniger durch Netzabrufe und Datenbankschreibvorgänge
ausgebremst; das Scrollen der Artikelliste ruckelt deutlich seltener. Keine neuen Funktionen,
keine Schema- oder Toolchain-Änderung.

## Änderungen

### Start
- Die gespeicherte Feed-Übersicht wird gezeichnet, bevor die automatische Aktualisierung startet.
  Die Aktualisierung wartet auf die vollständige Liste (höchstens zwei Sekunden) statt auf eine
  feste Zeit, damit zehn Netzabrufe nicht mit der ersten Datenbankabfrage konkurrieren.
- WorkManager wird erst beim tatsächlichen Planen initialisiert. Bisher öffnete die
  Standard-Initialisierung beim Prozessstart eine eigene Datenbank im Hauptthread.
- Das Debug-Protokoll schreibt seine Datei in einem Hintergrund-Thread; im normalen
  Auslieferungsbuild ist es wie bisher abgeschaltet.
- Die App meldet dem System jetzt, wann die Startseite vollständig und bedienbar ist
  (`reportFullyDrawn`). Das verbessert die Startdiagnose und die Systemstatistik.

### Scrollen
- Feed-Zeilen bauen ihren Untertitel nur noch bei geänderten Daten neu auf, statt bei jeder
  Neuzeichnung; die Favicon-Adresse wird je Feed zwischengespeichert.
- Feed-Symbole werden ohne zusätzliche Unterkomposition gezeichnet; das Erscheinungsbild bleibt
  unverändert (Buchstaben-Platzhalter beim Laden und bei Fehlern).
- Relative Zeitangaben in der Artikelliste werden je Zeitstempel nur einmal berechnet.
- Die Datenbank-Abonnements der Startseite bleiben über Neuzeichnungen hinweg stabil, wodurch
  wiederholte Abfragen entfallen.

## Nachgewiesene Wirkung
Gemessen auf einem Redmi Note 9S (Android 11) mit gleichem Datenbestand und gleichem
Kompilierungszustand, jeweils fünf Läufe:

- Scrollen der Artikelliste: ruckelnde Frames 4,78 % → 1,10 % (Median), 90. Perzentil 13 → 11 ms.
- Scrollen der Feed-Übersicht: ruckelnde Frames 2,41 % → 1,02 % (Median).
- Startframes im Startfenster: 10 → 8.
- Zeit bis zum ersten Bild (TTID) unverändert bei 429 ms (Median); die Zeit bis zur vollständigen
  Übersicht liegt im Auslieferungsbuild bei 964 ms (Median).

## Technische Hinweise
- Version: 1.87.49
- Version Code: 178
- Keine Schema-Änderung (Datenbank v11), keine neue Abhängigkeit, keine Änderung an Signierung
  oder Toolchain. Vorhandene Feeds, Artikel und Favoriten bleiben erhalten.

## Validierung
- `testDebugUnitTest`: 461 Tests, 0 Fehler, 0 Errors, 1 übersprungen (48 Suiten).
- `lintDebug`: 0 Fehler, 24 Warnungen (unverändert).
- `assembleDebug`: erfolgreich.
- Gerätetest auf alice: Start, Feed-Übersicht, Artikelliste, Favoriten, Paging, Offline-Start und
  Hintergrundaktualisierung geprüft.
