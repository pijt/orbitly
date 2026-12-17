package app.orbitly

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Einstiegs-Activities der Teil-Apps. Die Klasse wird per Name aufgelöst (ComponentName), damit
 * dieser Code nicht von GalleryHomeActivity/MusicHomeActivity zur Kompilierzeit abhängt.
 */
enum class AppTarget(val className: String, val label: String) {
    VIDEO_PLAYER("app.orbitly.PlayerHomeActivity", "Videoplayer"),
    FILE_MANAGER("app.orbitly.FileManagerActivity", "Dateimanager"),
    GALLERY("app.orbitly.GalleryHomeActivity", "Galerie"),
    MUSIC_PLAYER("app.orbitly.MusicHomeActivity", "Musikplayer"),
}

/** Reine Zuordnung Aktion → Ziel (ohne Android, getestet in AppLaunchTest). */
object AppLaunchLogic {
    fun targetFor(action: GestureAction): AppTarget? = when (action) {
        GestureAction.OPEN_VIDEO_PLAYER -> AppTarget.VIDEO_PLAYER
        GestureAction.OPEN_FILE_MANAGER -> AppTarget.FILE_MANAGER
        GestureAction.OPEN_GALLERY -> AppTarget.GALLERY
        GestureAction.OPEN_MUSIC_PLAYER -> AppTarget.MUSIC_PLAYER
        else -> null
    }

    fun failureMessage(target: AppTarget): String = "${target.label} konnte nicht geöffnet werden"
}

object AppLaunch {
    fun intent(context: Context, target: AppTarget): Intent =
        Intent().setComponent(ComponentName(context.packageName, target.className))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Startet das Ziel; false, wenn die Activity fehlt oder der Start scheitert. */
    fun open(context: Context, target: AppTarget): Boolean =
        try {
            context.startActivity(intent(context = context, target = target))
            true
        } catch (e: Exception) {
            false
        }
}
