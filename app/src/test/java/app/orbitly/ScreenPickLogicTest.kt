package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenPickLogicTest {
    private fun t(kind: ScreenPickKind, l: Int, tp: Int, r: Int, b: Int, text: String = "") =
        ScreenPickTarget(kind, l, tp, r, b, text)

    private val img = t(ScreenPickKind.IMAGE, 100, 100, 300, 300)
    private val txt = t(ScreenPickKind.TEXT, 0, 500, 400, 540, "Hallo")

    @Test fun shouldStartNeedsEnabledNoHandwritingNoAssignedSwipe() {
        assertTrue(ScreenPickLogic.shouldStart(true, false, false))
        assertFalse(ScreenPickLogic.shouldStart(false, false, false))
        assertFalse(ScreenPickLogic.shouldStart(true, true, false))
        assertFalse(ScreenPickLogic.shouldStart(true, false, true))
    }

    @Test fun classify() {
        assertEquals(ScreenPickKind.IMAGE, ScreenPickLogic.classify("android.widget.ImageView", "", "", false))
        assertEquals(ScreenPickKind.TEXT, ScreenPickLogic.classify("android.widget.TextView", "Hi", "", true))
        assertEquals(ScreenPickKind.IMAGE, ScreenPickLogic.classify("android.view.View", "", "Logo", true))
        assertNull(ScreenPickLogic.classify("android.view.View", "", "Logo", false))
        assertNull(ScreenPickLogic.classify("android.view.View", "", "", true))
    }

    @Test fun chooseSmallestContaining() {
        val big = t(ScreenPickKind.TEXT, 0, 0, 1000, 1000, "x")
        assertEquals(img, ScreenPickLogic.chooseTarget(listOf(big, img), 150f, 150f))
        assertEquals(big, ScreenPickLogic.chooseTarget(listOf(big, img), 500f, 500f))
        assertNull(ScreenPickLogic.chooseTarget(listOf(img), 10f, 10f))
    }

    @Test fun chooseTieTakesLast() {
        val a = t(ScreenPickKind.TEXT, 0, 0, 10, 10, "a")
        val b = t(ScreenPickKind.IMAGE, 0, 0, 10, 10)
        assertEquals(b, ScreenPickLogic.chooseTarget(listOf(a, b), 5f, 5f))
    }

    @Test fun ocrLineJoinsNeighboursOnly() {
        val w1 = t(ScreenPickKind.TEXT, 10, 100, 60, 130, "Eins")
        val w2 = t(ScreenPickKind.TEXT, 70, 100, 120, 130, "Zwei")
        val far = t(ScreenPickKind.TEXT, 600, 100, 650, 130, "Weit")
        val other = t(ScreenPickKind.TEXT, 10, 200, 60, 230, "Unten")
        val line = ScreenPickLogic.ocrLineAt(listOf(w1, w2, far, other), 20f, 110f)
        assertNotNull(line)
        assertEquals("Eins Zwei", line!!.text)
        assertEquals(10, line.left)
        assertEquals(120, line.right)
        assertNull(ScreenPickLogic.ocrLineAt(listOf(w1), 500f, 500f))
    }

    @Test fun menus() {
        assertEquals(
            listOf(ScreenPickMenuItem.COPY_TEXT, ScreenPickMenuItem.SHARE_TEXT, ScreenPickMenuItem.SEARCH, ScreenPickMenuItem.MORE),
            ScreenPickLogic.menuFor(ScreenPickKind.TEXT),
        )
        assertEquals(4, ScreenPickLogic.menuFor(ScreenPickKind.IMAGE).size)
        assertEquals(ScreenPickMenuItem.AS_SCREENSHOT, ScreenPickLogic.menuFor(ScreenPickKind.IMAGE).first())
    }

    @Test fun searchUrlEncodes() {
        assertEquals("https://x.test/?q=a+b%26c", ScreenPickLogic.searchUrl("https://x.test/?q=%s", " a b&c "))
    }

    @Test fun menuPlacement() {
        assertEquals(158, ScreenPickLogic.menuTop(100, 150, 100, 1000, 8))
        assertEquals(792, ScreenPickLogic.menuTop(900, 990, 100, 1000, 8))
        assertEquals(0, ScreenPickLogic.menuLeft(10, 200, 1000))
        assertEquals(800, ScreenPickLogic.menuLeft(990, 200, 1000))
    }

    @Test fun dwellClamp() {
        assertEquals(150, ScreenPickLogic.clampDwellMs(0))
        assertEquals(400, ScreenPickLogic.clampDwellMs(400))
        assertEquals(2000, ScreenPickLogic.clampDwellMs(99999))
    }

    // --- Zustandsmaschine ---

    @Test fun releaseOnTargetShowsMenu() {
        val m = ScreenPickMachine()
        m.start(10f, 10f, null)
        assertEquals(ScreenPickEffect.TARGET_CHANGED, m.move(150f, 150f, img))
        assertEquals(ScreenPickEffect.SHOW_MENU, m.release(150f, 150f))
        assertEquals(img, m.target)
        assertEquals(ScreenPickPhase.MENU, m.phase)
    }

    @Test fun releaseWithoutTargetCancels() {
        val m = ScreenPickMachine()
        m.start(10f, 10f, null)
        assertEquals(ScreenPickEffect.CANCEL, m.release(10f, 10f))
        assertEquals(ScreenPickPhase.ENDED, m.phase)
    }

    @Test fun movingOffTargetClearsIt() {
        val m = ScreenPickMachine()
        m.start(150f, 150f, img)
        assertEquals(ScreenPickEffect.TARGET_CHANGED, m.move(500f, 500f, null))
        assertNull(m.target)
        assertEquals(ScreenPickEffect.CANCEL, m.release(500f, 500f))
    }

    @Test fun moveWithoutDwellNeverStartsRegion() {
        val m = ScreenPickMachine(slopPx = 24f)
        m.start(10f, 10f, null)
        assertEquals(ScreenPickEffect.NONE, m.move(300f, 300f, null))
        assertEquals(ScreenPickPhase.POINTING, m.phase)
        assertEquals(ScreenPickEffect.CANCEL, m.release(300f, 300f))
    }

    @Test fun dwellThenMoveStartsRegionAtDwellPoint() {
        val m = ScreenPickMachine(slopPx = 24f)
        m.start(10f, 10f, null)
        m.move(200f, 200f, null)
        assertTrue(m.needsDwellTimer())
        assertTrue(m.dwellElapsed())
        assertEquals(200f, m.anchorX, 0f)
        assertEquals(200f, m.anchorY, 0f)
        assertEquals(ScreenPickEffect.NONE, m.move(210f, 205f, null))
        assertEquals(ScreenPickEffect.BEGIN_REGION, m.move(260f, 260f, null))
        assertEquals(ScreenPickPhase.REGION, m.phase)
        assertEquals(ScreenPickEffect.UPDATE_REGION, m.move(300f, 300f, null))
        assertEquals(ScreenPickEffect.FINISH_REGION, m.release(320f, 320f))
        assertEquals(200f, m.anchorX, 0f)
    }

    @Test fun dwellThenReleaseWithoutMoveCancels() {
        val m = ScreenPickMachine()
        m.start(10f, 10f, null)
        assertTrue(m.dwellElapsed())
        assertEquals(ScreenPickEffect.CANCEL, m.release(10f, 10f))
    }

    @Test fun dwellNotReachedWithTarget() {
        val m = ScreenPickMachine()
        m.start(150f, 150f, img)
        assertFalse(m.needsDwellTimer())
        assertFalse(m.dwellElapsed())
    }

    @Test fun restMovedOnlyBeyondSlop() {
        val m = ScreenPickMachine(slopPx = 24f)
        m.start(100f, 100f, null)
        m.move(105f, 103f, null)
        assertFalse(m.restMoved)
        m.move(160f, 100f, null)
        assertTrue(m.restMoved)
    }

    @Test fun cancelEndsAndIsIdempotent() {
        val m = ScreenPickMachine()
        assertEquals(ScreenPickEffect.NONE, m.cancel())
        m.start(0f, 0f, null)
        assertEquals(ScreenPickEffect.CANCEL, m.cancel())
        assertEquals(ScreenPickEffect.NONE, m.cancel())
    }
}
