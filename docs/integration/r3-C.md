# Paket C (Runde 3) – Wünsche

- **B (BrowserController)**: Pro Tab setzen: `tab.onShowCustom = { v, cb -> customView.value = v; customCallback = cb }`, `tab.onHideCustom = { customView.value = null; customCallback = null }` (bei Tab-Wechsel/Schließen vorher `customCallback?.onCustomViewHidden()`), `tab.onClose = { closeTab(tab) }` (auch für Popup-Tabs aus `openPopup`). Ohne gesetzten `onShowCustom` wird Vollbild-Video abgelehnt (`onCustomViewHidden`), damit die Seite nicht hängt.
- `Downloader.enqueue(...)` hat neuen letzten Parameter `referer: String? = null` (Aufrufer bleiben gültig). `BrowserController.kt:196` und `DownloadReceiverActivity` könnten die Seiten-URL als Referer mitgeben (optional).
- Keine Manifest-/Gradle-Änderungen.
