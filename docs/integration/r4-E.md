# r4-E (Player-Kern)
- Manifest (an R): `VideoPlayerActivity` `android:launchMode="singleTop"` (statt `standard`). `onNewIntent` ist umgesetzt: neue Liste ersetzt die laufende, alte Position wird vorher gespeichert.
- Keine Gradle-Wünsche. Keine Signaturen geändert (`PlayerEngine(context, decoder, seekExact)` unverändert; neu: `PlayerEngine.preferSoftware`).
- Hinweis an F: Positions-Schlüssel ist weiter `keyOf(item)` = URI-String; bei neuem Schlüssel (Name+Größe+Dauer) bitte Hilfsfunktion nennen, dann stelle ich `keyOf` um.
