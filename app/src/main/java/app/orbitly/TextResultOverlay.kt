package app.orbitly

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import kotlin.math.min

/** Erkennt Telefonnummern, Adressen und Links in einem Text. */
object TextActions {
    private val phoneRegex = Regex("""\+?\d[\d\s/().-]{5,}\d""")
    private val urlRegex = Regex("""https?://\S+""")
    private val streetRegex = Regex(
        """\p{L}[\p{L}.\s-]*(straße|strasse|str\.|weg|platz|allee|gasse|ring|damm|ufer|chaussee)\s*\d+\s?[a-zA-Z]?""",
        RegexOption.IGNORE_CASE,
    )
    private val zipRegex = Regex("""\b\d{5}\s+\p{L}[\p{L}\s.-]+""")

    fun phone(text: String): String? =
        phoneRegex.find(text)?.value?.trim()?.takeIf { value -> value.count { it.isDigit() } in 6..15 }

    fun url(text: String): String? = urlRegex.find(text)?.value

    /** Straße und Ort als Suchtext für die Karte, oder null. Eine einfache Schätzung für deutsche Adressen. */
    fun address(text: String): String? {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val street = lines.firstOrNull { streetRegex.containsMatchIn(it) }
        val zip = lines.firstOrNull { zipRegex.containsMatchIn(it) }
        val parts = listOfNotNull(street, zip).distinct()
        return if (parts.isEmpty()) null else parts.joinToString(", ")
    }

    /** Markierter Teil von [text]; ohne Markierung (oder nur Leerraum darin) der ganze Text. */
    fun selectedPart(text: String, start: Int, end: Int): String {
        val from = minOf(start, end).coerceIn(0, text.length)
        val to = maxOf(start, end).coerceIn(0, text.length)
        return text.substring(from, to).ifBlank { text }
    }
}

/** Kleines Fenster über allem, das erkannten oder gesprochenen Text anzeigt und Aktionen dazu anbietet. */
class TextResultOverlay(
    private val context: Context,
    private val wm: WindowManager,
    private val title: String,
    private val content: String,
) {
    private var root: View? = null
    private var body: TextView? = null

    /** Der markierte Teil, ohne Markierung alles. */
    private fun chosen(): String {
        val b = body ?: return content
        return TextActions.selectedPart(content, b.selectionStart, b.selectionEnd)
    }

    fun show() {
        val metrics = context.resources.displayMetrics
        val density = metrics.density
        fun dp(v: Int) = (v * density).toInt()

        val panel = BackAwarePanel(context).apply {
            onBack = { dismiss() }
            contentDescription = title
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(16).toFloat()
            }
            setPadding(dp(16), dp(16), dp(16), dp(8))
            elevation = dp(8).toFloat()
            hostsTextSelection = true
        }

        val titleView = TextView(context).apply {
            text = title
            setTextColor(Color.BLACK)
            textSize = 16f
            isAccessibilityHeading = true
            setTypeface(typeface, Typeface.BOLD)
        }
        panel.addView(titleView)

        val bodyView = TextView(context).apply {
            text = content
            setTextColor(Color.BLACK)
            textSize = 15f
            setPadding(0, dp(8), 0, dp(8))
            setTextIsSelectable(true)
        }
        body = bodyView
        val scroll = MaxHeightScrollView(context) { (context.resources.displayMetrics.heightPixels * 0.35f).toInt() }
        scroll.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(
                    TextView(context).apply {
                        text = "Lange auf ein Wort drücken, um nur einen Teil zu nehmen. Ohne Markierung gilt der ganze Text."
                        setTextColor(Color.DKGRAY)
                        textSize = 13f
                        setPadding(0, dp(4), 0, 0)
                    },
                )
                addView(bodyView)
            },
        )
        panel.addView(scroll)

        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions.add("Kopieren" to { copy() })
        actions.add("Teilen" to { share() })
        actions.add("Suchen" to { search() })
        actions.add(
            "Übersetzen" to {
                openUrl(
                    "https://translate.google.com/?sl=auto&tl=" + Locale.getDefault().language +
                        "&op=translate&text=" + Uri.encode(chosen().take(2000)),
                )
            },
        )
        TextActions.phone(content)?.let { number ->
            actions.add("Anrufen" to { openUri(Intent.ACTION_DIAL, "tel:" + Uri.encode(number)) })
        }
        TextActions.address(content)?.let { address ->
            actions.add("Karte" to { openUri(Intent.ACTION_VIEW, "geo:0,0?q=" + Uri.encode(address)) })
        }
        TextActions.url(content)?.let { link ->
            actions.add("Link öffnen" to { openUrl(link) })
        }
        actions.add("Schließen" to { dismiss() })

        // Umbruch nach Platz: lange Beschriftungen bleiben auch schmal und mit großer Schrift ganz lesbar.
        val buttons = ScreenPickFlowLayout(context, dp(4))
        actions.forEach { (label, onClick) ->
            buttons.addView(
                Button(context).apply {
                    text = label
                    isAllCaps = false
                    minHeight = dp(48)
                    minimumHeight = dp(48)
                    setOnClickListener { onClick() }
                },
            )
        }
        // Bei großer Schrift oder im Querformat scrollen die Knöpfe, statt unten aus dem Bild zu laufen.
        panel.addView(
            MaxHeightScrollView(context) { (context.resources.displayMetrics.heightPixels * 0.35f).toInt() }
                .apply { addView(buttons) },
        )

        val params = WindowManager.LayoutParams(
            min((metrics.widthPixels * 0.92f).toInt(), dp(480)),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Fokussierbar, damit die Zurück-Taste das Fenster schließt; Berührungen außerhalb gehen weiter an die App darunter
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
        }

        try {
            wm.addView(panel, params)
            root = panel
            panel.requestFocus()
        } catch (e: RuntimeException) {
            // Überlagerungs-Berechtigung entzogen (SecurityException) oder ungültiges Fenster (BadTokenException)
            root = null
            android.widget.Toast.makeText(
                context,
                "Anzeige nicht möglich: Berechtigung „Über anderen Apps anzeigen“ prüfen.",
                android.widget.Toast.LENGTH_LONG,
            ).show()
        }
    }

    fun dismiss() {
        root?.let { runCatching { wm.removeView(it) } }
        root = null
        body = null
    }

    /** Sucht mit der im Browser eingestellten Suchmaschine. */
    private fun search() {
        BrowserSettings.load(context)
        openUrl(ScreenPickLogic.searchUrl(BrowserSettings.searchTemplate(), chosen()))
    }

    private fun copy() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(title, chosen()))
        Toast.makeText(context, "In die Zwischenablage kopiert", Toast.LENGTH_SHORT).show()
    }

    private fun share() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, chosen())
        }
        try {
            context.startActivity(Intent.createChooser(send, "Text teilen").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            dismiss()
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "Keine App zum Teilen gefunden", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openUrl(url: String) = openUri(Intent.ACTION_VIEW, url)

    private fun openUri(action: String, uri: String) {
        try {
            context.startActivity(Intent(action, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            dismiss()
        } catch (e: Exception) {
            Toast.makeText(context, "Keine App dafür gefunden", Toast.LENGTH_SHORT).show()
        }
    }
}

/** Panel, das die Zurück-Taste abfängt (Fenster ist fokussierbar). */
internal class BackAwarePanel(context: Context) : LinearLayout(context) {
    var onBack: (() -> Unit)? = null

    /** Drehung oder andere Änderung der Anzeige. */
    var onConfigChanged: (() -> Unit)? = null

    /**
     * Textmarkierung in diesem Fenster zulassen. Ein Fenster ohne Activity kann die Android-Leiste zur Markierung
     * nicht zeigen, und ohne sie fehlen auch die Anfasser. Deshalb bekommt das Textfeld hier eine leere Leiste;
     * die Aktionen stehen als Knöpfe im Fenster.
     */
    var hostsTextSelection = false

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun startActionModeForChild(child: View, callback: ActionMode.Callback, type: Int): ActionMode? =
        super.startActionModeForChild(child, callback, type)
            ?: if (hostsTextSelection) SelectionOnlyMode(child, callback) else null

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration?) {
        super.onConfigurationChanged(newConfig)
        onConfigChanged?.invoke()
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.keyCode == android.view.KeyEvent.KEYCODE_BACK) {
            if (event.action == android.view.KeyEvent.ACTION_UP) onBack?.invoke()
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}

/** Markierung ohne sichtbare Leiste: hält nur den Zustand, den das Textfeld für seine Anfasser braucht. */
private class SelectionOnlyMode(
    private val anchor: View,
    private val callback: ActionMode.Callback,
) : ActionMode() {
    private val popup = PopupMenu(anchor.context, anchor)
    private var finished = false

    override fun finish() {
        if (finished) return
        finished = true
        callback.onDestroyActionMode(this)
    }

    override fun getMenu(): Menu = popup.menu
    override fun getMenuInflater(): MenuInflater = popup.menuInflater
    override fun invalidate() = Unit
    override fun setTitle(title: CharSequence?) = Unit
    override fun setTitle(resId: Int) = Unit
    override fun setSubtitle(subtitle: CharSequence?) = Unit
    override fun setSubtitle(resId: Int) = Unit
    override fun setCustomView(view: View?) = Unit
    override fun getTitle(): CharSequence? = null
    override fun getSubtitle(): CharSequence? = null
    override fun getCustomView(): View? = null
}

/** ScrollView, die nicht höher wird als der angegebene Wert (bei jedem Messen neu gefragt, z. B. nach dem Drehen). */
internal class MaxHeightScrollView(context: Context, private val maxHeightPx: () -> Int) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeightPx(), MeasureSpec.AT_MOST))
    }
}
