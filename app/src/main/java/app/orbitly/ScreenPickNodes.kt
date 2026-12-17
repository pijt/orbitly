package app.orbitly

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/** Sammelt Knoten der Bedienungshilfe, die einen Punkt enthalten (für den Auswahl-Modus). */
object ScreenPickNodes {
    private const val MAX_DEPTH = 60

    fun collect(node: AccessibilityNodeInfo, x: Int, y: Int, out: MutableList<ScreenPickTarget>, depth: Int = 0) {
        if (depth > MAX_DEPTH || !node.isVisibleToUser || node.isPassword) return
        val r = Rect()
        node.getBoundsInScreen(r)
        val empty = r.width() <= 0 || r.height() <= 0
        // Kinder nur durchsuchen, wenn der Punkt im Knoten liegt (spart Aufrufe an die Bedienungshilfe).
        if (!empty && !r.contains(x, y)) return
        if (!empty) {
            val nodeText = node.text?.toString()?.trim().orEmpty()
            val nodeDesc = node.contentDescription?.toString()?.trim().orEmpty()
            val kind = ScreenPickLogic.classify(
                className = node.className?.toString().orEmpty(),
                text = nodeText,
                description = nodeDesc,
                isLeaf = node.childCount == 0,
            )
            if (kind != null) {
                out.add(
                    ScreenPickTarget(
                        kind = kind,
                        left = r.left,
                        top = r.top,
                        right = r.right,
                        bottom = r.bottom,
                        text = nodeText.ifEmpty { nodeDesc },
                        className = node.className?.toString().orEmpty(),
                    ),
                )
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collect(child, x, y, out, depth + 1)
        }
    }
}
