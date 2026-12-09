package ir.amirab.downloader.ftp

import android.system.Os
import android.system.OsConstants
import java.io.IOException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime

private data class AndroidFtpFileKey(val device: Long, val inode: Long)

/**
 * Android's emulated-storage provider can report a mutable timestamp in
 * BasicFileAttributes.creationTime(). Use the filesystem identity instead.
 * Do not relax the identity check if stat cannot identify the file.
 */
internal fun ftpPlatformFileKey(path: Path, attributes: BasicFileAttributes): Any {
    val stat = try {
        Os.lstat(path.toString())
    } catch (e: android.system.ErrnoException) {
        throw IOException("Cannot identify FTP staged file", e)
    }
    if (!attributes.isRegularFile || !OsConstants.S_ISREG(stat.st_mode) || stat.st_ino <= 0L) {
        throw IOException("FTP staged file has no reliable regular-file identity")
    }
    return AndroidFtpFileKey(stat.st_dev, stat.st_ino)
}

@Suppress("UNUSED_PARAMETER")
internal fun ftpPlatformCreationTime(attributes: BasicFileAttributes): FileTime? = null
