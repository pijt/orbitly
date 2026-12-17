package app.orbitly

import android.content.Context
import java.io.File

/** Speichert benannte Wiedergabelisten als JSON-Datei. Jede Änderung wird sofort geschrieben. */
class PlaylistStore(private val file: File) {
    constructor(context: Context) : this(File(context.filesDir, "playlists.json"))

    fun load(): List<SavedPlaylist> =
        if (file.isFile) PlaylistStoreLogic.fromJson(file.readText(Charsets.UTF_8)) else emptyList()

    private fun commit(change: PlaylistChange): String? {
        if (change.error == null) {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(PlaylistStoreLogic.toJson(change.lists), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(PlaylistStoreLogic.toJson(change.lists), Charsets.UTF_8)
                tmp.delete()
            }
        }
        return change.error
    }

    /** null = gespeichert, sonst Fehlermeldung. */
    fun save(name: String, paths: List<String>): String? = commit(PlaylistStoreLogic.save(load(), name, paths))

    fun rename(oldName: String, newName: String): String? = commit(PlaylistStoreLogic.rename(load(), oldName, newName))

    fun delete(name: String) {
        commit(PlaylistChange(PlaylistStoreLogic.delete(load(), name)))
    }
}
