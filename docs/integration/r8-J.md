# r8-J (Ähnlichkeits-Engine)

Keine Manifest-Änderungen, keine neuen Bibliotheken. Alles liegt in `SimilarImages.kt`, `SimilarVideos.kt`, `SimilarFinder.kt`
(und zwei kleinen Ergänzungen in `DuplicateFinderLogic.kt`: `looseText`, `nameSimilarity`).

API für `DuplicateFinderUi.kt` (Agent I):
- `SimilarFinder.images(paths, minPercent = 90, onProgress, isCancelled)`
- `SimilarFinder.videos(paths, mode: VideoMode, subclip, minPercent = 70, onProgress, isCancelled)`
- `SimilarFinder.audio(paths, durationToleranceSec = 2, onProgress, isCancelled)`
- Ergebnis `SimilarGroup(paths, percent, offsetsSec)`; bei Abbruch (`isCancelled() == true`) kommt eine leere Liste.
- `onProgress` kommt aus Hintergrund-Threads (bei Fotos auch gleichzeitig aus bis zu 3), die UI muss selbst auf den Hauptthread wechseln bzw. State thread-sicher setzen.
- Suspend-Funktionen im Coroutine-Scope der UI starten; Abbruch des Jobs bricht ebenfalls ab.

Wünsche an fremde Dateien:
- `DupSimilarLogic.kt`: `DupFrameMode` entspricht `VideoMode` (FIXED/MINUTES). Die UI muss selbst umsetzen: `DupFrameMode.FIXED -> VideoMode.FIXED`, `MINUTES -> VideoMode.MINUTES`.
- `DupResultGroup.offsetsSec` (Pfad -> Sekunde im längeren Video) passt zu `SimilarGroup.offsetsSec` und kann direkt übernommen werden.
- Hinweis für die UI-Beschriftung: Mit "Ausschnitt" wird immer im 60-s-Raster gesucht (unabhängig von FEST/MINUTEN); der Versatz ist ein Vielfaches von 60 s.
