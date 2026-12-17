package app.orbitly

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/**
 * Unsichtbare Activity für die Spracheingabe. Nutzt die Spracherkennung des Systems (meist Google),
 * deshalb braucht die App selbst keine Mikrofonberechtigung. Das Ergebnis erscheint im Textfenster.
 */
class VoiceInputActivity : ComponentActivity() {

    private val launcher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val spoken = if (result.resultCode == RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        } else {
            null
        }
        if (!spoken.isNullOrBlank()) {
            OverlayService.instance?.showText(spoken, "Gesprochener Text")
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Jetzt sprechen")
        try {
            launcher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Keine Spracherkennung auf diesem Gerät gefunden", Toast.LENGTH_LONG).show()
            finish()
        }
    }
}
