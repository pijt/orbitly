---
name: ziel-spec
description: Vor jedem neuen Feature oder größeren Fix Ziel und Abnahmekriterien kurz festhalten, bevor Code entsteht. Nutzen bei "baue", "füge hinzu", "mach X".
---
# Ziel-Spec (angelehnt an Spec-Driven Development)
1. Schreibe in 3–6 Zeilen: **Ziel**, **Ablauf aus Nutzersicht**, **Abnahme** (was in der CI/Emulator prüfbar ist), **Nicht-Ziele**.
2. Nur Dinge aufnehmen, die Nutzer definiert hat. Lücken als Annahme markieren; bei echter Mehrdeutigkeit eine kurze Frage stellen.
3. Abnahme so formulieren, dass ein Test sie prüft (Unit oder Emulator). Test zuerst anlegen oder zusammen mit dem Code.
4. Dann in kleinen Schritten bauen, jeweils pushen.
