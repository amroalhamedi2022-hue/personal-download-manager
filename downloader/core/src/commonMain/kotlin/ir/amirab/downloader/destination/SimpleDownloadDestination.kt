package ir.amirab.downloader.destination

import ir.amirab.downloader.anntation.HeavyCall
import ir.amirab.downloader.part.DownloadPart
import ir.amirab.downloader.utils.EmptyFileCreator
import ir.amirab.util.tryAtomicMove
import okio.FileHandle
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Publish a staged HTTP result without destroying an earlier completed download first.
 *
 * On Windows an in-use target can reject replacement. Failed publication must
 * preserve the old result instead of deleting it before the move.
 * Existing targets require atomic replacement; never fall back to copy/delete.
 */
internal fun publishCompletedStagedFile(incomplete: File, complete: File) {
    if (complete.exists()) {
        Files.move(
            incomplete.toPath(),
            complete.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    } else {
        incomplete.tryAtomicMove(complete)
    }
}


class SimpleDownloadDestination(
    file: File,
    val appendExtensionToIncompleteDownloads: Boolean,
    val downloadId: Long,
    private val emptyFileCreator: EmptyFileCreator,
) : DownloadDestination(
    outputFile = file,
) {
    // this is only used when appendExtensionToIncompleteDownloads is true
    val incompleteFile by lazy {
        IncompleteFileUtil.addIncompleteIndicator(outputFile, downloadId)
    }

    private val fileToWrite: File = if (appendExtensionToIncompleteDownloads) {
        incompleteFile
    } else {
        outputFile
    }

    private var _fileHandle: FileHandle? = null
    private var closedHandleNeedsFlush = false
    private val fileHandle: FileHandle
        get() {
            synchronized(this) {
                if (_fileHandle == null) {
                    return initFileHandle()
                }
            }
            return _fileHandle!!
        }

    private fun initFileHandle(): FileHandle {
        // let's open a file for writing to it!
        // it will be removed when all parts are cancelled so this method
        // maybe called multiple times
        val handle = FileSystem.SYSTEM.openReadWrite(fileToWrite.toOkioPath(), mustExist = true)
        _fileHandle = handle
        return handle
    }

    private fun removeFileHandle() {
        //close and release handle to unlock the file
        synchronized(this) {
            _fileHandle?.let {
                closedHandleNeedsFlush = true
                _fileHandle = null
                it.close()
            }
        }
    }

    override fun onAllFilePartsRemoved() {
        super.onAllFilePartsRemoved()
//        println("release handle")
        removeFileHandle()
    }

    @Synchronized
    override fun onAllPartsCompleted(onProgressUpdate: (Int?) -> Unit) {
        flush()
        if (appendExtensionToIncompleteDownloads) {
            // this function maybe called at some point that we may not even start download yet.
            // for example when the download has already completed, the DownloadJob will call this function! so we should do nothing.
            val incompleteFile = incompleteFile
            if (!incompleteFile.exists()) {
                // The process may have stopped after the atomic rename and before saving completion.
                requireCompleteLength(outputFile)
                return
            }
            val completeFile = outputFile
            requireCompleteLength(incompleteFile)
            try {
                publishCompletedStagedFile(incompleteFile, completeFile)
            } catch (e: Exception) {
                // prevent remove the part file if it can't be moved by us!
                throw IllegalStateException(
                    "failed to move .part file to the actual output file! ${e.localizedMessage}",
                    e
                )
            }
        } else {
            requireCompleteLength(outputFile)
        }
        // clean up junk files called in the super class
        super.onAllPartsCompleted(onProgressUpdate)
    }

    private fun requireCompleteLength(file: File) {
        if (!file.isFile || outputSize >= 0L && file.length() != outputSize) {
            throw IOException("Completed download data is missing or has an unexpected length: ${file.name}")
        }
    }

    @Synchronized
    internal fun hasOpenWriters(): Boolean = fileParts.isNotEmpty()

    var outputSize: Long = -1
    override fun getWriterFor(
        part: DownloadPart,
    ): DestWriter {
        if (!canGetFileWriter()) {
            throw IllegalStateException("First check then ask for...")
        }
        val outFile = fileToWrite
        val returned = returnIfAlreadyHaveWriter(part.getID())
        returned?.let { return it }
        val writer = DestWriter(
            part.getID(),
            outFile,
            part.current,
            fileHandle,
        )
        synchronized(this) {
            fileParts.add(writer)
        }
        return writer
    }

    override fun flush() {
        synchronized(this) {
            val handle = _fileHandle
            if (handle != null) {
                handle.flush()
            } else if (closedHandleNeedsFlush) {
                // Pause closes the writers to release Windows file locks before saving offsets.
                FileSystem.SYSTEM.openReadWrite(fileToWrite.toOkioPath(), mustExist = true).use { it.flush() }
            }
            closedHandleNeedsFlush = false
        }
    }

    fun prepareDestinationFolder() {
        DownloadDestination.prepareDestinationFolder(fileToWrite)
    }

    @HeavyCall
    override suspend fun prepareFile(onProgressUpdate: (Int?) -> Unit) {
//        println("preparing file ")
//        println("file info path=$outputFile size=${outputFile.runCatching { length() }.getOrNull()}")
        val incompleteFile = fileToWrite
        prepareDestinationFolder()
        emptyFileCreator
            .prepareFile(incompleteFile, outputSize, onProgressUpdate)
    }

    /**
     * restart download if file was deleted by user!
     * this function will be called when the download is resumed, and it's not completed yet.
     */
    override suspend fun isDownloadedPartsIsValid(): Boolean {
        val targetFile = fileToWrite
        val fileExists = targetFile.exists()
        val fileEqualToContentSize = targetFile.length() == outputSize
        return fileExists && fileEqualToContentSize
    }

    override fun canGetFileWriter(): Boolean {
        return true
    }

    override fun updateLastModified() {
        runCatching {
            requestedToChangeLastModified?.let {
                fileToWrite.setLastModified(it)
            }
        }
    }

    override fun moveOutput(to: File) {
        if (appendExtensionToIncompleteDownloads) {
            val incompleteFile = incompleteFile
            if (incompleteFile.exists()) {
                try {
                    incompleteFile.tryAtomicMove(IncompleteFileUtil.addIncompleteIndicator(to, downloadId))
                } catch (e: Exception) {
                    throw IllegalStateException(
                        "Failed to move .part file to the new destination: ${e.localizedMessage}",
                        e,
                    )
                }
            }
        }
        super.moveOutput(to)
    }

    override fun cleanUpJunkFiles() {
        // remove incomplete file if exists
        val incompleteFile = incompleteFile
        if (incompleteFile.exists()) {
            incompleteFile.delete()
        }
    }
}
