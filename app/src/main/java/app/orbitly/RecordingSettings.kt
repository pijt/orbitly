package app.orbitly

import android.content.Context

/** Eigene Einstellungen für Serien-Screenshots und Aufnahme-Ton (getrennt von AppSettings). */
object RecordingSettings {
    private const val PREFS = "recording_prefs"

    @Volatile var burstCount: Int = RecordingLogic.DEFAULT_COUNT
        private set

    @Volatile var burstIntervalMs: Long = RecordingLogic.DEFAULT_INTERVAL_MS
        private set

    @Volatile var micAudio: Boolean = false
        private set

    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        burstCount = RecordingLogic.clampCount(p.getInt("burst_count", RecordingLogic.DEFAULT_COUNT))
        burstIntervalMs = RecordingLogic.clampIntervalMs(
            p.getLong("burst_interval_ms", RecordingLogic.DEFAULT_INTERVAL_MS),
        )
        micAudio = p.getBoolean("mic_audio", false)
    }

    fun update(context: Context, count: Int, intervalMs: Long, mic: Boolean) {
        burstCount = RecordingLogic.clampCount(count)
        burstIntervalMs = RecordingLogic.clampIntervalMs(intervalMs)
        micAudio = mic
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("burst_count", burstCount)
            .putLong("burst_interval_ms", burstIntervalMs)
            .putBoolean("mic_audio", micAudio)
            .apply()
    }
}
