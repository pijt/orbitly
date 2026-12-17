# r3-P Aufrufwünsche (Dateioperationen)

1. Papierkorb-Ansicht im Dateimanager (M/N): `FileOps.listTrash(StorageLogic.trashDir(volume))` im IO-Thread, dann `TrashDialog(entries, onRestore = FileOps::restore, onPurge = FileOps::purge, onEmpty = { FileOps.emptyTrash(dir) }, onDismiss)` (FileOpsUi.kt). Einstieg z. B. Menüeintrag in den Papierkorb-Orten (`RootKind.PAPIERKORB`) oder in der Auswahlleiste dort.
2. Neu: `deleteTree`/`isSymlink`/`lexists` (internal) für andere Pakete (Q: FileSearch/Größen), die keinen Verzeichnis-Links folgen sollen.
3. Shizuku-Papierkorb (`trashShell`) schreibt `.trashinfo` best effort per `sh -c printf`; ohne Info zeigt `listTrash` den Eintrag mit "Ursprungsort unbekannt".
4. `ShizukuBridge.exec(cmd)` hat jetzt 30 min Zeitgrenze (Ergebnis -2), `exec(cmd, timeoutMs)` neu; interne Aufrufe 60 s.
