package app.orbitly

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class NetType(val label: String, val defaultPort: Int) {
    FTP("FTP", 21),
    WEBDAV("WebDAV (http)", 80),
    WEBDAVS("WebDAV (https)", 443),
}

/** Gespeicherte Verbindung. Das Passwort steht nie hier, sondern verschlüsselt im [NetConnectionStore]. */
data class NetConnection(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: NetType,
    val host: String,
    val port: Int = type.defaultPort,
    val user: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("type", type.name)
        .put("host", host).put("port", port).put("user", user)

    companion object {
        fun fromJson(o: JSONObject): NetConnection? = runCatching {
            val type = NetType.valueOf(o.getString("type"))
            NetConnection(
                o.getString("id"), o.getString("name"), type,
                o.getString("host"), o.optInt("port", type.defaultPort), o.optString("user", ""),
            )
        }.getOrNull()
    }
}

/** AES-256-GCM mit Schlüssel im Android Keystore (Schlüssel verlässt das Gerät-Keystore nie). */
object NetSecret {
    private const val ALIAS = "orbitly_net"
    private const val IV_LEN = 12

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(c.iv + ct, Base64.NO_WRAP)
    }

    fun decrypt(stored: String): String? = runCatching {
        val raw = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, IV_LEN)))
        String(c.doFinal(raw, IV_LEN, raw.size - IV_LEN), Charsets.UTF_8)
    }.getOrNull()
}

/** Verbindungsverwaltung. Schlüssel in den SharedPreferences tragen das Präfix `net_`. */
class NetConnectionStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("orbitly_net", Context.MODE_PRIVATE)

    fun list(): List<NetConnection> {
        val arr = runCatching { JSONArray(prefs.getString(KEY_LIST, "[]")) }.getOrDefault(JSONArray())
        return (0 until arr.length()).mapNotNull { NetConnection.fromJson(arr.getJSONObject(it)) }
    }

    fun get(id: String): NetConnection? = list().firstOrNull { it.id == id }

    /** Speichert neu oder ersetzt (gleiche id). Passwort null = unverändert lassen. */
    fun save(conn: NetConnection, password: String? = null) {
        val all = list().filter { it.id != conn.id } + conn
        val arr = JSONArray().also { a -> all.forEach { a.put(it.toJson()) } }
        val ed = prefs.edit().putString(KEY_LIST, arr.toString())
        if (password != null) ed.putString(KEY_PW + conn.id, NetSecret.encrypt(password))
        ed.apply()
    }

    fun delete(id: String) {
        val arr = JSONArray().also { a -> list().filter { it.id != id }.forEach { a.put(it.toJson()) } }
        prefs.edit().putString(KEY_LIST, arr.toString()).remove(KEY_PW + id).apply()
    }

    fun password(id: String): String? = prefs.getString(KEY_PW + id, null)?.let { NetSecret.decrypt(it) }

    /** Zustand des gespeicherten Passworts; [PasswordState.LOST] = Schlüssel verloren (z. B. nach Gerätewechsel/Sperrbild-Änderung). */
    fun passwordState(id: String): PasswordState = passwordStateOf(prefs.getString(KEY_PW + id, null)) { NetSecret.decrypt(it) }

    /** Dateiquelle zur gespeicherten Verbindung. */
    fun source(id: String): FileSource? {
        val c = get(id) ?: return null
        return NetFileSources.create(c, password(id) ?: "")
    }

    private companion object {
        const val KEY_LIST = "net_connections"
        const val KEY_PW = "net_pw_"
    }
}

/** Eingabeprüfung für das Verbindungsformular (rein, testbar). Gibt eine Fehlermeldung oder null zurück. */
fun validateNetInput(name: String, host: String, portText: String): String? {
    if (name.isBlank()) return "Name fehlt"
    if (host.isBlank()) return "Host fehlt"
    if (host.any { it.isWhitespace() || it == '/' }) return "Host ungültig"
    val p = portText.trim().toIntOrNull() ?: return "Port ungültig"
    if (p !in 1..65535) return "Port ungültig"
    return null
}

/** Warntext für unverschlüsselte Verbindungen (FTP, WebDAV über http), sonst null. */
fun netPlaintextWarning(type: NetType): String? = when (type) {
    NetType.FTP -> "Achtung: FTP überträgt Benutzer, Passwort und Daten unverschlüsselt."
    NetType.WEBDAV -> "Achtung: WebDAV über http überträgt Benutzer, Passwort und Daten unverschlüsselt. Besser WebDAV (https) nutzen."
    NetType.WEBDAVS -> null
}

enum class PasswordState { NONE, OK, LOST }

/** Rein, testbar: kein gespeichertes Passwort = NONE; nicht entschlüsselbar = LOST. */
internal fun passwordStateOf(stored: String?, decrypt: (String) -> String?): PasswordState = when {
    stored == null -> PasswordState.NONE
    decrypt(stored) == null -> PasswordState.LOST
    else -> PasswordState.OK
}

/** Hinweistext für die Oberfläche bei verlorenem Schlüssel, sonst null. */
fun netPasswordLostMessage(state: PasswordState): String? =
    if (state == PasswordState.LOST) "Das gespeicherte Passwort kann nicht mehr entschlüsselt werden (Schlüssel verloren). Bitte unter „Ändern“ neu eingeben." else null
