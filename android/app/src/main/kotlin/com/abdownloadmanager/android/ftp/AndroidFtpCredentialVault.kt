package com.abdownloadmanager.android.ftp

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import ir.amirab.downloader.ftp.*
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Device-local, non-backed-up encrypted login records; references are bound to server and account. */
class AndroidFtpCredentialVault(context: Context) : FtpCredentialsProvider {
    private val directory = File(context.noBackupFilesDir, "ftp-credentials")
    private val keyAlias = "hyperget.ftp.credentials.v1"

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }

    private fun binding(link: String, username: String, reference: String): ByteArray {
        val uri = parseFtpFileUri(link)
        return (uri.host.lowercase(java.util.Locale.ROOT) + ":" +
            (if (uri.port == -1) 21 else uri.port) + "\n" + username + "\n" + reference)
            .toByteArray(Charsets.UTF_8)
    }

    private fun record(reference: String): File {
        require(UUID.fromString(reference).toString() == reference) { "Invalid FTP credential reference" }
        return File(directory, reference)
    }

    fun save(link: String, username: String, password: String): String {
        require(username.isNotBlank() && username.length <= 1024 && username.none { it.code < 32 })
        require(password.length <= 4096 && password.none { it == '\r' || it == '\n' || it == '\u0000' })
        val reference = UUID.randomUUID().toString()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(binding(link, username, reference))
        val plain = password.toByteArray(Charsets.UTF_8)
        val encrypted = try { cipher.doFinal(plain) } finally { plain.fill(0) }
        check(cipher.iv.size == 12)
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("FTP credential storage unavailable")
        val file = record(reference)
        try {
            file.outputStream().use { it.write(cipher.iv); it.write(encrypted); it.fd.sync() }
        } catch (e: Exception) {
            file.delete()
            throw IOException("Could not save FTP login", e)
        }
        return reference
    }

    fun resolve(credentials: FtpDownloadCredentials): FtpSessionCredentials {
        credentials.validateCredentials()
        val reference = credentials.credentialRef
        if (reference == null && credentials.username == "anonymous") {
            return FtpSessionCredentials("anonymous", "anonymous@")
        }
        if (reference == null) throw IOException("Enter the FTP password in download settings")
        try {
            val file = record(reference)
            if (!file.isFile || file.length() !in 28L..16412L) throw IOException("Missing FTP login")
            val bytes = file.readBytes()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.updateAAD(binding(credentials.link, credentials.username, reference))
            val plain = cipher.doFinal(bytes, 12, bytes.size - 12)
            return try { FtpSessionCredentials(credentials.username, plain.toString(Charsets.UTF_8)) }
            finally { plain.fill(0) }
        } catch (_: Exception) {
            throw IOException("FTP login unavailable for this server/account; enter the password again")
        }
    }

    override fun resolve(item: FtpDownloadItem): FtpSessionCredentials =
        resolve(FtpDownloadCredentials(item.link, item.downloadPage, item.username, item.credentialRef))
}
