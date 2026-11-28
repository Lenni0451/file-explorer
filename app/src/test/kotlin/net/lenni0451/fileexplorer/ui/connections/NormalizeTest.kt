package net.lenni0451.fileexplorer.ui.connections

import com.google.common.truth.Truth.assertThat
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import org.junit.Test

class NormalizeTest {
    @Test
    fun webDavAddressKeepsItsRootAndSetsHttps() {
        val plain = normalized(RemoteConnection(protocol = RemoteProtocol.WEBDAV, host = "http://192.168.1.5:8090/dav/"))
        assertThat(plain.host).isEqualTo("192.168.1.5/dav")
        assertThat(plain.port).isEqualTo(8090)
        assertThat(plain.webdavHttps).isFalse()
        assertThat(plain.path).isEmpty()

        val cloud = normalized(RemoteConnection(protocol = RemoteProtocol.WEBDAV, host = "https://cloud.example.com/remote.php/dav/files/me", webdavHttps = false))
        assertThat(cloud.host).isEqualTo("cloud.example.com/remote.php/dav/files/me")
        assertThat(cloud.webdavHttps).isTrue()
        assertThat(cloud.effectivePort).isEqualTo(443)
    }

    @Test
    fun otherProtocolsMoveTheUrlPathToTheFolder() {
        val smb = normalized(RemoteConnection(protocol = RemoteProtocol.SMB, host = "smb://nas/share/sub"))
        assertThat(smb.host).isEqualTo("nas")
        assertThat(smb.path).isEqualTo("share/sub")
    }
}
