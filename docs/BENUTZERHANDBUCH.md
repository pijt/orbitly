# Benutzerhandbuch

Hinweis: Das Handbuch beschreibt den Stand im Quellcode. **Runde 1 bis 3** sind umgesetzt und in der CI grün (mit „R3“ markiert, wo Runde 3 neu war). **Runde 4** ist umgesetzt und in der CI grün (mit „R4“ markiert, soweit unten genannt). **Runde 5 bis 10** sind geschrieben und integriert (mit „R5“ bis „R10“ markiert); die CI war ab dem Download-Ziel (R9) und in Runde 10 zuletzt **rot**, der letzte grüne Lauf ist „Mehrstufige Sortierung“ (R8). Funktionen aus R5 bis R10 sind höchstens kompiliert und teils per Unit-Test geprüft, **nicht auf dem Gerät**; wo etwas nur geschrieben ist, steht „ungeprüft“. **Nichts wurde auf einem echten Gerät geprüft.** Standardwerte stehen jeweils in Klammern.

## 1. Erster Start und Berechtigungen
Bereich **Berechtigungen**:
- **Über anderen Apps anzeigen** (Overlay): für Flow-Button, Fenster, schwebenden Player.
- **Benachrichtigungen** (für den Dienst; ohne Freigabe zeigt Android 13+ die Player-Benachrichtigung nicht).
- **Bedienungshilfe**: Systemaktionen (Zurück, Home, Übersicht, App-Wechsel, Schnelleinstellungen), Auto-Ausblenden, Bildschirmtext lesen. Ohne sie laufen diese Aktionen nicht.
- **Shizuku-Zugriff**: Apps beenden, erweiterte Dateipfade, Hintergrund-Erkennung der Zwischenablage.
- **Bildschirmaufnahme**: Screenshot, Aufnahme, OCR; Android fragt beim Start des Screenshot-Dienstes.
- **Dateizugriff** (alle Dateien) für den Dateimanager; die Einstellung zeigt den Status und öffnet die Systemseite. **Zugriff auf Videos und Audio** für die Medienbibliothek.

## 2. Aufbau der Einstellungen
Seit R10 zeigt die Startseite **Kacheln** in vier Gruppen, je Kachel Titel und Kurzbeschreibung:
- **Einrichtung:** Berechtigungen (mit „N Berechtigungen fehlen“).
- **Button und Bedienung:** Flow-Button (mit Flow-Menü-Editor), Fenster, Gesten, Zwischenablage.
- **Apps:** Browser, Dateien, Player.
- **Allgemein:** Aussehen, Sicherung.

Oben **Einstellungen durchsuchen**: sucht in Titeln und Stichwörtern der Bereiche (zum Beispiel findet „akzent“ den Bereich Aussehen, „sichern“ den Bereich Sicherung); bei der Suche entfallen die Gruppenüberschriften. Trifft nichts: „Keine Einstellung gefunden.“ Eine Kachel öffnet den Bereich mit **‹ Zurück** oder der Zurück-Taste des Systems zurück zur Übersicht.

In den Bereichen Browser, Dateien, Player, Fenster, Flow-Button und Gesten steht oben ein weiteres Suchfeld **In diesen Einstellungen suchen**; die Einstellungen sind in Gruppen gefasst, die Suche zeigt nur Treffer.

**Sprung aus den Apps:** Ein Einstellungs-Symbol (⚙) bzw. der Menüpunkt „Einstellungen“ öffnet die Einstellungen direkt am passenden Bereich: Browser (Menüleiste, Gruppe Darstellung), Dateimanager (Sortierleiste), Player (Menü), Zwischenablage (oberste Zeile). Ungeprüft: Verhalten, wenn die Einstellungen schon offen sind. Einzelne Untergruppen (Downloads, Werbeblocker, Papierkorb, Dateizugriff, Untertitel, Gesten) werden aus den Apps noch nicht angesprungen. Das Zahnrad in der Fensterkopfzeile öffnet ebenfalls die Einstellungen.

## 3. Flow-Button
Bedienung: Kurz halten (Vibration), dann ziehen verschiebt den Button; er rastet am linken/rechten Rand ein (Andocken); im Leerlauf wird er transparent und ragt teilweise über den Rand. Bei Drehung wird er neu begrenzt und angedockt (R3).

Einstellungen **Flow-Button** (`FlowSettingsPanel`):
| Einstellung | Bereich | Standard |
|---|---|---|
| Größe | 32–96 dp | 56 |
| Form | Kreis, Abgerundet, Quadrat | Kreis |
| Symbol | Punkt, Ring, Plus, Keins | Punkt |
| Transparenz (aktiv) | 0,1–1 | 1 |
| Andocken | an/aus | an |
| Transparenz im Leerlauf | 0,1–1 | 0,4 |
| Leerlaufzeit | ab 500 ms | 3000 ms |
| Anteil über dem Rand im Leerlauf (nur mit Andocken) | 0–0,6 | 0,5 |
| Position merken | an/aus | an |
| Vibration / Dauer | an/aus, ms | an |
| Bei Tastatur ausblenden | an/aus | aus |
Größenänderungen wirken nach Neustart des Buttons. Dazu: Button starten/beenden; Button auf Berechtigungsseiten ausblenden; Screenshot-Dienst, Aufnahme; **Wasserzeichen** (aus); **Screenshot vor dem Speichern bestätigen** (aus); **Button während der Aufnahme ausblenden** (an); **Auto-Ausblenden** (an).

## 4. Flow-Menü
Öffnen über die Geste-Aktion **Flow-Menü öffnen**. Ab Werk: **Doppeltippen** (R3). Ist die Geste „Halten“ mit dem Menü belegt, verschiebt Halten+Ziehen den Button und das Menü öffnet beim Loslassen ohne Bewegung (R4). Das Gleiten zu einem Eintrag in einem Zug (wie bei fooView) ist nicht gebaut (offene Entscheidung). Zurück-Taste oder Tippen außerhalb schließt das Menü.
Editor (Bereich Flow-Button):
- Reihenfolge (**Hoch/Runter**), **Entfernen**, **Eintrag hinzufügen** (höchstens 8, keine Doppelten; „Flow-Menü öffnen“ ist als Eintrag nicht wählbar, R3).
- **Layout** Automatisch/Fächer/Kreis (Automatisch). **Beschriftung** (an; ist sie aus, zeigt der Eintrag Kurzname oder ersten Buchstaben).
- **Größe** der Einträge 40–96 dp (64), **Radius** 70–200 dp (110) (R3). Farbe folgt der Akzentfarbe.
- **Vorschau**, **Auf Standard zurücksetzen**. Standardeinträge: Text auswählen, Screenshot ganz, Screenshot Bereich, Zwischenablage-Verlauf, Hauptfenster, Home.

## 5. Fenster
Das Hauptfenster hat die Reiter **Browser** und **Zwischenablage**; mehrere Fenster gleichzeitig sind im Code vorgesehen, aber nicht per Test belegt. Größe ändern geht (R4) auch über die untere linke Ecke. Größe per Griff (R3: schmaler Streifen über dem Inhalt), **Minimieren** zur Kugel (Antippen stellt her, Ziehen verschiebt, rastet seitlich ein), **Vollbild**, **Schließen**. Im Browser-Lesemodus oder bei Auto-Ausblenden verschwinden Kopfzeile und Tab-Reihe (R3). Ohne Titelleiste bleibt ein schmaler Streifen oben zum Verschieben/Zurückholen.

Einstellungen **Fenster** (Hilfetexte im Panel; „Auf Standard“ je Bereich, R3):
| Einstellung | Bereich | Standard |
|---|---|---|
| Transparenz | 20–100 % (wirkt live) | 100 % |
| Andocken an Bildschirmrand | an/aus | an |
| Andock-Abstand | 0–80 dp (live) | 24 dp |
| Titelleiste anzeigen | an/aus (wirkt live, R4) | an |
| Größe und Position merken | an/aus | an |
| Gemerkte Fensterlagen löschen | mit Rückfrage | – |
Die Kugel folgt Transparenz und Akzentfarbe. Die Einstellungen gelten für Haupt- und Player-Fenster.

## 6. Gesten
Je Geste eine Aktion. Gesten: Tippen, Doppeltippen, Lange drücken, Wischen in 4 oder 8 Richtungen (**8 Richtungen**: aus).
- **Werksbelegung:** Doppeltippen = Flow-Menü (R3); Tippen und Halten sind belegt wie zuvor. Eine Hinweiszeile erscheint, wenn keine Geste das Flow-Menü auslöst; **Empfohlene Belegung** setzt Tippen = Text auswählen, Doppeltippen = Flow-Menü, Halten = Hauptfenster.
- Aktionen: keine, Hauptfenster, Zurück, Home, Übersicht, App-Wechsel, Schnelleinstellungen (diese fünf brauchen die Bedienungshilfe), Screenshot (ganz/Bereich/lang), Aufnahme, Spracheingabe, Apps beenden (Shizuku), Zwischenablage-Verlauf, Text auswählen, Flow-Menü öffnen.
- **Vorschau (R10):** In den Gesten-Einstellungen gibt es eine Fläche zum Wischen: ein Kreis zeigt den Mindestweg, Sektorlinien die Richtungen, darunter die erkannte Geste mit ihrer Aktion. Die Vorschau bildet nur Tippen und Wischen ab (nicht Halten und Doppeltippen). Schalter für den **Wisch-Tick** (kurzer Vibrationsimpuls, sobald das Wischen erkannt ist; an, wirkt nur bei eingeschalteter Vibration). Ein zweiter Finger verwirft die laufende Geste (Verschieben läuft weiter). Auf dem Gerät/Emulator per Touch ungeprüft; belegt sind nur Logik-Tests.
- Feinabstimmung: **Doppeltipp-Zeit** 150–600 ms (300), **Halte-Zeit** 200–1000 ms (400), **Wisch-Empfindlichkeit** 50–200 % (100); höhere Empfindlichkeit = kürzerer Weg (R3: Schwelle hat keine feste Untergrenze mehr, nie unter dem Touch-Slop).

## 7. Videoplayer
Öffnen aus Dateimanager, Medienbibliothek oder „Öffnen mit“.
- **Gesten:** Wischen am Rand = Helligkeit/Lautstärke, waagerecht = Suchen, Pinch = Zoom, Doppeltippen = links/rechts ±Suchschritt, Mitte Pause (R3: Zoom-Zurücksetzen per Mitte nur, wenn die Doppeltipp-Aktion das nicht belegt). Lautstärke über 100 % bis 200 % (Verstärker, R3).
- **Steuerleiste (R3):** Symbole, MX-Anordnung; Tempo 0,25–8x in feinen Schritten ±0,05; Seitenverhältnis (Einpassen, Füllen, Strecken, Original); Sperre; A-B-Schleife; Schlaf-Timer (laufen auch bei ausgeblendeter Leiste weiter); Zufall/Wiederholen; Playlist-Ansicht (aktuelle Datei markiert, Tippen springt); Dreh-Knopf; Bild-in-Bild (mit Play/Pause-Aktion); Pop-up.
- **Untertitel-Menü:** Spur, Größe, Farbe, Versatz (Schritt 50/100/500 ms), Hintergrund, **Zeichensatz** (UTF-8/UTF-16 erkannt, sonst Windows-1252, wählbar), mehrere gefundene Dateien zur Auswahl, ASS-Kursiv/Fett/Farbe (R3). Formate SRT, ASS/SSA, VTT, SUB, SMI. Der Versatz wird nicht gespeichert.
- **Hintergrund:** Mit „Hintergrund-Wiedergabe“ läuft ein Wiedergabedienst mit Benachrichtigung (Play/Pause/Vor/Zurück) (R3).

**Neu seit R5:**
- **Seitenverhältnis (R5):** zusätzlich 16:9, 4:3, 21:9 (Bild wird darauf gestreckt). **Informationen (R5):** Menüpunkt zeigt Dauer, Video-Codec, Auflösung, Bildrate, Bitraten, Audio-Codec, Kanäle, Abtastrate (nur vorhandene Werte). **Randzone (R5):** in 24 dp am Bildrand starten die Wischgesten nicht (Systemgesten).
- **Kapitel (R10):** Bei vorhandenen Kapiteln erscheint im Menü „Kapitel (N)“, Antippen springt dorthin. Nur ID3-Kapitel (zum Beispiel MP3); aus MKV/MP4 liefert der Player keine, dann gibt es keinen Eintrag. Mit echten Dateien ungeprüft.
- **Wiedergabe-Einstellungen (R10):** Menüpunkt mit Fortsetzen, Hintergrund-Wiedergabe, Verhalten am Ende, Sprungweite; Tippen schaltet weiter, die Änderung wirkt sofort. Tempo, Dekoder, Ausrichtung u. a. bleiben in den App-Einstellungen. Das Menü enthält auch einen Sprung in die Einstellungen.
- **Player einzeln starten (R10):** Zweiter Launcher-Eintrag **Orbitly Player**. Die Startansicht bietet **Datei öffnen**, **Medienbibliothek**, **Ordner durchsuchen**, **Ordner und Versteckte** und die Liste **Zuletzt gespielt** (bis 30; ohne Eintrag „Noch nichts abgespielt.“). Auch per „Öffnen mit“ gestartete Medien kommen in die Liste. Eine Datei, die kein Video und kein Audio ist, wird mit einer Meldung abgelehnt. Der Eintrag im Launcher selbst ist nicht per Test belegt.
- **Schnittstellen-Hinweis Playlist (R7):** Sehr lange Listen (ab 51 Einträgen) werden intern per Token übergeben; das ist per Emulator-Test belegt.

Einstellungen **Player** (`PlayerSettingsPanel`):
| Einstellung | Standard |
|---|---|
| Standardtempo | 1,0 |
| Suchschritt (5–60 s, Werte 5/10/15/30/60) | 10 s |
| Gesten gesamt / Helligkeit / Lautstärke / Suchen | an / an / an / an |
| Empfindlichkeit je Geste (0,25–3) | 1,0 |
| Ausrichtung (Automatisch, Quer, Hoch, Nach Video) | Nach Video |
| Fortsetzen | an |
| Hintergrund-Wiedergabe | aus |
| Standard-Seitenverhältnis | Einpassen |
| Bildschirm anlassen | an |
| Untertitel: Größe (0,04/0,0533/0,07/0,09), Farbe, automatisch laden | 0,0533, Weiß, an |
| Doppeltipp-Aktion (links/rechts suchen+Mitte Pause, Wiedergabe/Pause, keine) | links/rechts suchen |
| Lautstärke-Verstärkung (bis 200 %) | 100 % |
| Verhalten am Ende (Nächste Datei, Liste wiederholen, Datei wiederholen, Anhalten) | Nächste Datei |
| Dekoder (Hardware, Hardware+, Software) (R3) | Hardware |
| Helligkeit merken (R3) | aus |
| Seek genau statt Keyframe (R3) | aus (Keyframe) |
Außerdem: **Komprimieren / Schneiden öffnen**, **Medienbibliothek öffnen**, **Ordner und Versteckte (Medienbibliothek)** (R10).
**Komprimieren / Schneiden (R10):** Die Umwandlung läuft als Hintergrund-Aufgabe (Benachrichtigung mit Fortschritt und „Abbrechen“); die Seite darf geschlossen werden. Ungeprüft auf dem Gerät.
Schwebender Player (Pop-up, braucht Overlay-Recht): Pause, Sprung ±10 s, Playlist vor/zurück, Fehleranzeige, Untertitel an/aus, Vollbild, Schließen; Transparenz aus der Fenster-Einstellung (R3).

## 8. Medienbibliothek
Ansichten **Ordner**, **Dateien**, **Zuletzt**; Sortierung Name, Datum, Größe, Dauer; **Stream** zum Öffnen einer URL; Fortschritt und „Neu“. R3: Suchfeld, Vorschaubilder, Auflösung/Größe in der Zeile, Audio/Video trennbar, Liste lädt nach Rückkehr neu; bei dauerhaft abgelehnter Berechtigung Knopf **App-Einstellungen** (ab Android 14 zusätzlicher Hinweis zur teilweisen Auswahl).
- **Ordner durchsuchen (R6):** zeigt Ordner und Medien des Dateisystems; braucht „Zugriff auf alle Dateien“, sonst „Ordner nicht lesbar“. Seit R10 blenden Punkt-Namen standardmäßig aus.
- **Ordner und Versteckte (R10):** Knopf **Filter** in der Bibliothek (auch in der Player-Startansicht und in den Player-Einstellungen). Der Dialog hat die Schalter **Versteckte Dateien/Ordner zeigen** und **.nomedia ignorieren** (beide aus), die Listen **Nur diese Ordner einbeziehen** (leer = alle) und **Diese Ordner ausschließen**, ein Feld „Ordner, z. B. Movies/Urlaub“ mit **Einbeziehen**/**Ausschließen**, **Ordner wählen** und **Aus Bibliothek**. Der Dateisystem-Scan liest ohne „Alle Dateien“ fremde Ordner nicht.
- **Ordner abspielen (R10):** „Abspielen“ je Ordner, „Ordner abspielen“ im geöffneten Ordner und in „Ordner durchsuchen“.

## 9. Dateimanager
- **Quellen:** Lokal, Shizuku, Netzwerk; **Orte** (Wurzel heißt wie der Datenträger, R3), Lesezeichen.
- Tabs (nach Neustart wiederhergestellt, R3), Pfadleiste (langes Tippen kopiert den Pfad), Mehrfachauswahl, **Auswahl umkehren**, Liste/Raster, Kontextmenü (R3: Öffnen mit, Teilen, Lesezeichen, Pfad kopieren, laut Bericht noch in Anbindung). Zurück: Auswahl aufheben, Elternordner, Tab schließen, beenden.
- **Sortierung:** Name, Datum, Größe, Typ (nach Gruppen), Erweiterung, Dauer, Auflösung. „Zuletzt benutzt“ wird getrennt von den Standardwerten gemerkt.
- **Operationen:** Kopieren/Verschieben/Löschen mit Fortschritt, Konflikte, Rückgängig, **Datei-Zwischenablage** über Ordner/Tabs hinweg. R3: Ersetzen sicher (erst `.part`, Ziel bleibt bei Fehler unverändert), persistenter Papierkorb mit Wiederherstellen, Verschieben über Datenträger löscht erst nach Größenvergleich, Symlink-Schleifen werden nicht verfolgt.
- **Archive:** ZIP erstellen/entpacken, TAR/GZ ansehen; R3: Konfliktabfrage, Limit gegen Zip-Bomben (4 GB / 100 000 Einträge), Abbruch, Aufräumen bei Fehler. **Eigenschaften** mit MD5/SHA, **Stapel-Umbenennen**, Suche.
- **Netzwerk:** FTP und WebDAV; Verwaltung mit Neue Verbindung, Prüfen, Ändern, Löschen; Warnung bei Klartext (WebDAV http, FTP); WebDAVS prüft den Hostnamen. R4: Im Netz-Tab Kopieren/Ausschneiden/Einfügen (Hoch-/Herunterladen, Server zu Server über Cache; Ordner werden übersprungen), Neuer Ordner, Umbenennen, Löschen. FTP/WebDAV wurden nie gegen einen echten Server getestet. SMB/SFTP/SSH gibt es nicht.
- **Viewer/Editor:** Bild (Drehen, Zoom), PDF (Zoom, Drehen, Seite), Text bearbeiten; Speichern über Temp-Datei, Warnung ab 5 MB, Ablehnung ab 50 MB, Rückfrage bei ungespeicherten Änderungen (R3). **Öffnen mit** (Chooser, Standard-App merken).

**Neu seit R5 (alle ungeprüft auf dem Gerät):**
- **Versteckte Bereiche (R5):** Android/data und Android/obb erscheinen als Orte über Shizuku (Android 11+ sperrt sie für normale Apps, auch der Systemdialog gibt sie nicht frei). Ohne laufendes Shizuku erklärt der Dateimanager die Schritte; Knöpfe „Shizuku öffnen“/„Berechtigung anfragen“, „Neu prüfen“. Zeile „N versteckte Einträge ausgeblendet“ mit **Zeigen**; Hinweis, wenn ein Ordner `.nomedia` enthält.
- **Orte-Menü:** **Pfad eingeben …**, Schalter für versteckte Dateien (R5) und **Zuletzt geöffnet …** (R10, nur lokal): die letzten 30 geöffneten Dateien (neueste oben), Tippen öffnet, **Ordner** springt in den Ordner, **Liste leeren**. Gemerkt wird nur beim normalen Öffnen aus der Liste, nicht bei „Öffnen mit“ oder aus der Suche; gelöschte Dateien erscheinen nicht.
- **Wiedergabeliste (R7):** ausgewählte Video-/Audiodateien als Liste abspielen (**Abspielen (n)**), im Dialog „Wiedergabeliste“ nach oben/unten schieben, entfernen, auf-/absteigend sortieren.
- **Duplikate finden (R7, R8):** Kriterien ankreuzen, suchen, selbst markieren, dann Aktion; es wird nie automatisch gelöscht. R8: Vorschau, Ähnliche Fotos, Videos (Bildauswahl fest oder nach Minuten; „Ausschnitt“ im 60-s-Raster, Anzeige „beginnt bei m:ss im längeren Video“) und Musik. Mit echten Medien ungeprüft.
- **Sortieren (R8):** Menü **Sortieren** mit den Grundkriterien, **Erweiterte Sortierung** (Ähnlichkeit zur markierten Datei, Name ähnlich, Bitrate, Gleiche Dateien zusammen, Prüfsumme; nur lokal, mit Fortschritt) und **Mehrstufige Sortierung …**: Dialog mit Kriterien in Prioritätsreihenfolge (↑/↓ verschieben, aufsteigend/absteigend, **Entfernen**, **Kriterium hinzufügen**, **Zurücksetzen auf einfache Sortierung**, **Anwenden**); die Kette gilt ab zwei Kriterien, die Sortierleiste zeigt sie dann als „Sortieren: …“.
- **Hintergrund-Aufgaben (R10):** Kopieren/Verschieben, Papierkorb, endgültig Löschen, Entpacken und ZIP laufen lokal als Aufgaben mit Fortschritt, Abbrechen und Benachrichtigung (höchstens 2 gleichzeitig, weitere warten: „Wartet auf einen freien Platz“). Die **Aufgabenliste** unter dem Ladebalken zeigt je Aufgabe Titel, Fortschritt, Text und **Abbrechen**/**Schließen**. Ab Android 13 fragt die App einmal nach Benachrichtigungen; ohne Erlaubnis laufen die Aufgaben ohne Benachrichtigung. Shizuku- und Netz-Wege bleiben beim bisherigen Dienst. Neu: bei Konflikten wird, solange die Seite offen ist, gefragt, sonst nummeriert.
- **Entpacken (R9):** ZIP-Namen mit altem Zeichensatz werden erneut gelesen; eine Datei „x.zip“ ohne ZIP-Inhalt meldet „Die Datei ist kein gültiges ZIP-Archiv oder unvollständig.“ „Entpacken“ erscheint nur für zip, tar, gz, tgz.
- **Viewer/Editor (R10):** Editor mit **A−/A+** (Schrift 8–32, Standard 13, nicht gespeichert); Bildviewer mit **Diashow**-Knopf (nur bei mehr als einem Bild, 3 s, springt am Ende zum ersten Bild; Intervall nicht einstellbar).

Einstellungen **Dateien**:
| Einstellung | Standard |
|---|---|
| Versteckte Dateien zeigen | aus |
| Standardansicht Raster | aus |
| Kachelgröße | 96 |
| Ordner zuerst | an |
| Papierkorb verwenden | an |
| Beim Löschen bestätigen | an |
| Standardsortierung | Name aufsteigend |
| Größen-Einheit (Automatisch, KB, MB, GB) | Automatisch |
| Start-Ordner | leer (Hauptspeicher) |
| Tabs wiederherstellen (R3) | an |
| Infozeile (Größe, Datum, Dauer, Auflösung, Rechte) | siehe Panel |
| Dateien-Zugriff-Status | Knopf zur Systemseite |

## 10. Browser
Einstellungen (alle in `BrowserSettings`):
- **Darstellung:** Textgröße (100 %), **Desktop-Ansicht** (aus), **Suchmaschine** (DuckDuckGo, Google, Bing, Startpage), **Startseite** (leer = Suchmaschine).
- **Leisten & Platz:** **Kompakte Leisten** (an), **Leisten beim Scrollen ausblenden** (an), **Vollbild beim Lesen** (aus), **Tab-Leiste immer anzeigen** (aus). R3: Einblende-Streifen oben, Suchleiste im Leistenblock, Einstellungen überlagern die Seite, Vollbild-Video, Zurück schließt erst Menüs/Suche, dann Seite, dann Tab; `window.close()` schließt Popup-Tabs.
- **Inhalte:** **Werbeblocker** (an), Filterliste aktualisieren, **Übersetzen in** (de). **Datenschutz:** Drittanbieter-Cookies (aus). **Downloads:** `Downloads/Orbitly`, mit Referer und Browser-Kennung.

**Neu seit R5:**
- **Webseiten-Rechte (R5):** Fordert eine Seite Kamera, Mikrofon oder Standort an, fragt der Browser je Anfrage; bei „Erlauben“ fragt danach Android das Laufzeitrecht. Mit einer echten Seite ungeprüft.
- **Tab-Übersicht (R10):** Knopf **Tabs N** in der Schnellzugriff-Zeile; zeigt „Tabs (N)“, je Tab Titel und Adresse (Tippen wählt, **✕** schließt), **Neuer Tab**, **Zurück**. Ohne Vorschaubilder.
- **Schnellzugriff-Zeile (R10):** unter der Werkzeugleiste: Tabs, Suchen, Lesezeichen, Verlauf, Desktop, A−, Prozentanzeige, A+. Sie blendet wie die Leisten aus. Lesezeichen/Verlauf/Suchen schalten per zweitem Tippen wieder zu. Die Suchtaste der Tastatur springt zum nächsten Treffer.
- **Zoom pro Tab (R10):** 50–300 % in 10-%-Schritten (Text-Zoom, kein Pinch-Zoom); Tippen auf die Prozentanzeige setzt auf die Vorgabe der Einstellungen zurück; wird nicht gespeichert. **Desktop** schaltet die Desktop-Ansicht der aktuellen Seite um (lädt neu).
- **Download-Ziel (R9):** In den Browser-Einstellungen Zielordner (leer = Downloads/Orbitly), **Ordner wählen …**, **Standard**, Schalter **Vor jedem Download fragen**. Im Standardordner lädt weiter der System-DownloadManager. Die Download-Liste zeigt den Zielpfad (nur bei file://).
- Auf kleinen Displays kann die zusätzliche Zeile eng werden (ungeprüft).

## 11. Zwischenablage
R4: **Alles löschen** (mit Rückfrage, Angeheftete bleiben), **Anheften**, **Aufbewahrung in Tagen** (aus), **Ausnahme-Apps**; Shizuku-Weg als dauerhafter Logcat-Strom. Der Verlauf zeichnet auf, solange der Button läuft; als sensibel markierte Einträge werden nicht gespeichert; Suche im Verlauf. R10: Filter **Alle**, **Angeheftet**, **Heute**, **7 Tage** (aktiver Filter in Klammern) und die Zeile „N Einträge · M angeheftet“; bei der Suche müssen alle Wörter vorkommen (Groß-/Kleinschreibung egal, auch Umlaute). Schalter **Hintergrund-Erkennung über Shizuku** (aus, R3), mit einem Erklärsatz zur Grenze.

## 12. Aussehen
Modus System/Hell/Dunkel, Akzentfarbe Blau/Grün/Orange/Violett. Die Akzentfarbe gilt für Kugel und Flow-Menü.

## 12a. Sicherung (R6)
Bereich **Sicherung** (Kachel unter „Allgemein“): **Sichern** speichert alle Einstellungen der App in eine JSON-Datei (Vorschlag `orbitly-sicherung-<Datum>.json`), **Wiederherstellen** liest sie wieder ein und überschreibt vorhandene Werte. Danach App und Dienste (schwebender Button) neu starten, weil nicht alle Teile ihre Werte neu laden. Gespeicherte Passwörter der Netzwerk-Verbindungen sind an das Gerät gebunden und müssen neu eingegeben werden. Eine ungültige Datei wird mit einer Meldung abgelehnt. Belegt sind die JSON-Logik (Unit-Test) und der Rundlauf Lesen/Schreiben der Einstellungsdateien (Emulator-Test geschrieben); die Dateiauswahl des Systems wurde nicht per Test bedient.

## 13. Bekannte Grenzen
- **Zwischenablage im Hintergrund:** Android 10+ (auch 14) meldet Änderungen nur Apps mit Fokus (in der CI belegt: der Listener feuert nicht). Ohne Shizuku liest die App nur mit Fokus. Der Shizuku-Weg liest das System-Log nach „Denying clipboard access“ und holt kurz den Fokus; auf echtem Gerät **nicht geprüft** (Meldungstext, Hersteller-Logformat, Start der Activity aus dem Hintergrund unbelegt; eine Änderung ohne lesende Fremd-App erzeugt womöglich keine Zeile).
- **Nichts auf echtem Gerät geprüft;** Emulator-Tests sind Smoke-Tests mit Screenshots.
- Fenster-Zurück (Back-Taste im Fenster), Flow-Menü per Ziehen und mehrere Fenster gleichzeitig: nur Code-Durchsicht.
- **Unverschlüsselter Verkehr (HTTP/Cleartext) ist für die ganze App erlaubt**, nicht nur im Browser. Seiten und Downloads über http sind damit mitlesbar.
- Bewusst nicht umgesetzt: SMB/SFTP/SSH, DTS/AC3-Ton (kein FFmpeg-Dekoder), Player als Dienst, Reader-Modus, 7z/RAR, Handschrift-Gesten, Mehrfach-Screenshots.
- **CI-Stand:** Runde 4 und Runde 5 bis 8 (bis „Mehrstufige Sortierung“) waren grün; ZIP-Entpacker/Download-Ziel (R9) und Runde 10 zuletzt rot (Emulator-Smoke-Test und ein Unit-Test zum Ordnerfilter). Funktionen dieser Runden sind nicht als „geprüft“ zu lesen.
- **R10, bewusst nicht gebaut:** Gleiten zum Menüeintrag im Flow-Menü, Zwei-Fenster-Ansicht im Dateimanager, Kapitel aus MKV/MP4, SMB/SFTP-Clients (nur Schnittstelle).
- Runde 4 in der CI grün, aber nur kompiliert und per Unit-/Emulator-Test geprüft, nicht auf dem Gerät.
- **Halb verdrahtet (R4):** zusammengeführter Papierkorb über alle Datenträger fehlt; die nicht-modale Fortschrittsleiste ist gebaut, aber ungenutzt; Lesezeichen-Import nur aus der Zwischenablage (HTML-Text); Bilder blättern im Viewer nur bei `file://` (kein `EXTRA_SIBLINGS` vom Dateimanager); die Passwort-Prüfung bei Netz-Operationen läuft nur beim Listing; `tab.isSecure` zeigt noch keinen HTTP-Hinweis in der Adressleiste; Auto-Leeren des Papierkorbs nach Tagen wirkt laut Bericht noch nicht.
- Hintergrund-Zwischenablage nur mit Shizuku (Logcat-Strom), auf echtem Gerät ungeprüft. DTS/AC3-Ton fehlt (kein FFmpeg-Dekoder; „Software zuerst“ ändert das nicht).
- Der „Öffnen mit“-Filter für .md/.log greift nur, wenn der URI-Pfad eine Endung hat. Teilen von einer SD-Karte nach der FileProvider-Verengung ist ungeprüft.
- Bild-in-Bild und automatische Untertitel-Suche nicht überall mit `content://` belegt; Untertitel-Versatz wird nicht gespeichert.

## 14. Hilfe bei Problemen
- Aktion tut nichts: Bedienungshilfe aktiv? (nur Systemaktionen)
- Button erscheint nicht: Overlay-Recht prüfen. Wird das Recht entzogen, beendet sich der Dienst mit Hinweis (R3).
- Datei nicht sichtbar: Dateizugriff/Speicherort prüfen.
- Medienbibliothek leer: Zugriff auf Videos und Audio erlauben.
- Flow-Menü nicht erreichbar: Gesten-Einstellungen, „Empfohlene Belegung“.
