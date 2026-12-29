package app.orbitly

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Gemeinsamer Zustand zwischen Service und Startscreen. */
object OverlayBus {
    var running by mutableStateOf(false)
    var capturing by mutableStateOf(false)
    var recording by mutableStateOf(false)

    /** Zuletzt gewählter Reiter, nur als Startwert für neue Fenster: 0 = Browser, 1 = Zwischenablage */
    var windowTab by mutableIntStateOf(0)
}

/** Zustand eines einzelnen Fensters. [number] bleibt gleich, solange das Fenster offen ist. */
class WindowPaneR18(val number: Int, startReiter: Int) {
    var reiter by mutableIntStateOf(startReiter)
        internal set

    /** Tab, den dieses Fenster zuletzt gezeigt hat. */
    internal var page: BrowserTab? = null

    /** Tab, der nur für dieses Fenster angelegt wurde. */
    internal var createdPage: BrowserTab? = null

    val onBrowser: Boolean get() = reiter == 0
}

/**
 * Verteilt den einen Browser auf mehrere Fenster. Eine Webansicht kann nur in einem Fenster hängen und
 * [BrowserController] kennt nur einen aktuellen Tab: Deshalb zeigt genau ein Fenster ([owner]) den Browser, die
 * übrigen merken sich ihren Tab und bieten an, ihn zurückzuholen. Nur auf dem Hauptthread benutzen.
 */
class WindowBrowserShareR18(private val browser: BrowserController) {
    private val panes = mutableListOf<WindowPaneR18>()

    var owner by mutableStateOf<WindowPaneR18?>(null)
        private set

    fun shows(pane: WindowPaneR18): Boolean = pane.onBrowser && owner === pane

    fun hasOwnPage(pane: WindowPaneR18): Boolean = pageOf(pane) != null

    fun open(pane: WindowPaneR18) {
        panes.add(pane)
        if (pane.onBrowser) take(pane)
    }

    /** Reiterwechsel wirkt nur in diesem Fenster; der Browser wird keinem anderen Fenster weggenommen. */
    fun selectReiter(pane: WindowPaneR18, reiter: Int) {
        pane.reiter = reiter
        OverlayBus.windowTab = reiter
        if (pane.onBrowser && owner == null) take(pane)
    }

    /** Browser in dieses Fenster holen, mit dessen eigenem Tab. */
    fun take(pane: WindowPaneR18) {
        if (owner === pane || browser.tabs.isEmpty()) return
        owner?.let { it.page = pageOf(it) }
        // Menüs und Vollbild-Video gehören zur bisherigen Ansicht.
        browser.hideCustomView()
        browser.linkTarget = null
        browser.sheet = 0
        browser.panelOpen = false
        if (browser.findOpen) browser.closeFind()
        val own = pageOf(pane)
        when (WindowShareLogicR18.page(own != null, usedElsewhere(browser.current, pane))) {
            WindowShareLogicR18.Page.OWN -> browser.select(browser.tabs.indexOf(own))
            WindowShareLogicR18.Page.CURRENT -> Unit
            WindowShareLogicR18.Page.NEW -> {
                val before = browser.tabs.size
                browser.newTab()
                // Bei erreichter Höchstzahl meldet der Browser das selbst; dann zeigt das Fenster den aktuellen Tab.
                if (browser.tabs.size > before) pane.createdPage = browser.current
            }
        }
        browser.showBars()
        pane.page = browser.current
        owner = pane
    }

    /** Fenster zu: Der Browser geht an [heir], ein unbenutzter eigener Tab wird geschlossen. */
    fun close(pane: WindowPaneR18, heir: WindowPaneR18?) {
        pane.page = pageOf(pane)
        panes.remove(pane)
        if (owner === pane) {
            owner = null
            if (heir != null) take(heir)
        }
        val created = pane.createdPage?.takeIf { it in browser.tabs } ?: return
        pane.createdPage = null
        val url = created.currentUrl
        val unused = !created.canGoBack && (url.isBlank() || BrowserTexts.sameAddress(url, BrowserSettings.startUrl()))
        if (WindowShareLogicR18.closesPage(unused, usedElsewhere(created, pane), browser.tabs.size)) {
            browser.closeTab(created)
        }
    }

    /**
     * Zurück in diesem Fenster; false = nichts mehr zu tun, das Fenster darf sich verkleinern.
     * Bei mehreren Fenstern schließt Zurück keinen Tab: Er könnte zu einem anderen Fenster gehören.
     */
    fun back(pane: WindowPaneR18): Boolean {
        if (!shows(pane) || browser.tabs.isEmpty()) return false
        val asking = browser.jsDialog != null || browser.permissionAsk != null ||
            browser.authAsk != null || browser.clearDialogOpen
        if (!asking && panes.size > 1) {
            val step = BackLogic.next(
                browser.customView != null, browser.linkTarget != null, browser.sheet, browser.panelOpen,
                browser.findOpen, browser.canGoBack, browser.tabs.size,
            )
            if (step == BackStep.CLOSE_TAB) return false
        }
        return browser.handleBack()
    }

    fun title(pane: WindowPaneR18): String = pageOf(pane)?.title.orEmpty()

    fun host(pane: WindowPaneR18): String = pageOf(pane)?.host.orEmpty()

    /** Darf der Inhalt auf Kugel und Vorlesetext nicht erscheinen? */
    fun secret(pane: WindowPaneR18): Boolean =
        PrivateMode.active || (pane.onBrowser && pageOf(pane)?.isPrivate == true)

    private fun pageOf(pane: WindowPaneR18): BrowserTab? =
        (if (owner === pane) browser.tabs.getOrNull(browser.index) else pane.page)?.takeIf { it in browser.tabs }

    private fun usedElsewhere(tab: BrowserTab, pane: WindowPaneR18): Boolean =
        panes.any { it !== pane && pageOf(it) === tab }
}
