---
name: fehler-analyse
description: Systematische Fehlersuche bei fehlgeschlagener CI oder gemeldetem Fehlverhalten: erst Beleg, dann Hypothese, dann Fix mit Test.
---
# Fehler-Analyse
1. **Reproduzieren/Belegen**: Log, Stacktrace, Logcat, Screenshot lesen. Keine Vermutung ohne Beleg.
2. **Eingrenzen**: Welche Schicht? (Routing/Gesten, Berechtigung, Android-Version, Test selbst falsch?)
3. **Eine Hypothese**, minimal prüfbar (Log-Zeile ergänzen, Test schärfen).
4. **Test schreiben**, der den Fehler zeigt; dann Fix; CI grün.
5. Ergebnis in 2 Sätzen berichten: Ursache, Fix, was weiterhin ungeprüft ist.
