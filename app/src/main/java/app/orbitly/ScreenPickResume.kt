package app.orbitly

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast

/**
 * Merkt sich höchstens eine Aktion, bis die Aufnahme-Erlaubnis da ist (ohne Android, testbar).
 *
 * Ablauf: [remember] → [granted] → [poll], bis das erste Bild da und der Erlaubnisdialog weggeblendet ist.
 * [denied] verwirft, [expire] lässt die Merkung nach [askMs] verfallen. Eine neue Merkung ersetzt die alte;
 * die Kennung verhindert, dass eine spätere, andere Erlaubnis eine alte Aktion auslöst.
 */
class ScreenPickResumeState<T : Any>(
    val askMs: Long = 60_000L,
    val frameMs: Long = 5_000L,
    val settleMs: Long = 500L,
) {
    enum class Grant { NONE, STARTED, EXPIRED }

    sealed interface Step<out T> {
        /** Nichts vorgemerkt. */
        data object Idle : Step<Nothing>

        /** Weiter warten. */
        data object Wait : Step<Nothing>

        /** Jetzt ausführen; die Merkung ist damit weg. */
        data class Run<T>(val action: T) : Step<T>

        /** Es kam kein Bild; die Merkung ist weg. */
        data object NoImage : Step<Nothing>

        /** Der Bildschirm ist anders gedreht als beim Merken; die Merkung ist weg. */
        data object Rotated : Step<Nothing>
    }

    private var lastId = 0L
    private var id = 0L
    private var action: T? = null
    private var screen: Pair<Int, Int>? = null
    private var askedAt = 0L
    private var grantedAt: Long? = null
    private var readySince: Long? = null

    val hasPending: Boolean get() = action != null

    /** [screen]: Bildschirmgröße, zu der die Aktion gehört (Bereich), oder null, wenn die Drehung egal ist. */
    fun remember(action: T, screen: Pair<Int, Int>?, now: Long): Long {
        clear()
        id = ++lastId
        this.action = action
        this.screen = screen
        askedAt = now
        return id
    }

    fun granted(id: Long, now: Long): Grant {
        if (id == 0L || id != this.id || grantedAt != null) return Grant.NONE
        expire(now)
        if (action == null) {
            clear()
            return Grant.EXPIRED
        }
        grantedAt = now
        return Grant.STARTED
    }

    /** true, wenn dadurch eine vorgemerkte Aktion verworfen wurde. */
    fun denied(id: Long): Boolean {
        if (id == 0L || id != this.id) return false
        val had = action != null
        clear()
        return had
    }

    /** Verwirft die Aktion, wenn die Erlaubnis zu lange ausbleibt. Die Kennung bleibt, damit [granted] es sagen kann. */
    fun expire(now: Long) {
        if (grantedAt == null && now - askedAt >= askMs) action = null
    }

    /** [ready]: Es gibt schon ein Bild des Bildschirms. */
    fun poll(ready: Boolean, screenNow: Pair<Int, Int>, now: Long): Step<T> {
        val a = action ?: return Step.Idle
        val since = grantedAt ?: return Step.Idle
        val rotated = screen != null && screen != screenNow
        if (ready && !rotated) {
            val from = readySince ?: now.also { readySince = it }
            if (now - from >= settleMs) {
                clear()
                return Step.Run(a)
            }
            return Step.Wait
        }
        readySince = null
        if (now - since < frameMs) return Step.Wait
        clear()
        return if (rotated) Step.Rotated else Step.NoImage
    }

    fun clear() {
        id = 0L
        action = null
        screen = null
        grantedAt = null
        readySince = null
    }
}

/**
 * Führt die Aktion nach dem Erlauben der Bildschirmaufnahme von selbst aus.
 * Nur auf dem Hauptthread benutzen.
 */
object ScreenPickResume {
    private const val POLL_MS = 200L

    private val handler = Handler(Looper.getMainLooper())
    private val state = ScreenPickResumeState<() -> Unit>()
    private var hint: Toast? = null

    /** true, solange eine Aktion auf die Erlaubnis oder das erste Bild wartet. */
    val hasPending: Boolean get() = state.hasPending

    private val expireRunnable = Runnable { state.expire(SystemClock.uptimeMillis()) }

    private val pollRunnable = object : Runnable {
        override fun run() {
            val service = OverlayService.instance
            if (service == null) {
                clear()
                return
            }
            val image = CaptureService.instance?.grab()
            image?.recycle()
            val size = ScreenPickWindow.screenSize(service.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
            when (val step = state.poll(image != null, size, SystemClock.uptimeMillis())) {
                ScreenPickResumeState.Step.Idle -> Unit
                ScreenPickResumeState.Step.Wait -> handler.postDelayed(this, POLL_MS)
                is ScreenPickResumeState.Step.Run -> step.action()
                ScreenPickResumeState.Step.NoImage ->
                    say(service, "Es ist kein Bild vom Bildschirm angekommen. Bitte nochmal versuchen.")
                ScreenPickResumeState.Step.Rotated ->
                    say(service, "Der Bildschirm wurde gedreht, der Bereich passt nicht mehr. Bitte neu wählen.")
            }
        }
    }

    /**
     * Merkt [action] vor (null: nur eine frühere Merkung löschen) und zeigt, wozu die Erlaubnis gebraucht wird.
     * Ergebnis: Kennung für [CaptureRequestActivity.EXTRA_RESUME_ID], 0 ohne Merkung.
     */
    fun remember(context: Context, screen: Pair<Int, Int>?, action: (() -> Unit)?): Long {
        clear()
        val id = if (action == null) 0L else state.remember(action, screen, SystemClock.uptimeMillis())
        if (id != 0L) handler.postDelayed(expireRunnable, state.askMs)
        hint = Toast.makeText(
            context,
            "Dafür braucht Orbitly die Erlaubnis zur Bildschirmaufnahme. " +
                if (id != 0L) "Nach dem Erlauben geht es von selbst weiter." else "Bitte erlauben und danach nochmal versuchen.",
            Toast.LENGTH_LONG,
        ).also { it.show() }
        return id
    }

    /** Erlaubnis erteilt: auf das erste Bild warten, dann ausführen. */
    fun granted(context: Context, id: Long) {
        when (state.granted(id, SystemClock.uptimeMillis())) {
            ScreenPickResumeState.Grant.STARTED -> {
                handler.removeCallbacks(expireRunnable)
                // Der Hinweis stünde sonst mit im Bildschirmfoto.
                hint?.cancel()
                hint = null
                handler.removeCallbacks(pollRunnable)
                handler.postDelayed(pollRunnable, POLL_MS)
            }
            ScreenPickResumeState.Grant.EXPIRED ->
                say(context, "Erlaubt. Die gewünschte Aktion ist inzwischen verfallen, bitte nochmal auslösen.")
            ScreenPickResumeState.Grant.NONE -> Unit
        }
    }

    /** Erlaubnis abgelehnt. true, wenn dadurch eine vorgemerkte Aktion verworfen wurde. */
    fun denied(id: Long): Boolean = state.denied(id).also { if (it) handler.removeCallbacks(expireRunnable) }

    /** Alles vergessen (neue Merkung, Dienst beendet). */
    fun clear() {
        handler.removeCallbacks(expireRunnable)
        handler.removeCallbacks(pollRunnable)
        state.clear()
        hint = null
    }

    private fun say(context: Context, text: String) {
        Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
    }
}
