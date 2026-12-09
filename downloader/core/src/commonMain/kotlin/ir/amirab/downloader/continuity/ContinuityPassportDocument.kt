package ir.amirab.downloader.continuity

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Single metadata-only .hget document. Legacy plain passports and development
 * joint-plan files are accepted on input; no separate joint file is exported.
 * No credentials, file bytes or local paths are serialized.
 */
@Serializable
data class ContinuityPassportDocument(
    val passport: ContinuityPassport,
    val jointPlan: ContinuityJointPlan? = null,
    val documentVersion: Int = 1,
    val freezes: List<JointFreeze> = emptyList(),
) {
    fun validate() {
        require(documentVersion == 1)
        val coverage = passport.validate()
        require(jointPlan != null || freezes.isEmpty())
        jointPlan?.let { plan ->
            plan.validate()
            val base = plan.base
            val m = passport.manifest
            val initial = base.manifest
            require(base.resourceFingerprint == passport.resourceFingerprint &&
                base.strongETag == passport.strongETag &&
                initial.downloadId == m.downloadId && initial.fileName == m.fileName &&
                initial.fileSize == m.fileSize && initial.expectedSha256 == m.expectedSha256)
            require(m.generation >= initial.generation)
            val claims = coverage.receipts.toHashSet()
            require(claims.containsAll(initial.receipts))
            require(claims.all(plan::accepts))
            validateFreezes(plan, passport, freezes)
        }
    }
}

object ContinuityDocumentCodec {
    private val json = Json { ignoreUnknownKeys = false }
    const val MAX_BYTES = ContinuityPassportCodec.MAX_BYTES
    fun encode(document: ContinuityPassportDocument): ByteArray {
        document.validate()
        // Keep old ordinary .hget readers compatible; only joint documents need the envelope.
        if (document.jointPlan == null) return ContinuityPassportCodec.encode(document.passport)
        return json.encodeToString(ContinuityPassportDocument.serializer(), document).encodeToByteArray()
            .also { require(it.size <= MAX_BYTES) }
    }
    fun decode(bytes: ByteArray): ContinuityPassportDocument {
        require(bytes.isNotEmpty() && bytes.size <= MAX_BYTES)
        val source = bytes.decodeToString(throwOnInvalidSequence = true)
        val root = json.parseToJsonElement(source) as? JsonObject ?: error("Invalid passport document")
        val result = when {
            "passport" in root -> json.decodeFromString(ContinuityPassportDocument.serializer(), source)
            "planId" in root -> ContinuityJointCodec.decode(bytes).let {
                ContinuityPassportDocument(it.base, it)
            }
            else -> ContinuityPassportDocument(ContinuityPassportCodec.decode(bytes))
        }
        result.validate()
        return result
    }
}
