package org.snetra.crypto

import org.snetra.model.SealedPayload
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Protocol v4 Cryptographic Sealing for S-NeTRA.
 *
 * Implements end-to-end cryptographic sealing of micro-packets over untrusted
 * or ad-hoc relay meshes:
 * - Ephemeral or persistent ECDH (NIST P-256 / secp256r1) key agreement.
 * - HKDF-style context-bound SHA-256 key derivation.
 * - Authenticated encryption via AES-256-GCM with 12-byte random IV and 128-bit tag.
 *
 * Relay nodes forward only outer routing envelopes without seeing plaintext transcripts
 * or operational triage payloads.
 */
class NodeCrypto(
    keyPairOverride: KeyPair? = null,
) {
    private val keyPair: KeyPair = keyPairOverride ?: generateEcKeyPair()
    val publicKey: String = encode(keyPair.public.encoded)

    /**
     * Seals a plaintext payload for the designated recipient.
     */
    fun seal(plaintext: String, recipientPublicKey: String, context: String): SealedPayload {
        val recipient = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decode(recipientPublicKey)))
        val agreement = KeyAgreement.getInstance("ECDH").apply {
            init(keyPair.private)
            doPhase(recipient, true)
        }
        val key = deriveKey(agreement.generateSecret(), context)
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD(context.toByteArray(StandardCharsets.UTF_8))
        }
        val content = plaintext.toByteArray(StandardCharsets.UTF_8)
        val ciphertext = cipher.doFinal(content)
        return SealedPayload(encode(iv), encode(ciphertext))
    }

    /**
     * Unseals a sealed payload received from the designated sender.
     */
    fun open(payload: SealedPayload, senderPublicKey: String, context: String): String {
        val sender = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decode(senderPublicKey)))
        val agreement = KeyAgreement.getInstance("ECDH").apply {
            init(keyPair.private)
            doPhase(sender, true)
        }
        val key = deriveKey(agreement.generateSecret(), context)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, decode(payload.iv)))
            updateAAD(context.toByteArray(StandardCharsets.UTF_8))
        }
        val content = cipher.doFinal(decode(payload.ciphertext))
        return String(content, StandardCharsets.UTF_8)
    }

    private fun deriveKey(sharedSecret: ByteArray, context: String): ByteArray = MessageDigest
        .getInstance("SHA-256")
        .digest(sharedSecret + "S-NeTRA-sealed-v1".toByteArray(StandardCharsets.UTF_8) + context.toByteArray(StandardCharsets.UTF_8))

    companion object {
        fun generateEcKeyPair(): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()

        fun encode(value: ByteArray): String = Base64.getEncoder().encodeToString(value)
        fun decode(value: String): ByteArray = Base64.getDecoder().decode(value)
    }
}
