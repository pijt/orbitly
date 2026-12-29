# Benutzerhandbuch

Orbitly ist ein schwebender Button, der über anderen Apps liegt. Von dort erreichst du Screenshots, Textauswahl, Zwischenablage, Browser, Dateien, Videos, Musik und Bilder.

**Stand:** Runde 15, dazu die Bedien-Verbesserungen aus Runde 16 in den Abschnitten 11, 12 und 14. Beschrieben ist, was im Quellcode steht. Auf einem echten Gerät wurde bisher nichts geprüft; die Funktionen ab Runde 11 sind zum großen Teil auch noch nicht automatisch getestet. Bekannte Lücken stehen in Abschnitt 16. Werte in Klammern sind die Voreinstellung.

## 1. Erster Start
Öffne **Einstellungen › Berechtigungen**. Nicht alles ist Pflicht:

| Erlaubnis | Wofür |
|---|---|
| Über anderen Apps anzeigen | Nötig für Button, Fenster und schwebenden Player |
| Benachrichtigungen | Steuerung der Wiedergabe, Fortschritt von Aufgaben und Downloads |
| Bedienungshilfe | Zurück, Home, Übersicht, App-Wechsel, Schnelleinstellungen; Text vom Bildschirm lesen |
| Bildschirmaufnahme | Screenshots, Aufnahme, Texterkennung. Android fragt beim Start nach |
| Zugriff auf alle Dateien | Dateimanager |
| Bilder, Videos, Audio | Galerie, Medienbibliothek, Musik |
| Shizuku (Zusatz-App, freiwillig) | Apps beenden, gesperrte Ordner, bessere Erkennung der Zwischenablage |

## 2. Einstellungen finden
Die Startseite zeigt Kacheln in vier Gruppen: **Einrichtung**, **Button und Bedienung**, **Apps**, **Allgemein**. Oben kannst du alle Einstellungen durchsuchen. Darunter stehen die zuletzt geöffneten Bereiche. Das Zahnrad ⚙ in Browser, Dateimanager und Zwischenablage führt direkt zum passenden Bereich.

## 3. Die Apps starten
Im App-Menü des Handys gibt es neben Orbitly eigene Symbole: **Orbitly Player** (Videos), **Orbitly Dateien**, **Orbitly Galerie** und **Orbitly Musik**. Alle lassen sich auch über eine Geste oder das Flow-Menü öffnen. In Video, Musik, Galerie und Medienbibliothek wechselst du über **Weitere Apps** zur nächsten.

## 4. Der Button
- **Verschieben:** kurz halten, bis das Handy vibriert, dann ziehen. Am Rand rastet der Button ein.
- **Ruhe:** Nach einigen Sekunden wird er blass und rutscht halb über den Rand.
- **Sofort losziehen:** wählt Inhalte auf dem Bildschirm aus (Abschnitt 6).

Unter **Flow-Button** stellst du ein: Größe 32–96 dp (56), Form (Kreis), Symbol (Punkt), Transparenz (1) und Transparenz in Ruhe (0,4), Zeit bis zur Ruhe (3 Sekunden), Einrasten (an), Position merken (an), Vibration (an), bei Tastatur ausblenden (aus).

## 5. Gesten und Flow-Menü
**Ab Werk:** Tippen = Text auswählen, Doppeltippen = Flow-Menü, lange drücken = Hauptfenster. Wischen ist frei. Auf Wunsch zählt schräges Wischen mit (8 Richtungen, aus).

Jeder Geste kannst du eine Aktion geben, zum Beispiel Zurück, Home, Screenshot, Aufnahme, Zwischenablage oder:
- **Schwebender Player:** startet die zuletzt dort gespielte Liste oder schließt den Player.
- **Screenshot-Serie:** mehrere Bilder nacheinander. Anzahl und Abstand stehen in den Aufnahme-Einstellungen.
- **Videoplayer, Dateimanager, Galerie, Musikplayer öffnen.**

Das **Flow-Menü** zeigt bis zu acht Aktionen rund um den Button. Reihenfolge, Einträge, Größe und Anordnung änderst du im Editor unter **Flow-Button**. Zurück oder Tippen daneben schließt das Menü.

**Zeiten:** Pause beim Doppeltippen (300 ms), Halte-Dauer (400 ms), Wisch-Empfindlichkeit (100 %).

**Handschrift (aus):** Du zeichnest vom Button aus ein Zeichen und löst damit eine Aktion aus. Eigene Zeichen kannst du aufnehmen.

## 6. Auswählen, Screenshot und Aufnahme
### Inhalte beim Ziehen auswählen
1. Zieh den Button sofort los, ohne zu halten. Ein Fadenkreuz folgt dem Finger.
2. Ein Rahmen zeigt, was erkannt ist. Lass los:
   - **Text:** kopieren, teilen oder suchen.
   - **Bild:** als Screenshot nehmen, speichern, kopieren oder teilen.
3. Ist nichts erkannt, halte kurz still, bis ein Ring erscheint, und zieh weiter: So wählst du einen **Bereich**. Nach dem Loslassen kannst du ihn speichern, teilen, in die Zwischenablage legen, zuschneiden oder den Text darin erkennen. Tust du nichts, wird er nach 6 Sekunden gespeichert.

✕ oder Tippen daneben bricht ab. Eine Richtung, der du eine Wischgeste gegeben hast, behält diese Geste. Ist die Handschrift an, gibt es das Auswählen beim Ziehen nicht. Ausschalten: **Gesten › Beim Ziehen Inhalte auswählen**.

### Screenshot und Aufnahme
Es gibt Screenshots vom ganzen Bildschirm, von einem Bereich, als langes Bild und als Serie. Bilder liegen in **Bilder/Orbitly**. Aufnahmen gehen für den ganzen Bildschirm oder einen Bereich, auf Wunsch mit Mikrofon. Der Ton anderer Apps wird nicht aufgenommen. Während der Aufnahme ist der Button ausgeblendet (an); beenden kannst du sie über die Benachrichtigung.

## 7. Fenster
Das Hauptfenster hat die Reiter **Browser** und **Zwischenablage**. Du kannst es an den unteren Ecken in der Größe ändern, zur Kugel verkleinern, auf Vollbild stellen und schließen. Bis zu sechs Fenster sind möglich. Unter **Fenster** stellst du Transparenz (100 %), Andocken (an), Titelleiste (an) und das Merken der Lage (an) ein.

## 8. Videos
### Startansicht
**Fortsetzen** zeigt das letzte Video mit Vorschau und Fortschritt; **Von vorn** beginnt neu. Darunter stehen zuletzt gespielte Videos, die Medienbibliothek und deine Speicher. Musik erscheint hier nicht mehr, sie hat eine eigene App.

Unter **Optionen** (auch in den Player-Einstellungen):
- **Beim Start:** Startansicht zeigen, direkt Medienbibliothek, letztes Video fortsetzen oder direkt eine Datei öffnen.
- **Einhandbedienung (aus):** größere Knöpfe auf der Seite deines Daumens, das Menü liegt unten.

### Beim Abspielen
- Links senkrecht wischen = Helligkeit, rechts = Lautstärke, waagerecht = spulen, zwei Finger = Zoom.
- Doppeltippen links oder rechts springt um die Sprungweite (10 s), in der Mitte pausiert es.
- **A-B-Schleife:** Der erste Druck setzt den Anfang, der zweite das Ende, der dritte schaltet sie aus. Eine Meldung nennt die Zeit. Beim nächsten Titel endet die Schleife.
- Außerdem: Tempo, Seitenverhältnis, Sperre, Schlaf-Timer, Wiederholen, Wiedergabeliste, Bild-in-Bild, schwebendes Fenster und Untertitel (SRT, ASS/SSA, VTT, SUB, SMI) mit Größe, Farbe und Zeitversatz.
- Kapitel erscheinen nur, wenn die Datei sie im ID3-Format enthält.

Wichtige Einstellungen: An letzter Position fortsetzen (an), Hintergrund-Wiedergabe (aus), Am Ende (Nächste Datei), Ausrichtung (Nach Video), Untertitel automatisch laden (an), Bildschirm anlassen (an).

### Medienbibliothek
Zeigt Videos und Audio nach Ordnern, Dateien oder zuletzt. Du kannst suchen, sortieren, ganze Ordner abspielen und Wiedergabelisten anlegen. Mit dem Ordner-Filter legst du fest, welche Ordner erscheinen. Zurück führt aus einem Ordner zur Liste.

### Komprimieren und schneiden
Der Medien-Editor schneidet Videos, verkleinert sie auf eine Qualität oder Zielgröße und verarbeitet mehrere Dateien nacheinander. Das läuft im Hintergrund weiter. Das Original bleibt erhalten.

## 9. Musik
Reiter: **Zuletzt, Titel, Alben, Interpreten, Ordner, Listen**; auch per Wischen. Du kannst suchen und sortieren. Unten zeigt eine kleine Leiste den laufenden Titel mit Zurück, Pause und Vor; Antippen öffnet den Player.

Unter **Optionen**: Startansicht, zufällige Wiedergabe und **Hintergrundwiedergabe**. Ist sie aus, stoppt die Musik beim Verlassen. Wiedergabelisten legst du in der Medienbibliothek an, hier werden sie abgespielt.

## 10. Galerie
Ansichten: **Alben**, **Alle** und **Zuletzt** (die 60 neuesten Aufnahmen); auch per Wischen. Antippen öffnet das Bild, dort blätterst du durch Wischen. Videos öffnen im Videoplayer.

Lange auf ein Bild tippen startet die Auswahl zum Teilen oder Löschen. Vor dem Löschen fragt Orbitly nach, manchmal zusätzlich Android. **Optionen** legt die Startansicht fest und zeigt auf Wunsch versteckte Ordner; das gilt auch für die Medienbibliothek.

## 11. Dateien
### Start und Startseite
Unter **Dateien › Startverhalten** wählst du, was sich öffnet: **Zuletzt besuchter Ordner** (Standard), **Start-Ordner** oder **Startseite**. Die Startseite zeigt Favoriten, Speicherorte, Zuletzt und Schnellzugriffe. Du erreichst sie auch über **Start**.

### Bewegen
Die Leiste oben hat **◀** zurück, **▶** vor, **▲** einen Ordner höher, **✎** Pfad eintippen und **⌄** Schnellsprung zu Speichern, Favoriten und zuletzt besuchten Ordnern. Lange auf den Pfad tippen kopiert ihn. Beim Zurückgehen steht die Liste wieder dort, wo du warst. Die wichtigsten Knöpfe liegen unten.

### Arbeiten mit Dateien
- Kopieren, verschieben, umbenennen, packen, entpacken und teilen. Große Aufgaben laufen im Hintergrund. Vieles lässt sich **rückgängig** machen.
- Gelöschtes landet im **Papierkorb** (an). Ohne Papierkorb ist es sofort weg.
- Sortieren nach Name, Datum, Größe, Typ und mehr, auch in mehreren Stufen.
- **Duplikate finden** sucht gleiche oder ähnliche Dateien. Gelöscht wird nur, was du selbst markierst.
- **Netzwerk:** FTP und WebDAV. FTP und WebDAV über http sind nicht verschlüsselt.
- **Android/data und Android/obb** gehen nur mit Shizuku.

### Texteditor
- Die Zeile unter der Knopfleiste sagt, ob etwas **geändert und noch nicht gespeichert** ist. Beim Schließen fragt der Editor nach.
- **Rückgängig** und **Wiederherstellen** gehen schrittweise. **Suchen** findet, ersetzt und springt zu einer Zeile.
- **A−/A+** ändert die Schriftgröße, **Umbruch** bricht lange Zeilen um.
- Passen neue Zeichen (zum Beispiel ein Emoji) nicht zum Format einer alten Datei, bietet der Editor UTF-8 an, damit nichts verloren geht.
- Ab 1 MB warnt er, weil es langsam werden kann. Dateien ab 5 MB öffnet er nicht.
- Geteilter Text gehört zu keiner Datei und lässt sich nicht speichern. Kopiere ihn, wenn du ihn behalten willst.

### Bilder und PDF ansehen
Zoom, Drehen, Bildinfo und Diashow für Bilder; Zoom und Seitensprung für PDF.

### Gelöschte Dateien wiederherstellen

Du findest die Funktion im Dateimanager auf der Startseite unter „Gelöschte Dateien wiederherstellen“.

**Zuerst:** Benutze den Datenträger nicht weiter und speichere nichts darauf. Jede neue Datei kann gelöschte endgültig überschreiben.

**Was wo geht**

| Speicher | Möglichkeiten |
|---|---|
| USB-Stick, SD-Karte im USB-Kartenleser | Gute Chancen, solange nichts überschrieben wurde. Root ist nicht nötig. |
| SD-Karte im Gerät | Meist nur mit Root. Orbitly probiert es aus und nennt sonst den Grund. Ohne Root: Karte in einen USB-Kartenleser stecken. |
| Abbilddatei (.img, .dd, .bin) | Immer durchsuchbar. |
| Interner Speicher | Nur Reste aus Papierkörben und Vorschaubilder. Android verschlüsselt jede Datei einzeln und wirft beim Löschen den Schlüssel weg. Daran ändern auch Root und Shizuku nichts. |

**Reste auf diesem Gerät suchen**
1. Erlaube „Zugriff auf alle Dateien“, falls Orbitly danach fragt.
2. Wenn du magst, richte Shizuku ein. Dann schaut die Suche auch in die Ordner anderer Apps unter Android/data. Die Seite zeigt, ob
   Shizuku fehlt, nicht läuft, noch nicht erlaubt oder bereit ist, und bietet den nächsten Schritt an. Ist es bereit, steht
   „Mit Shizuku suchen“ auf an; du kannst es ausschalten. Ohne Shizuku geht die Suche auch.
3. Tippe auf „Reste auf diesem Gerät suchen“.

**USB-Stick, SD-Karte oder Abbild durchsuchen**
1. Stecke den Datenträger an und tippe auf „USB-Stick oder SD-Karte durchsuchen“, oder wähle „Abbilddatei öffnen“.
2. Bei USB: Wirf den Speicher in den Android-Einstellungen unter „Speicher“ aus, lass ihn eingesteckt und tippe auf
   „Ist ausgeworfen, weiter“. Sonst können Daten verloren gehen, die Android gerade noch schreibt.
3. Erlaube den Zugriff, wenn Android fragt.
4. Wähle die Arten von Dateien und dann:
   - **Schnell suchen** findet gelöschte Einträge, meist mit Namen und Ordner.
   - **Gründlich suchen** liest zusätzlich den ganzen Datenträger und erkennt Dateien am Inhalt, dann ohne Namen. Bei großen
     Datenträgern kann das Stunden dauern. Dabei erscheinen auch Dateien, die noch vorhanden sind.

Die Suche läuft weiter, wenn du die Seite verlässt. Brichst du sie ab, bleiben die bisherigen Funde nutzbar.

**Funde speichern**
1. Filtere nach Art und Einschätzung und wähle einzelne oder alle angezeigten Funde aus.
2. Tippe auf „Speichern“. Vorgabe ist Downloads/Orbitly-Wiederhergestellt mit Datum und Uhrzeit; „Anderer Ordner …“ ändert das Ziel.
   Ein Ordner auf dem durchsuchten Datenträger wird abgelehnt.
3. Der Bericht nennt gerettete, unvollständige und fehlgeschlagene Dateien. „Ordner öffnen“ zeigt sie.

„Vermutlich vollständig“ ist eine Einschätzung, keine Garantie. Öffne die geretteten Dateien und prüfe sie, bevor du den
Datenträger wieder benutzt.
Vorhandene Dateien überschreibt Orbitly nie, und auf den durchsuchten Datenträger schreibt es nichts.
Tippe am Ende auf „Suche schließen“. Andere Apps sehen einen USB-Speicher erst wieder, wenn du ihn abziehst und neu einsteckst.

## 12. Zwischenablage
Der Verlauf sammelt kopierte Texte, solange der Button läuft. Antippen kopiert einen Eintrag erneut. **Anheften** schützt ihn vor „Alles löschen“ und dem automatischen Löschen.

- **Suchen und filtern:** Alle, Angeheftet, Heute, 7 Tage. Bei mehreren Suchwörtern müssen alle vorkommen.
- **Löschen** und **Alles löschen** fragen vorher nach. „Alles löschen“ trifft auch Einträge, die Suche oder Filter gerade nicht zeigen. Angeheftete bleiben.
- **Optionen:** Aufbewahrung (aus), Hintergrund-Erkennung über Shizuku (aus) und Apps ausnehmen. Würde eine kürzere Aufbewahrung sofort etwas löschen, wirst du gefragt.
- Texte, die eine App als vertraulich kennzeichnet (etwa ein Passwortmanager), werden nicht gespeichert.

Android lässt Apps im Hintergrund die Zwischenablage nicht lesen. Fehlt etwas, tippe auf **Jetzt übernehmen**.

## 13. Browser
- **Tabs**, Lesezeichen, Verlauf, Suche auf der Seite, Desktop-Ansicht und Textgröße je Tab (50–300 %).
- **Werbeblocker** (an), Drittanbieter-Cookies (aus), Suchmaschine (DuckDuckGo), Startseite.
- Will eine Seite Kamera, Mikrofon oder Standort, wirst du jedes Mal gefragt.
- **Downloads** landen in **Downloads/Orbitly** oder einem Ordner deiner Wahl. Auch unverschlüsselte Video-Streams (m3u8) lassen sich laden, Live-Streams und geschützte nicht.
- **Leisten:** kompakt (an), beim Scrollen ausblenden (an), Vollbild beim Lesen (aus).

## 14. Privater Bereich, Ausblenden und Vergessen
Der private Bereich trennt Verläufe und blendet Ordner, Dateien und Webseiten im normalen Betrieb aus. Du öffnest ihn mit der Aktion **Privaten Bereich öffnen**, die du einer Geste oder dem Flow-Menü geben kannst.

### Was er tut und was nicht
| Das tut er | Das tut er nicht |
|---|---|
| Ausgeblendetes erscheint in Orbitly nicht in Listen, Suche und Verläufen | Dateien verschlüsseln, verschieben oder mit Passwort sichern |
| Eigener Verlauf für Videos, Musik, Dateien und Browser | Dateien vor anderen Apps oder einem angeschlossenen Computer verbergen |
| Kopierten Text nicht im Verlauf aufzeichnen | Namen in Benachrichtigungen zu Downloads, Kopieren und anderen Aufgaben verbergen |
| Ab Android 13 kein Vorschaubild in der Übersicht der letzten Apps | Ordner auf Netzlaufwerken ausblenden |

**Wer das Handy entsperrt in der Hand hat, kommt an die Dateien.** Für wirklich Vertrauliches nimm eine verschlüsselte Ablage.

Der Privat-Modus bleibt an, bis du **Privat-Modus beenden** tippst oder Orbitly neu startet. Schließe private Browser-Tabs vorher selbst (siehe Abschnitt 16).

### Was ausgeblendet wird
- **Private Ordner** samt Unterordnern. Im Privat-Modus geht das auch im Dateimanager über **Als privat markieren**.
- **Einzelne Dateien.** Nach Umbenennen oder Verschieben gilt die Regel nicht mehr.
- **Dateinamen-Muster:**

| Muster | Trifft |
|---|---|
| `geheim` | alles mit „geheim“ im Namen |
| `.mkv` | alles, was auf .mkv endet |
| `Urlaub*.jpg` | Urlaub1.jpg, Urlaub-Strand.jpg … |
| `*` | **alles** – Orbitly warnt und fragt nach |

- **Webseiten:** `beispiel.de` gilt auch für www.beispiel.de.

**Entfernen** löscht nur die Regel, nie die Datei.

### Vergessen und Verlauf löschen
| Aktion | Löscht | Lässt stehen |
|---|---|---|
| **Jetzt vergessen** | Einträge zu Ausgeblendetem in den **normalen** Verläufen: zuletzt gespielt, Positionen, Meistgenutzt, zuletzt geöffnete Dateien und Ordner, Browser, Zwischenablage | Dateien, Lesezeichen, alle übrigen Einträge, den privaten Verlauf |
| **Beim Verlassen automatisch vergessen** (an) | dasselbe, beim Beenden des Privat-Modus und bei jedem Start | wie oben |
| **Privaten Verlauf löschen** | den gesamten **privaten** Verlauf | Dateien, Regeln, private Lesezeichen, den normalen Verlauf |

Beide Knöpfe fragen vorher nach. Rückgängig geht es nicht.

## 15. Aussehen und Sicherung
**Aussehen:** System, Hell oder Dunkel; Akzentfarbe Blau, Grün, Orange oder Violett.

**Sicherung:** **Sichern** schreibt alle Einstellungen in eine Datei, **Wiederherstellen** liest sie ein und überschreibt die jetzigen. Die Werte gelten sofort, offene Fenster übernehmen manches erst beim nächsten Öffnen. Passwörter für Netzwerk-Verbindungen musst du neu eingeben. **Achtung:** Die Datei ist lesbar und kann auch private Ordner, Regeln und Verläufe enthalten. Bewahre sie entsprechend auf.

## 16. Bekannte Grenzen
- Auf einem echten Gerät ist nichts geprüft.
- Bis Android 12 kann die Übersicht der letzten Apps ein Vorschaubild privater Seiten zeigen.
- **Wiederherstellung:** Zerstückelte Dateien lassen sich oft nicht heil zurückholen. Mit einem echten USB-Stick ist die Funktion noch nicht geprüft.
- Der Bereich beim Ziehen lässt sich nur auf leerer Fläche beginnen, nicht über erkanntem Text oder Bild.
- Der Browser erlaubt unverschlüsselte Seiten (http). Was du dort eingibst, kann mitgelesen werden.
- Nicht vorhanden: SMB, SFTP, SSH, 7z/RAR, DTS-/AC3-Ton, Ton anderer Apps in Aufnahmen, Kapitel aus MKV/MP4.

## 17. Wenn etwas nicht klappt
| Problem | Das hilft |
|---|---|
| Der Button erscheint nicht | Erlaubnis „Über anderen Apps anzeigen“ prüfen, Button neu starten |
| Zurück, Home oder Übersicht tun nichts | Bedienungshilfe einschalten |
| Das Flow-Menü öffnet sich nicht | Unter **Gesten** auf „Empfohlene Belegung“ tippen |
| Auswählen beim Ziehen startet nicht | Ist die Richtung mit einer Wischgeste belegt oder die Handschrift an? |
| Dateien, Bilder oder Musik fehlen | Zugriff erlauben; Ordner-Filter und Ausblende-Regeln prüfen |
| Kopierter Text fehlt | „Jetzt übernehmen“ tippen; im Privat-Modus wird nichts aufgezeichnet |
| Musik stoppt beim Verlassen | Hintergrundwiedergabe einschalten |
