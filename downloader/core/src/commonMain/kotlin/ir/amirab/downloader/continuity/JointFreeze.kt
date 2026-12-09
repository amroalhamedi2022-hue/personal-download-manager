package ir.amirab.downloader.continuity

import kotlinx.serialization.Serializable
import java.io.DataOutputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** A cooperative, durable stop acknowledgement. Portable metadata is trusted
 * only when explicitly exchanged with known participants; it is not a signature.
 * No acknowledgement is inferred from an offline timeout. */
@Serializable
data class JointFreeze(val deviceId: String, val receiptDigest: String, val bytesPerSecond: Long = 0) {
    init {
        require(deviceId.isNotBlank() && deviceId.length <= 128)
        require(receiptDigest.length == 64 && receiptDigest.all { it in '0'..'9' || it in 'a'..'f' })
        require(bytesPerSecond >= 0)
    }
    companion object {
        fun digest(deviceId: String, passport: ContinuityPassport): String {
            val receipts = passport.manifest.receipts.filter { it.deviceId == deviceId }.distinct()
                .sortedWith(compareBy<ContinuityReceipt> { it.range.start }.thenBy { it.range.endExclusive }.thenBy { it.sha256 })
            val hash = MessageDigest.getInstance("SHA-256")
            DataOutputStream(DigestOutputStream(object : OutputStream() {
                override fun write(b: Int) = Unit
                override fun write(b: ByteArray, off: Int, len: Int) = Unit
            }, hash)).use { out ->
                out.writeUTF("HG-freeze-v1"); out.writeUTF(deviceId)
                out.writeInt(receipts.size)
                for (receipt in receipts) {
                    out.writeLong(receipt.range.start); out.writeLong(receipt.range.endExclusive)
                    out.writeUTF(receipt.sha256)
                }
            }
            return hash.digest().continuityHex()
        }
    }
}

internal fun validateFreezes(plan: ContinuityJointPlan, passport: ContinuityPassport, freezes: List<JointFreeze>) {
    require(freezes.size <= plan.devices.size && freezes.map { it.deviceId }.distinct().size == freezes.size)
    val ids = plan.devices.map { it.id }.toSet()
    require(freezes.all { it.deviceId in ids && it.receiptDigest == JointFreeze.digest(it.deviceId, passport) }) {
        "Freeze acknowledgement disagrees with recorded progress"
    }
}

internal fun mergeFreezes(a: List<JointFreeze>, b: List<JointFreeze>): List<JointFreeze> {
    val result = (a + b).distinct()
    require(result.map { it.deviceId }.distinct().size == result.size) { "Conflicting freeze acknowledgement" }
    return result.sortedBy { it.deviceId }
}
