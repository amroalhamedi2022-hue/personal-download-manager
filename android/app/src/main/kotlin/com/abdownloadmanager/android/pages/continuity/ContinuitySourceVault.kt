package com.abdownloadmanager.android.pages.continuity

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import ir.amirab.downloader.continuity.*
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Local request context is encrypted at rest, separate from public passports. */
internal class ContinuitySourceVault(context: Context) {
    private val root = File(context.noBackupFilesDir,"continuity-source-v2")
    private fun file(id: String): File = root.resolve(MessageDigest.getInstance("SHA-256")
        .digest(id.encodeToByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) } + ".source")
    private fun key(create: Boolean): SecretKey = synchronized(lock) {
        val alias = "HyperGet.Continuity.SourceVault.v2"
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias,null) as? SecretKey)?.let { return@synchronized it }
        check(create) { "Source vault key unavailable" }
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }
    fun save(id: String, source: ContinuitySourceContext) = synchronized(lock) {
        require(root.isDirectory || root.mkdirs())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key(true)); cipher.updateAAD(id.encodeToByteArray())
        val plain = ContinuitySourceCodec.encode(source)
        val temp = Files.createTempFile(root.toPath(),".source-",".tmp")
        try {
            val encrypted = cipher.iv + cipher.doFinal(plain)
            FileOutputStream(temp.toFile()).use { it.write(encrypted); it.fd.sync() }
            Files.move(temp,file(id).toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
        } finally { plain.fill(0); Files.deleteIfExists(temp) }
        Unit
    }
    fun load(id: String): ContinuitySourceContext? = synchronized(lock) {
        val file = file(id)
        if (!file.exists()) return@synchronized null
        require(file.length() in 29L..(ContinuitySourceCodec.MAX_BYTES+28).toLong())
        val bytes = file.readBytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,bytes.copyOfRange(0,12)))
        cipher.updateAAD(id.encodeToByteArray())
        val plain = cipher.doFinal(bytes,12,bytes.size-12)
        try { ContinuitySourceCodec.decode(plain) } finally { plain.fill(0) }
    }
    fun delete(id: String) = synchronized(lock) { Files.deleteIfExists(file(id).toPath()) }
    companion object { private val lock = Any() }
}
