package net.lenni0451.fileexplorer.data

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.core.data.db.BookmarkDao
import net.lenni0451.fileexplorer.core.data.db.BookmarkEntity
import net.lenni0451.fileexplorer.core.data.db.FolderViewOverrideDao
import net.lenni0451.fileexplorer.core.data.db.FolderViewOverrideEntity
import net.lenni0451.fileexplorer.core.data.db.OpenWithDao
import net.lenni0451.fileexplorer.core.data.db.OpenWithDefaultEntity
import net.lenni0451.fileexplorer.core.data.db.OpenWithUsageEntity
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.FtpSecurity
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.core.model.SmbDialect
import net.lenni0451.fileexplorer.core.model.SortBy
import net.lenni0451.fileexplorer.core.model.ViewMode
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/** What a backup holds, for showing before it is restored. */
data class BackupSummary(
    val created: Long,
    val settings: Int,
    val connections: Int,
    val bookmarks: Int,
    val folderViews: Int,
    val openWithDefaults: Int,
    /** Passwords are in it, encrypted with a backup password. */
    val hasPasswords: Boolean,
    val hasConnectionIds: Boolean = true,
)

/** A backup file that was read: its summary and its content, to be restored with [Backup.restore]. */
class LoadedBackup internal constructor(val summary: BackupSummary, internal val json: JSONObject)

class BackupException(message: String) : Exception(message)
class WrongBackupPassword : Exception("Wrong password")

/**
 * Saves the app's setup to a file and brings it back, also on another device: all settings, connections,
 * bookmarks, the view options of single folders and the "Open with" choices. Passwords (of connections and PC
 * access) are kept on this device with a key that never leaves it; a backup only carries them if a backup
 * password is given, encrypted with it (PBKDF2 + AES-GCM). Device-only state (the recycle bin, playback
 * positions, storage scans) isn't included.
 */
@Singleton
class Backup @Inject constructor(
    private val settings: SettingsRepository,
    private val connections: ConnectionRepository,
    private val bookmarks: BookmarkDao,
    private val folderViews: FolderViewOverrideDao,
    private val openWith: OpenWithDao,
) {
    /** The backup as JSON text; with the passwords encrypted with [password] if one is given. */
    suspend fun create(password: String?): String = withContext(Dispatchers.Default) {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("version", VERSION)
        root.put("created", System.currentTimeMillis())

        root.put("settings", JSONObject().apply {
            for ((name, value) in settings.exportSettings()) put(name, typed(value))
        })
        val connectionList = connections.connections.first()
        root.put("connections", JSONArray().apply {
            connectionList.forEach { c ->
                put(JSONObject().apply {
                    put("id", c.id)
                    put("protocol", c.protocol.name)
                    put("label", c.label)
                    put("host", c.host)
                    put("port", c.port)
                    put("path", c.path)
                    put("anonymous", c.anonymous)
                    put("username", c.username)
                    put("domain", c.domain)
                    put("smbDialect", c.smbDialect.name)
                    put("ftpSecurity", c.ftpSecurity.name)
                    put("ftpPassive", c.ftpPassive)
                    put("ftpEncoding", c.ftpEncoding)
                    put("trustedFingerprint", c.trustedFingerprint)
                    put("webdavHttps", c.webdavHttps)
                })
            }
        })
        root.put("bookmarks", JSONArray().apply {
            bookmarks.observeAll().first().forEach { put(JSONObject().put("path", it.path).put("label", it.label).put("createdAt", it.createdAt)) }
        })
        root.put("folderViews", JSONArray().apply {
            folderViews.observeAll().first().forEach {
                put(JSONObject().apply {
                    put("path", it.path)
                    put("viewMode", it.viewMode.name)
                    put("sortBy", it.sortBy.name)
                    put("ascending", it.ascending)
                    put("foldersFirst", it.foldersFirst)
                    put("showHidden", it.showHidden)
                    put("showThumbnails", it.showThumbnails)
                })
            }
        })
        root.put("openWithDefaults", JSONArray().apply {
            openWith.observeDefaults().first().forEach { put(JSONObject().put("key", it.key).put("component", it.component).put("label", it.label)) }
        })
        root.put("openWithUsage", JSONArray().apply {
            openWith.allUsage().forEach {
                put(JSONObject().put("key", it.key).put("component", it.component).put("count", it.count).put("lastUsed", it.lastUsed))
            }
        })

        if (password != null) {
            // One encrypted block for all secrets: connection n's at index n, and the PC access password.
            val secrets = JSONObject()
            secrets.put("connections", JSONArray().apply {
                connectionList.forEach { c ->
                    put(JSONObject().put("password", c.password).put("privateKey", c.privateKey).put("passphrase", c.keyPassphrase))
                }
            })
            settings.serverPasswordForBackup()?.let { secrets.put("serverPassword", it) }
            root.put("secrets", encrypt(secrets.toString(), password))
        }
        root.toString(2)
    }

    /** Reads a backup file's [text]; throws [BackupException] if it isn't one. */
    fun load(text: String): LoadedBackup {
        val json = runCatching { JSONObject(text) }.getOrNull()
        if (json == null || json.optString("format") != FORMAT) throw BackupException("Not a File Explorer backup")
        if (json.optInt("version") > VERSION) throw BackupException("Made by a newer version of the app")
        if (json.optInt("version") >= 2) {
            val ids = mutableSetOf<Long>()
            json.optJSONArray("connections")?.forEachObject {
                val id = it.optLong("id")
                if (id <= 0 || !ids.add(id)) throw BackupException("Invalid or duplicate connection ID in backup")
            }
        }
        return LoadedBackup(
            BackupSummary(
                created = json.optLong("created"),
                settings = json.optJSONObject("settings")?.length() ?: 0,
                connections = json.optJSONArray("connections")?.length() ?: 0,
                bookmarks = json.optJSONArray("bookmarks")?.length() ?: 0,
                folderViews = json.optJSONArray("folderViews")?.length() ?: 0,
                openWithDefaults = json.optJSONArray("openWithDefaults")?.length() ?: 0,
                hasPasswords = json.has("secrets"),
                hasConnectionIds = json.optInt("version", 1) >= 2,
            ),
            json,
        )
    }

    /**
     * Restores [backup]: settings are replaced; connections, bookmarks, folder views and "Open with" choices are
     * added to the ones here (a connection to the same server and account is updated instead of doubled).
     * Passwords come along only with the right [password]; null skips them (connections that exist keep theirs).
     * Throws [WrongBackupPassword] if [password] doesn't fit.
     */
    suspend fun restore(backup: LoadedBackup, password: String?) = withContext(Dispatchers.Default) {
        val json = backup.json
        val secrets = if (password != null && json.has("secrets")) {
            JSONObject(decrypt(json.getJSONObject("secrets"), password))
        } else {
            null
        }

        val existing = connections.connections.first().toMutableList()
        val restored = mutableMapOf<Long, RestoredConnection>()
        val secretList = secrets?.optJSONArray("connections")
        json.optJSONArray("connections")?.let { list ->
            for (i in 0 until list.length()) {
                val o = list.getJSONObject(i)
                val protocol = runCatching { RemoteProtocol.valueOf(o.getString("protocol")) }.getOrNull() ?: continue
                val s = secretList?.optJSONObject(i)
                val imported = RemoteConnection(
                    protocol = protocol,
                    label = o.optString("label"),
                    host = o.optString("host"),
                    port = o.optInt("port"),
                    path = o.optString("path"),
                    anonymous = o.optBoolean("anonymous"),
                    username = o.optString("username"),
                    password = s?.optString("password").orEmpty(),
                    domain = o.optString("domain"),
                    smbDialect = runCatching { SmbDialect.valueOf(o.optString("smbDialect")) }.getOrDefault(SmbDialect.AUTO),
                    ftpSecurity = runCatching { FtpSecurity.valueOf(o.optString("ftpSecurity")) }.getOrDefault(FtpSecurity.NONE),
                    ftpPassive = o.optBoolean("ftpPassive", true),
                    ftpEncoding = o.optString("ftpEncoding"),
                    privateKey = s?.optString("privateKey").orEmpty(),
                    keyPassphrase = s?.optString("passphrase").orEmpty(),
                    trustedFingerprint = o.optString("trustedFingerprint"),
                    webdavHttps = o.optBoolean("webdavHttps", true),
                )
                val same = existing.firstOrNull {
                    it.protocol == imported.protocol && it.host.equals(imported.host, ignoreCase = true) &&
                        it.effectivePort == imported.effectivePort && it.username == imported.username && it.path == imported.path &&
                        it.anonymous == imported.anonymous && it.domain == imported.domain
                }
                val saved = if (same == null) imported else imported.copy(
                    id = same.id,
                    password = if (s != null) imported.password else same.password,
                    privateKey = if (s != null) imported.privateKey else same.privateKey,
                    keyPassphrase = if (s != null) imported.keyPassphrase else same.keyPassphrase,
                )
                val id = connections.save(saved)
                existing.removeAll { it.id == id }
                existing += saved.copy(id = id)
                o.optLong("id").takeIf { it > 0 }?.let { restored[it] = RestoredConnection(protocol.scheme, id) }
            }
        }

        val references = BackupReferences(restored)
        json.optJSONObject("settings")?.let { values ->
            val imported = values.keys().asSequence().associateWith { untyped(values.getJSONObject(it)) }
                .filterValues { it != null }.mapValues { it.value!! }
            settings.importSettings(references.settings(imported))
        }
        secrets?.optString("serverPassword")?.takeIf { it.isNotEmpty() }?.let { settings.setServerPassword(it) }

        json.optJSONArray("bookmarks")?.forEachObject {
            val path = references.path(it.getString("path")) ?: return@forEachObject
            bookmarks.upsert(BookmarkEntity(path, it.optString("label"), it.optLong("createdAt", System.currentTimeMillis())))
        }
        json.optJSONArray("folderViews")?.forEachObject {
            val path = references.path(it.getString("path")) ?: return@forEachObject
            val viewMode = runCatching { ViewMode.valueOf(it.getString("viewMode")) }.getOrNull() ?: return@forEachObject
            val sortBy = runCatching { SortBy.valueOf(it.getString("sortBy")) }.getOrNull() ?: return@forEachObject
            folderViews.upsert(
                FolderViewOverrideEntity(
                    path = path,
                    viewMode = viewMode,
                    sortBy = sortBy,
                    ascending = it.optBoolean("ascending", true),
                    foldersFirst = it.optBoolean("foldersFirst", true),
                    showHidden = it.optBoolean("showHidden"),
                    showThumbnails = it.optBoolean("showThumbnails", true),
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
        json.optJSONArray("openWithDefaults")?.forEachObject {
            openWith.setDefault(OpenWithDefaultEntity(it.getString("key"), it.getString("component"), it.optString("label")))
        }
        json.optJSONArray("openWithUsage")?.forEachObject {
            openWith.upsertUsage(OpenWithUsageEntity(it.getString("key"), it.getString("component"), it.optInt("count"), it.optLong("lastUsed")))
        }
    }

    private inline fun JSONArray.forEachObject(action: (JSONObject) -> Unit) {
        for (i in 0 until length()) optJSONObject(i)?.let(action)
    }

    // A setting's type is written along: JSON alone can't tell an Int from a Long or a Float from a Double.
    private fun typed(value: Any): JSONObject = when (value) {
        is Boolean -> JSONObject().put("type", "boolean").put("value", value)
        is Int -> JSONObject().put("type", "int").put("value", value)
        is Long -> JSONObject().put("type", "long").put("value", value)
        is Float -> JSONObject().put("type", "float").put("value", value.toDouble())
        is Double -> JSONObject().put("type", "double").put("value", value)
        is Set<*> -> JSONObject().put("type", "stringSet").put("value", JSONArray(value.map { it.toString() }))
        else -> JSONObject().put("type", "string").put("value", value.toString())
    }

    private fun untyped(o: JSONObject): Any? = when (o.optString("type")) {
        "boolean" -> o.optBoolean("value")
        "int" -> o.optInt("value")
        "long" -> o.optLong("value")
        "float" -> o.optDouble("value").toFloat()
        "double" -> o.optDouble("value")
        "string" -> o.optString("value")
        "stringSet" -> o.optJSONArray("value")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
        else -> null
    }

    // --- Encryption of the secrets ---

    private fun key(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    private fun encrypt(plain: String, password: String): JSONObject {
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, ITERATIONS), GCMParameterSpec(128, iv))
        val data = cipher.doFinal(plain.toByteArray())
        return JSONObject()
            .put("kdf", "PBKDF2WithHmacSHA256")
            .put("iterations", ITERATIONS)
            .put("salt", b64(salt))
            .put("cipher", "AES/GCM/NoPadding")
            .put("iv", b64(iv))
            .put("data", b64(data))
    }

    private fun decrypt(o: JSONObject, password: String): String {
        val key = key(password, unb64(o.getString("salt")), o.optInt("iterations", ITERATIONS))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, unb64(o.getString("iv"))))
        return try {
            String(cipher.doFinal(unb64(o.getString("data"))))
        } catch (_: AEADBadTagException) {
            throw WrongBackupPassword()
        }
    }

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun unb64(text: String) = Base64.decode(text, Base64.NO_WRAP)

    private companion object {
        const val FORMAT = "file-explorer-backup"
        const val VERSION = 2
        const val ITERATIONS = 120_000
    }
}
