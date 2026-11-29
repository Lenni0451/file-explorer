package net.lenni0451.fileexplorer.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.core.data.db.RemoteConnectionDao
import net.lenni0451.fileexplorer.core.data.db.RemoteConnectionEntity
import net.lenni0451.fileexplorer.core.data.security.CredentialVault
import net.lenni0451.fileexplorer.core.model.FtpSecurity
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.core.model.SmbDialect
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.remote.ConnectionSource
import net.lenni0451.fileexplorer.vfs.remote.RemotePaths
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/** Saved remote connections. Secrets are decrypted only when a connection is read. */
@Singleton
class ConnectionRepository @Inject constructor(
    private val dao: RemoteConnectionDao,
    private val vault: CredentialVault,
    private val providers: Provider<RemoteProviders>,
    @ApplicationScope scope: CoroutineScope,
) : ConnectionSource {
    val connections: Flow<List<RemoteConnection>> = dao.observeAll().map { list -> list.mapNotNull { it.toModel() } }

    /** Kept warm so labels (breadcrumbs, titles) can be looked up synchronously. */
    val byId: StateFlow<Map<Long, RemoteConnection>> =
        connections.map { list -> list.associateBy { it.id } }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    override suspend fun connection(id: Long): RemoteConnection? = dao.get(id)?.toModel()

    fun cached(path: VfsPath): RemoteConnection? = RemotePaths.connectionId(path)?.let { byId.value[it] }

    /** Inserts or updates [connection]; returns its id. */
    suspend fun save(connection: RemoteConnection): Long {
        val entity = connection.toEntity()
        val id = if (connection.id == 0L) {
            dao.insert(entity.copy(id = 0, createdAt = System.currentTimeMillis()))
        } else {
            val existing = dao.get(connection.id)
            dao.update(entity.copy(createdAt = existing?.createdAt ?: System.currentTimeMillis()))
            connection.id
        }
        invalidate(id)
        return id
    }

    suspend fun duplicate(connection: RemoteConnection): Long =
        save(connection.copy(id = 0, label = connection.displayName + " (2)"))

    suspend fun trust(id: Long, fingerprint: String) {
        dao.setTrustedFingerprint(id, fingerprint)
        invalidate(id)
    }

    suspend fun delete(id: Long) {
        dao.delete(id)
        invalidate(id)
    }

    /** Off the main thread: closing open sessions logs off from the server. */
    private suspend fun invalidate(id: Long) = withContext(Dispatchers.IO) { providers.get().invalidate(id) }

    private fun RemoteConnection.toEntity(): RemoteConnectionEntity {
        val secrets = JSONObject()
            .put(KEY_PASSWORD, password)
            .put(KEY_PRIVATE_KEY, privateKey)
            .put(KEY_PASSPHRASE, keyPassphrase)
        return RemoteConnectionEntity(
            id = id,
            protocol = protocol.name,
            label = label.trim(),
            host = host.trim(),
            port = port,
            path = path.trim(),
            anonymous = anonymous,
            username = username,
            secrets = vault.encrypt(secrets.toString()),
            domain = domain.trim(),
            smbDialect = smbDialect.name,
            ftpSecurity = ftpSecurity.name,
            ftpPassive = ftpPassive,
            ftpEncoding = ftpEncoding.trim(),
            trustedFingerprint = trustedFingerprint,
            createdAt = createdAt,
            webdavHttps = webdavHttps,
        )
    }

    private fun RemoteConnectionEntity.toModel(): RemoteConnection? {
        val protocol = runCatching { RemoteProtocol.valueOf(protocol) }.getOrNull() ?: return null
        // Undecryptable secrets (lost keystore key) leave the fields empty; the user can enter them again.
        val secrets = vault.decrypt(secrets)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        return RemoteConnection(
            id = id,
            protocol = protocol,
            label = label,
            host = host,
            port = port,
            path = path,
            anonymous = anonymous,
            username = username,
            password = secrets.optString(KEY_PASSWORD),
            domain = domain,
            smbDialect = runCatching { SmbDialect.valueOf(smbDialect) }.getOrDefault(SmbDialect.AUTO),
            ftpSecurity = runCatching { FtpSecurity.valueOf(ftpSecurity) }.getOrDefault(FtpSecurity.NONE),
            ftpPassive = ftpPassive,
            ftpEncoding = ftpEncoding,
            privateKey = secrets.optString(KEY_PRIVATE_KEY),
            keyPassphrase = secrets.optString(KEY_PASSPHRASE),
            trustedFingerprint = trustedFingerprint,
            createdAt = createdAt,
            webdavHttps = webdavHttps,
        )
    }

    private companion object {
        const val KEY_PASSWORD = "password"
        const val KEY_PRIVATE_KEY = "privateKey"
        const val KEY_PASSPHRASE = "passphrase"
    }
}
