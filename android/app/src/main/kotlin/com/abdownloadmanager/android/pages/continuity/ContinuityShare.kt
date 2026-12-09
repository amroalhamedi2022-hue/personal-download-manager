package com.abdownloadmanager.android.pages.continuity

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import ir.amirab.downloader.continuity.ContinuityProtectedPassport
import java.io.File
import java.util.UUID

/** Share only bounded metadata via a narrowly scoped FileProvider cache path.
 * No original download or part files are exposed. Keep recent shares available
 * to receiving apps; expired cache copies are cleaned only on another share. */
internal object ContinuityShare {
    fun prepare(context: Context, bytes: ByteArray): Intent {
        require(bytes.isNotEmpty() && bytes.size <= ContinuityProtectedPassport.MAX_BYTES)
        val root = File(context.cacheDir,"continuity-share")
        check(root.isDirectory || root.mkdirs())
        val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        root.listFiles().orEmpty().filter {
            it.isDirectory && it.name.matches(Regex("[a-f0-9-]{36}")) && it.lastModified() < cutoff
        }.forEach { runCatching { it.resolve("continuity.hget").delete(); it.delete() } }
        val dir = root.resolve(UUID.randomUUID().toString())
        check(dir.mkdir())
        val file = dir.resolve("continuity.hget")
        try {
            file.outputStream().use { it.write(bytes) }
            val uri = FileProvider.getUriForFile(context,"${context.packageName}.provider",file)
            return Intent(Intent.ACTION_SEND).apply {
                type = ContinuityImportActivity.PASSPORT_MIME
                putExtra(Intent.EXTRA_STREAM,uri)
                clipData = ClipData.newRawUri("continuity.hget",uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (e: Exception) {
            file.delete(); dir.delete()
            throw e
        }
    }
}
