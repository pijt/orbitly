# r4-G Wünsche

- E/F: `DecoderMode`-Labels (PlayerStore.kt) bleiben unverändert; die Oberfläche nutzt `PlayerHudLogic.decoderLabel/decoderHint`. Das Hint-Text setzt voraus, dass E die Software-Dekoder-Reihenfolge baut (HW_PLUS = Software zuerst, SW = nur Software); sonst Text anpassen.
- Aufrufer von `PlayerControls`: keine Änderung nötig (keine neuen Parameter). Das Tempo-Menü steckt nur noch in der unteren Leiste; der Eintrag „Tempo“ im Schnellmenü entfällt.
