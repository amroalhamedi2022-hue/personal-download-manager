package com.abdownloadmanager.android.pages.continuity

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import ir.amirab.downloader.continuity.ContinuityPeerCredential
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Private no-backup directory; credentials are encrypted by an Android
 * Keystore key. Revocation deletes the local credential, not remote copies. */
internal class ContinuityPeerVault(context: Context, private val localId: String) {
    private val root = File(context.noBackupFilesDir, "continuity-peers")
    private val names = context.getSharedPreferences("continuity-peer-labels",Context.MODE_PRIVATE)
    fun labels(): Map<String,String> = ids().associateWith { id ->
        names.getString(id,null)?.takeIf { it.isNotBlank() } ?: "Device " + id.take(8)
    }
    fun rememberName(id: String,name: String) {
        require(id in ids())
        val clean = name.filterNot { it.isISOControl() }.trim().take(80)
        require(clean.isNotBlank())
        check(names.edit().putString(id,clean).commit())
    }
    private fun path(id: String): File {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
        return root.resolve("$id.peer")
    }
    private fun key(create: Boolean): SecretKey {
        val alias = "HyperGet.Continuity.PeerVault.v1"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create) { "Peer vault key unavailable" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }
    private fun aad(peerId: String) = ("HyperGet-peer-v1:" + localId + ":" + peerId).encodeToByteArray()

    @Synchronized fun ids(): List<String> =
        root.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".peer") }
            .map { it.name.removeSuffix(".peer") }.sorted()

    @Synchronized fun save(credential: ContinuityPeerCredential) {
        require(credential.localId == localId)
        require(root.isDirectory || root.mkdirs())
        val file = path(credential.peerId)
        // Never silently overwrite existing trust. Explicitly revoke first.
        check(!file.exists()) { "Peer already registered" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        cipher.updateAAD(aad(credential.peerId))
        val plain = credential.privateCode().encodeToByteArray()
        try {
            val iv = cipher.iv
            require(iv.size == 12)
            val bytes = iv + cipher.doFinal(plain)
            val tmp = Files.createTempFile(root.toPath(), ".peer-", ".tmp")
            try {
                FileOutputStream(tmp.toFile()).use { it.write(bytes); it.fd.sync() }
                Files.move(tmp, file.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } finally { Files.deleteIfExists(tmp) }
        } finally { plain.fill(0) }
    }

    @Synchronized fun load(peerId: String): ContinuityPeerCredential {
        val file = path(peerId)
        require(file.isFile && file.length() in 29..1024)
        val bytes = file.readBytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        cipher.updateAAD(aad(peerId))
        val plain = cipher.doFinal(bytes, 12, bytes.size - 12)
        return try {
            ContinuityPeerCredential.restore(localId, plain.decodeToString(throwOnInvalidSequence = true))
                .also { require(it.peerId == peerId) }
        } finally { plain.fill(0) }
    }

    @Synchronized fun revoke(peerId: String) {
        Files.deleteIfExists(path(peerId).toPath())
        names.edit().remove(peerId).apply()
    }
}
