package com.abdownloadmanager.android.pages.continuity

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

/** Ordinary files are not Continuity tasks. Stream them with bounded memory and
 * publish only after the complete authenticated transfer has been checked. */
internal object OrdinaryFileTransfer {
    private const val BLOCK = 64 * 1024
    private const val MAX_FILES = 1000
    data class Source(val uri: Uri, val name: String, val mime: String, val size: Long)

    private fun safeName(name: String): String =
        name.map { if (it == '/' || it == '\\' || it.isISOControl()) '_' else it }.joinToString("")
            .trim().take(240).takeUnless { it.isBlank() || it == "." || it == ".." } ?: "received-file"

    fun sources(context: Context, uris: List<Uri>): List<Source> {
        val resolver = context.contentResolver
        require(uris.isNotEmpty() && uris.size <= MAX_FILES)
        return uris.distinct().map { uri ->
            var name = "received-file"
            var size = -1L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val s = c.getColumnIndex(OpenableColumns.SIZE)
                    if (n >= 0 && !c.isNull(n)) name = c.getString(n)
                    if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
                }
            }
            Source(uri, safeName(name), resolver.getType(uri)?.take(120) ?: "application/octet-stream", size.coerceAtLeast(-1))
        }
    }

    fun write(context: Context, files: List<Source>, output: DataOutputStream) {
        require(files.size in 1..MAX_FILES)
        output.writeInt(files.size)
        val buffer = ByteArray(BLOCK)
        for (file in files) {
            output.writeUTF(file.name)
            output.writeUTF(file.mime)
            output.writeLong(file.size)
            var total = 0L
            requireNotNull(context.contentResolver.openInputStream(file.uri)).use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    require(total <= Long.MAX_VALUE - count)
                    total += count
                    if (file.size >= 0) require(total <= file.size) { "Source changed" }
                    output.writeInt(count)
                    output.write(buffer, 0, count)
                }
            }
            require(file.size < 0 || total == file.size) { "Source changed" }
            output.writeInt(0)
        }
    }

    private class Destination(val uri: Uri, val media: Boolean)
    private fun create(context: Context, name: String, mime: String, folder: Uri?): Destination {
        val resolver = context.contentResolver
        if (folder != null) {
            val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
            return Destination(requireNotNull(DocumentsContract.createDocument(resolver, parent, mime, name)), false)
        }
        require(Build.VERSION.SDK_INT >= 29) { "Choose a save folder first" }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/HyperGet")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return Destination(requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)), true)
    }
    private fun rollback(context: Context, destinations: List<Destination>) {
        for (d in destinations) runCatching {
            if (d.media) context.contentResolver.delete(d.uri, null, null)
            else DocumentsContract.deleteDocument(context.contentResolver, d.uri)
        }
    }
    private fun publish(context: Context, destinations: List<Destination>) {
        for (d in destinations.filter { it.media }) {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            check(context.contentResolver.update(d.uri, values, null, null) == 1)
        }
    }

    fun read(context: Context, input: DataInputStream, folder: Uri? = null): Int {
        val count = input.readInt()
        require(count in 1..MAX_FILES)
        val buffer = ByteArray(BLOCK)
        val destinations = mutableListOf<Destination>()
        try {
            repeat(count) {
                val name = safeName(input.readUTF())
                val mime = input.readUTF().takeIf { it.length <= 120 && '/' in it && it.none { c -> c.isISOControl() } }
                    ?: "application/octet-stream"
                val size = input.readLong()
                require(size >= -1)
                val destination = create(context, name, mime, folder)
                destinations += destination
                var total = 0L
                requireNotNull(context.contentResolver.openOutputStream(destination.uri, "w")).use { output ->
                    while (true) {
                        val n = input.readInt()
                        require(n in 0..BLOCK)
                        if (n == 0) break
                        require(total <= Long.MAX_VALUE - n)
                        total += n
                        require(size < 0 || total <= size)
                        input.readFully(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                    require(size < 0 || total == size)
                }
            }
            require(input.read() == -1) { "Unexpected trailing data" }
            publish(context, destinations)
            return count
        } catch (e: Exception) {
            rollback(context, destinations)
            throw e
        }
    }

    fun importLocal(context: Context, files: List<Source>, folder: Uri? = null): Int {
        val destinations = mutableListOf<Destination>()
        try {
            for (file in files) {
                val destination = create(context, file.name, file.mime, folder)
                destinations += destination
                val copied = requireNotNull(context.contentResolver.openInputStream(file.uri)).use { input ->
                    requireNotNull(context.contentResolver.openOutputStream(destination.uri, "w")).use { output ->
                        input.copyTo(output, BLOCK)
                    }
                }
                require(file.size < 0 || file.size == copied) { "Source changed" }
            }
            publish(context, destinations)
            return destinations.size
        } catch (e: Exception) {
            rollback(context, destinations)
            throw e
        }
    }
}
