package ir.amirab.downloader.ftp

import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime

@Suppress("UNUSED_PARAMETER")
internal fun ftpPlatformFileKey(path: Path, attributes: BasicFileAttributes): Any? =
    attributes.fileKey()

internal fun ftpPlatformCreationTime(attributes: BasicFileAttributes): FileTime =
    attributes.creationTime()
