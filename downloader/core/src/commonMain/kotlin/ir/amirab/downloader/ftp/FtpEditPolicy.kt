package ir.amirab.downloader.ftp

/** Exact scope used by the existing FTP resume sidecar. An equal SIZE/MDTM
 * on another path/server is not proof of byte identity. Do not weaken this
 * check or reinterpret a started download as a fresh one. */
object FtpEditPolicy {
    fun sameFile(a: String,b: String): Boolean = runCatching {
        val x = parseFtpFileUri(a)
        val y = parseFtpFileUri(b)
        x.host == y.host && (if (x.port == -1) 21 else x.port) ==
            (if (y.port == -1) 21 else y.port) && x.path == y.path
    }.getOrDefault(false)

    fun retainsIdentity(old: FtpDownloadItem,new: FtpDownloadItem): Boolean =
        sameFile(old.link,new.link) && old.username == new.username &&
            old.folder == new.folder && old.name == new.name

    fun requiresRetainedIdentity(old: FtpDownloadItem): Boolean =
        old.startTime != null || old.status != ir.amirab.downloader.downloaditem.DownloadStatus.Added
}
