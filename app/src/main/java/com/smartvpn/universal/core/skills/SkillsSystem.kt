package com.smartvpn.universal.core.skills

import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

class SkillsSystem {
    data class ExtractionSkill(
        val skillId: String,
        val version: String,
        val downloadUrl: String,
        val payload: ByteArray,
        val signatureBase64: String
    )

    fun selfTestRsaVerifier(): Boolean {
        return try {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048)
            val pair = kpg.generateKeyPair()
            val payload = "smartvpn-skill-probe".toByteArray(Charsets.UTF_8)
            val signer = Signature.getInstance("SHA256withRSA")
            signer.initSign(pair.private)
            signer.update(payload)
            val sig = Base64.encodeToString(signer.sign(), Base64.NO_WRAP)
            verifyAndInstallSkill(
                ExtractionSkill("core-probe", "1.0.0", "", payload, sig),
                pair.public.encoded
            )
        } catch (_: Exception) {
            false
        }
    }

    fun verifyAndInstallSkill(skill: ExtractionSkill, publicKeyBytes: ByteArray): Boolean {
        return try {
            val keySpec = X509EncodedKeySpec(publicKeyBytes)
            val keyFactory = KeyFactory.getInstance("RSA")
            val publicKey = keyFactory.generatePublic(keySpec)

            val signature = Signature.getInstance("SHA256withRSA")
            signature.initVerify(publicKey)
            signature.update(skill.payload)

            val sigBytes = Base64.decode(skill.signatureBase64, Base64.DEFAULT)
            signature.verify(sigBytes)
        } catch (_: Exception) {
            false
        }
    }
}
