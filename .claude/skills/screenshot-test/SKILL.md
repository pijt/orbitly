---
name: screenshot-test
description: Bei jedem neuen sichtbaren Feature gleich einen Emulator-Test mit Screenshot anlegen, damit die CI die Oberfläche belegt.
---
# Screenshot-Test
1. Neue Seite oder Overlay-Funktion → Testklasse in `app/src/androidTest/java/app/orbitly/`.
2. Starten per `ActivityScenario` bzw. Dienst-Intent; auf erwartete Texte warten (`waitUntil`, `TestUtil.eventually`), nicht auf feste Pausen.
3. Dateien für Tests über `MediaFixtures` erzeugen, keine Binärdateien einchecken.
4. `TestUtil.screenshot("NN_name")` an den aussagekräftigen Stellen; Artefakt `emulator-ergebnisse` enthält sie.
5. Bekannte Android-Grenzen als `@Ignore` mit Begründung markieren, nicht stillschweigend weglassen.
