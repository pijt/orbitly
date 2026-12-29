# Runde 17: Gelöschte Dateien binär wiederherstellen

Wunsch: gelöschte Dateien, auch ohne Papierkorb gelöschte, binär wiederherstellen.

## Was technisch geht (gilt auch für alle Texte in der App)
- **USB-Stick, SD-Karte im USB-Leser:** Rohzugriff ohne Root über die USB-Host-API → echte binäre Suche.
- **SD-Karte im Gerät:** Rohzugriff nur mit Root (auch Shizuku mit Root-Start). Ohne Root: in einen USB-Leser stecken.
- **Abbilddatei** (`.img`, `.dd`, `.bin`): immer möglich.
- **Interner Speicher:** Android verschlüsselt je Datei; mit dem Löschen ist der Schlüssel weg. Eine binäre Suche
  findet dort nur Datenrauschen, auch mit Root. Hier nur Reste suchen (System-Papierkorb, versteckte Papierkörbe, Vorschaubilder).
- Überschriebenes ist verloren. Keine Zusage „wird wiederhergestellt“, sondern Einschätzung (`RecQuality`).

## Abnahme
1. Von einem FAT32-/exFAT-Abbild mit gelöschten Dateien werden Name, Größe und Inhalt bytegenau gerettet (Test).
2. Ohne Dateisystem-Eintrag werden gängige Formate am Inhalt erkannt und bytegenau herausgelöst (Test).
3. Auf die durchsuchte Quelle wird nie geschrieben. Das Speicherziel darf nicht auf der Quelle liegen.
4. Unlesbare Sektoren, abgezogener Stick und Abbruch führen weder zu Absturz noch zu Endlosschleife.
5. Auch 128 GB laufen mit festem Speicherbedarf (Puffer, keine ganzen Dateien im RAM), mit Fortschritt und Abbrechen.

## Vertrag
`RecoverModel.kt` steht fest und wird von niemandem geändert. Zusätzlich gelten genau diese Namen:
- R1, `RecCarver.kt`: `class RecCarver(kinds: Set<RecKind> = RecKind.entries.toSet(), skip: List<RecExtent> = emptyList()) : RecScanner`
- R2, `RecFat.kt`: `object RecVolumes { fun list(source: RecBlockSource): List<RecVolume> }`,
  `data class RecVolume(val index: Int, val label: String, val fileSystem: String, val offset: Long, val sizeBytes: Long, val supported: Boolean)`,
  `class RecFatScanner(volume: RecVolume) : RecScanner` (Fundstellen immer ab Anfang der **Quelle**, nicht des Volumes)
- R3, `RecSources.kt`: `object RecSources { fun list(context: Context): List<RecSourceInfo>; fun open(context: Context, info: RecSourceInfo): RecOpenResult; fun imageFile(context: Context, uri: Uri): RecSourceInfo?; fun physicalIdOf(context: Context, path: String): String? }`
- R4, `RecLeftovers.kt`: `object RecLeftovers { fun scan(context: Context, sink: RecSink) }`
- R5, `RecoverActivity.kt`: `class RecoverActivity : ComponentActivity()`, dazu Ablauf, Speichern, Aufgabe

## Regeln
- Kein Android-SDK vorhanden: **kein Gradle, kein git**. Gebaut wird in der CI. Reine Logik möglichst lokal ausführen, falls ein Kotlin-Compiler da ist.
- Nur eigene Dateien; andere Agenten arbeiten gleichzeitig im selben Ordner. Neue Top-Level-Namen mit Präfix `Rec`.
- Hilfsskripte nur in einem eigenen neuen Ordner unter `/tmp/r17-<Nr>/`.
- Fremde Bytes sind nicht vertrauenswürdig: jede Länge, jeder Zeiger, jede Clusterkette wird geprüft (Überlauf, Schleifen, Grenzen).
  Dateinamen vom Datenträger werden vor dem Speichern bereinigt (kein `/`, kein `..`).
- Keine neuen Bibliotheken. Texte deutsch und in Alltagssprache; Maßstäbe aus `r16-auftrag.md` gelten.
- Testdaten im Test selbst erzeugen, keine Binärdateien. Keine persönlichen Daten.
- Notiz `docs/integration/r17-<Nr>.md`, Abschlussbericht höchstens 25 Zeilen, ehrlich: was lief, was ist nur geschrieben.

## Nachtrag: Shizuku als eigene Option (Vorgabe des Nutzers, nicht nur Root)
- Shizuku ohne Root hat die Rechte der ADB-Shell (UID 2000). Damit lesbar: `Android/data` und `Android/media` anderer Apps
  im gemeinsamen Speicher, also auch deren Papierkörbe und Vorschaubilder. Das ist ein echter Mehrwert für die Reste-Suche.
- Blockgeräte (`/dev/block/...`) darf die Shell auf üblichen Geräten nicht lesen. Trotzdem bei eingelegter SD-Karte
  wirklich probieren (kleiner Leseversuch) und nach dem Ergebnis entscheiden, nicht nach der UID. Nichts versprechen.
- R3 stellt bereit: `object RecShell { fun available(): Boolean; fun hasPermission(): Boolean; fun requestPermission(); fun copyTo(path: String, out: java.io.OutputStream, isCancelled: () -> Boolean): Long }`
  (wirft IOException bei Fehlern; nur lesend; Pfade als eigenes Argument, nie in eine Befehlszeile eingesetzt).
- R4 nutzt Shizuku zusätzlich, falls erlaubt, und meldet solche Funde als `RecLocation.ShellPath`.
- R5 zeigt Shizuku als wählbare Option mit Zustand (nicht installiert, läuft nicht, nicht erlaubt, bereit), Nutzen und nächstem Schritt.
