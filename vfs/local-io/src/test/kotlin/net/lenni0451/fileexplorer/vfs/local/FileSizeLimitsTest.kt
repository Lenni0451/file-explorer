package net.lenni0451.fileexplorer.vfs.local

import com.google.common.truth.Truth.assertThat
import net.lenni0451.fileexplorer.vfs.local.FileSystemTypes.Mount
import org.junit.Test

class FileSizeLimitsTest {
    // As an app sees it on Android 16 with a FAT32 stick and an exFAT SD card.
    private val mounts = listOf(
        Mount("/", "ext4"),
        Mount("/storage", "tmpfs"),
        Mount("/data", "f2fs"),
        Mount("/storage/emulated", "fuse"),
        Mount("/mnt/media_rw/7180-AB37", "vfat"),
        Mount("/mnt/media_rw/1234-5678", "exfat"),
        Mount("/mnt/media_rw/AAAA-BBBB2", "vfat"),
    )

    @Test
    fun fatVolumesAreLimitedTo4Gb() {
        assertThat(FileSizeLimits.maxFileSize("/storage/7180-AB37", mounts)).isEqualTo(FileSizeLimits.FAT_MAX_FILE_SIZE)
        assertThat(FileSizeLimits.maxFileSize("/storage/7180-AB37/Download/sub", mounts)).isEqualTo(FileSizeLimits.FAT_MAX_FILE_SIZE)
    }

    @Test
    fun otherFileSystemsHaveNoLimit() {
        assertThat(FileSizeLimits.maxFileSize("/storage/1234-5678/x", mounts)).isNull()
        assertThat(FileSizeLimits.maxFileSize("/storage/emulated/0/Download", mounts)).isNull()
        assertThat(FileSizeLimits.maxFileSize("/storage/9999-0000", mounts)).isNull()
        // A mount point that only shares a name prefix doesn't count.
        assertThat(FileSizeLimits.maxFileSize("/storage/AAAA-BBBB", mounts)).isNull()
    }

    @Test
    fun fileSystemNames() {
        assertThat(FileSystemTypes.type("/storage/7180-AB37/a", mounts)?.let(FileSystemTypes::displayNameOf)).isEqualTo("FAT32")
        assertThat(FileSystemTypes.type("/mnt/media_rw/1234-5678", mounts)?.let(FileSystemTypes::displayNameOf)).isEqualTo("exFAT")
        // Internal storage is FUSE on top of /data/media.
        assertThat(FileSystemTypes.type("/storage/emulated/0/Download", mounts)).isEqualTo("f2fs")
        assertThat(FileSystemTypes.type("/system", mounts)).isEqualTo("ext4")
        // Unknown removable volume: its FUSE view says nothing about the real file system.
        assertThat(FileSystemTypes.type("/storage/9999-0000", mounts)).isNull()
    }
}
