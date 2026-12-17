# r4-S Wünsche (OCR/Editor/Overlays)

- OverlayService (Paket A), `ocrWholeScreen`: Skalierung aus der echten Fenstergröße statt `displayMetrics` berechnen, z. B. `OcrGeometry.scale(bitmap.width, windowWidth)`; Fenstergröße = Größe des Overlay-Fensters (Vollbild, `FLAG_LAYOUT_NO_LIMITS`). Bisher: `dm.widthPixels / bitmap.width`.
- OverlayService: beim Beenden des Dienstes einmal `OcrEngine.release()` rufen (schließt den gemeinsamen ML-Kit-Erkenner).
- Keine Manifest- oder Gradle-Änderung nötig (`ScaleAndRotateTransformation` liegt in media3-effect, bereits eingebunden).
