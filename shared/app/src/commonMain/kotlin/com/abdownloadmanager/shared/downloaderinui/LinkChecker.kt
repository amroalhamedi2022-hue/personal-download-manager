package com.abdownloadmanager.shared.downloaderinui

import ir.amirab.downloader.connection.IResponseInfo
import ir.amirab.downloader.downloaditem.IDownloadCredentials
import ir.amirab.util.HttpUrlUtils
import ir.amirab.util.flow.mapStateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// Bound metadata checks separately from the downloader's transfer connections.
private val linkCheckSlots = Semaphore(8)

abstract class LinkChecker<
        Credentials : IDownloadCredentials,
        ResponseInfo : IResponseInfo,
        TDownloadSize : DownloadSize,
        >(
    initialCredentials: Credentials
) {
    //input
    val credentials = MutableStateFlow(initialCredentials)

    abstract val suggestedName: StateFlow<String?>
    abstract val downloadSize: StateFlow<TDownloadSize?>

    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()
    private val _responseResult = MutableStateFlow<Result<ResponseInfo>?>(null)
    val responseResult = _responseResult.asStateFlow()
    val responseInfo = _responseResult.mapStateFlow {
        it?.getOrNull()
    }

    private val _checkedCredentials = MutableStateFlow<Credentials?>(null)
    val checkedCredentials = _checkedCredentials.asStateFlow()

    private val _isValid = MutableStateFlow(false)
    private val isValid = _isValid.asStateFlow()

    abstract fun infoUpdated(responseInfo: ResponseInfo?)
    abstract suspend fun actualCheck(credentials: Credentials): ResponseInfo
    protected open fun acceptsLink(link: String): Boolean = HttpUrlUtils.isValidUrl(link)

    open fun isValidCredentials(credentials: Credentials): Boolean {
        return runCatching {
            credentials.validateCredentials()
            true
        }.getOrElse { false }
    }

    private fun setResult(responseResult: Result<ResponseInfo>?) {
        _responseResult.update { responseResult }
        // update only on success
        infoUpdated(responseResult?.getOrNull())
        validate()
    }

    private fun validate() {
        val isValid = isValidCredentials(this.credentials.value)
        _isValid.update { isValid }
    }

    suspend fun check() {
        val downloadCredentials = credentials.value
        val link = downloadCredentials.link
        val isValidUrl = acceptsLink(link)
        _checkedCredentials.value = null
        setResult(null)
        if (link.isBlank() || !isValidUrl) {
            return
        }
        _isLoading.update { true }
        try {
            val result = try {
                Result.success(linkCheckSlots.withPermit { actualCheck(downloadCredentials) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            // Discard a response if the input changed while the check ran.
            if (credentials.value == downloadCredentials) {
                setResult(result)
                _checkedCredentials.value = downloadCredentials.takeIf { result.isSuccess }
            }
        } finally {
            _isLoading.update { false }
        }
    }
}
