# R17: Unabhängige Prüfung der Wiederherstellung

Geprüft wurde durch Lesen aller `Rec*`- und `Recover*`-Quellen und durch eigene Läufe unter `/tmp/r17-pruefung/`
(Kotlin 2.0, JUnit, Android-Klassen als Attrappen). Kein Gradle, keine CI, kein Gerät.

## 1. Schreiben auf die Quelle, Einschleusung: kein Weg gefunden (gelesen, vorhandene Tests)
- USB: Nur `RecUsbBulkOnly.once` ruft `bulkOut` auf, immer mit einem Befehl aus der Leseliste (Code und Länge geprüft). Dazu drei
  Steueranfragen und SET_INTERFACE; keine davon ändert Daten.
- Root/Shizuku: nur `id`, `cat`, `ls`, `dd` ohne `of=`; Gerätename muss `mmcblk<Zahl>` sein. `find`, `stat`, `cat` bekommen Pfade als
  eigenes Argument, immer absolut. Nichts vom Datenträger gelangt in eine Shell-Zeile.
- Abbild: nur `openFileDescriptor("r")`. In allen Läufen war die Prüfsumme des Abbilds vorher und nachher gleich.
- Ziel auf der Quelle wird im Dialog und direkt vor dem Schreiben geprüft. Ist die Lage unklar, entscheidet der Mensch per Haken.
  Diese eine Bestätigung kann falsch sein.
- Halbe Dateien: Gelöscht wird nur im Zielordner und nur mit der eigenen Endung `.orbitly-teil`. Kleine Lücke, nicht geändert: Der Ordner wird
  schon vor der letzten Zielprüfung gemerkt. Beendet Android die App genau dazwischen, räumt der nächste Start auch in einem abgelehnten Ordner auf.

## 2. Speichern: drei Fehler behoben, sonst in Ordnung
- Namen brechen nicht aus dem Zielordner aus, Vorhandenes bleibt. Rest: `Files.move` prüft und benennt in zwei Schritten um; legt eine
  andere App genau dazwischen dieselbe Datei an, könnte sie ersetzt werden. Auf Android-Speicher nicht atomar lösbar, praktisch sehr unwahrscheinlich.
- Behoben: Endlosschleife bei Verknüpfung ins Leere; quadratische Namenssuche; Speicher lief bei unbekannter Größe ganz voll.

## 3. Gegenprobe von Anfang bis Ende
26 echte Dateien (JPG, PNG, MP4, WAV, MP3, FLAC, ZIP, DOCX, PDF, TXT, unbekannte Endung). FAT32: `mkfs.vfat`, `mcopy`, `mdel`.
exFAT: `mkfs.exfat`, `exfat-fuse`. Weg: `RecVolumes`, `RecFatScanner`, `RecCarver`, `RecSession`, `RecSaver`, dann SHA-256.

| Fall (schnelle Suche) | FAT32 | exFAT |
|---|---|---|
| Einfach gelöscht | 26 von 26 bytegleich (4-KB-Cluster) | 26 von 26 |
| Zerstückelt, dazwischen vorhandene Dateien | 15 von 16 bytegleich, alle „beschädigt“ | 16 von 16, alle „beschädigt“ |
| Zerstückelt, Nachbarn auch gelöscht | 0 von 16; **vorher 12 bis 13 falsch „vollständig“**, jetzt 15 „ungewiss“, 1 „beschädigt“ | 0 von 16; 13 „ungewiss“, 3 „beschädigt“ |
| Teilweise überschrieben | 22 bytegleich, 4 „beschädigt“ | 22 bytegleich, 4 „beschädigt“ |

- Nach der Behebung war in keinem dieser Läufe ein „Vermutlich vollständig“ falsch, auch nicht mit gründlicher Suche dazu.
- Grenze: Die **gründliche Suche allein** hält zerstückelte MP4 und WAV weiter für vollständig (2 Fälle), weil nur der Aufbau prüfbar ist.
  Solche Funde tragen jetzt einen Vorbehalt.
- FAT32 mit 512-Byte-Clustern (unüblich): vom gelöschten Ordner nur 6 von 26 Einträgen gefunden, Rest über die gründliche Suche.
- „Ungewiss“ zählt im Bericht als „gerettet“. Nicht geändert; Vorschlag: eigene Zeile „Gespeichert, aber ungewiss“.

## 4. Bösartige Abbilder, Abbruch, Lebenszyklus

| Probe | vorher | nachher |
|---|---|---|
| Ordnerbombe 246 MB, 192 MB Java-Speicher | Speicher voll | 7 s, fertig |
| 16 MB verkettete ZIP-Einträge | nach 40 s bei 24 %, 156 GB gelesen | 0,4 s, 616 MB gelesen |
| 16 MB verkettete MP4-Boxen | nach 40 s bei 24 %, 195 GB gelesen | 0,3 s, 616 MB gelesen |

- 500 zufällig beschädigte echte Abbilder samt unlesbaren Stellen und Speichern: kein Absturz, längster Lauf 0,3 s.
- 128-GB-Abbilder (fast leer) mit 64 MB Java-Speicher: Einträge 0,2 s; Inhaltssuche nach 20 s bei 39 % planmäßig abgebrochen, Speicher reichte.
- Drehen: Zustand liegt in `RecControl`. Prozessende: Hinweis beim nächsten Start (nur gelesen).

## 5. USB gegen die Android-Doku: in Ordnung
- Veränderbarer PendingIntent braucht ab Ziel 34 Paket oder Komponente: `setPackage` ist gesetzt. Export-Flag ist gesetzt.
- Die Antwort wird über `hasPermission` geprüft statt über das Extra; laut Doku gleichwertig nutzbar.
- `claimInterface(…, true)` trennt den Kernel-Treiber. `bulkTransfer`: ab Android 9 keine Längengrenze, hier trotzdem 16 KB; minSdk ist 29.
- Get Max LUN: Aufbau und Verhalten bei Ablehnung entsprechen dem Bulk-Only-Protokoll (aus Fachwissen, Spezifikation nicht erneut nachgeschlagen).
- Eingehängter Datenträger: Die App verlangt nur die Bestätigung „Ist ausgeworfen“ und prüft es nicht nach. Wer falsch bestätigt, kann
  noch nicht geschriebene Daten verlieren. Vorschlag: vor dem Öffnen den Zustand über `StorageManager` abfragen.

## 6. Texte und Privates
- Interner Speicher und Shizuku: keine überzogene Zusage. Benachrichtigungen enthalten keine Dateinamen.
- Behoben: Gründliche Suche verschwieg, dass sie auch vorhandene Dateien listet; ein privater Zielordner wurde nach dem Neustart genannt.
- Der Handbuchtext in `r17-5.md` („Gründlich suchen“) braucht denselben Zusatz zu vorhandenen Dateien.

## Behobene Fehler
Tests: `RecPruefungTest` (12), `RecControlTest` (2). Alle 14 schlugen mit dem alten Stand fehl.
1. `RecFatResolver`: Auf FAT32 über 65.536 Clustern hing die Erkennung von Überschneidungen von der Reihenfolge ab → falsches „vollständig“.
2. `RecSaveLogic.merged`: „Beschädigt“ wurde durch einen nur am Aufbau geprüften Fund wieder „vollständig“.
3. `RecCarver`: kein Vorbehalt bei Formaten, deren Inhalt nicht geprüft wird.
4. `RecCarver`/`RecCarveReader`: quadratisches Lesen bei verschachtelten Ketten; jetzt mit Lese-Guthaben.
5. `RecFatResolver`: Abschnitte aller Funde unbegrenzt; jetzt rund 1 Million, Gekürztes gilt als beschädigt.
6. `RecFatTree`/`RecExfat`: Warteschlange und Pfadlängen der Ordner unbegrenzt; jetzt 200.000 Ordner und 8 Millionen Zeichen.
   Darüber hinaus entfallen Ordner ohne Meldung.
7. `RecSave`: Endlosschleife bei Verknüpfung ins Leere.
8. `RecSave`: Tausende gleichnamige Funde zählten jedes Mal von vorn, ohne Abbruchmöglichkeit.
9. `RecSave`: 50 MB Reserve wird jetzt auch während des Schreibens eingehalten.
10. `RecSession`: Verschwundener Datenträger blieb bis „Suche schließen“ belegt; wird jetzt sofort freigegeben.
11. `RecSessionControl`: Abbrechen genau beim Fertigwerden des Öffnens ließ die Quelle offen (22 bis 49 von 20.000 Versuchen).
12. `RecSessionControl`: Doppeltes Antippen startete zwei Suchen, die erste ließ sich nicht mehr abbrechen.
13. `RecSessionControl`/`RecoverUiResults`: verborgener Zielordner wurde genannt.
14. `RecoverUiTexts`: Hinweis auf vorhandene Dateien in der gründlichen Suche.

## Nur auf echtem Gerät oder in der CI zu klären
- CI: `RecControlTest` lief nur mit Attrappen statt Robolectric; `RecoverUiResults.kt` ist nach der Änderung nicht übersetzt;
  `RecLeftoversTest` lief hier nicht.
- Echter Stick, Kartenleser, UAS-Gerät, Abziehen mitten im Lesen, Erlaubnisfrage, Auswerfen, `su`, Shizuku.
- Lange Suche bei ausgeschaltetem Bildschirm: Der Vordergrunddienst hält keinen WakeLock, Android könnte die Suche anhalten.
- Von Windows, Android oder Kameras gelöschte Dateien (hier nur mtools und exfat-fuse).
