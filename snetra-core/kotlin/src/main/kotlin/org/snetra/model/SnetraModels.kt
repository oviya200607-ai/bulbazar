package org.snetra.model

import java.util.UUID

/**
 * Message delivery and processing priority.
 */
enum class MessagePriority {
    NORMAL,
    EMERGENCY
}

/**
 * Direction of the message relative to the local node.
 */
enum class MessageDirection {
    SENT,
    RECEIVED,
    SYSTEM
}

/**
 * Lifecycle state of a radio message across the mesh transport.
 */
enum class DeliveryState {
    QUEUED,
    EXTERNAL_HANDOFF,
    SENT,
    ACKNOWLEDGED,
    READ,
    SPOKEN
}

/**
 * Standardized operational disaster and triage intents.
 */
enum class SemanticIntent(val wireCode: Int, val displayName: String) {
    UNKNOWN(0, "Unclassified speech"),
    GENERAL_ASSISTANCE(1, "Assistance required"),
    MEDICAL_ASSISTANCE(2, "Medical emergency"),
    FIRE_EMERGENCY(3, "Fire emergency"),
    RESCUE_TRAPPED(4, "People trapped"),
    WATER_REQUIRED(5, "Water required"),
    EVACUATE(6, "Evacuation"),
    LOCATION_UPDATE(7, "Location update"),
    SAFE_STATUS(8, "Safe status"),
    FOOD_REQUIRED(9, "Food required");

    companion object {
        fun fromWireCode(code: Int): SemanticIntent =
            entries.firstOrNull { it.wireCode == code } ?: UNKNOWN
    }
}

/**
 * Compact semantic extraction payload carrying intent, confidence, entities, and CRC.
 */
data class SemanticPayload(
    val schemaVersion: Int = 1,
    val intent: SemanticIntent,
    val confidence: Float,
    val entities: Map<String, String> = emptyMap(),
    val safetyFlags: Set<String> = emptySet(),
    val compactBytes: Int = 0,
)

/**
 * Radio message carrying linguistic transcript, routing metadata, and semantic triage vector.
 */
data class RadioMessage(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    val priority: MessagePriority = MessagePriority.NORMAL,
    val direction: MessageDirection = MessageDirection.SENT,
    val state: DeliveryState = DeliveryState.QUEUED,
    val sentAtMs: Long = System.currentTimeMillis(),
    val latencyMs: Long? = null,
    val packetBytes: Int = text.toByteArray(Charsets.UTF_8).size + 28,
    val semantic: SemanticPayload? = null,
    val recipientId: String? = null,
    val recipientName: String = "Everyone",
    val senderId: String? = null,
    val senderName: String = "S-NeTRA node",
    val readAtMs: Long? = null,
    val originalText: String? = null,
    val measuredTxBytes: Long? = null,
    val recordedDurationMs: Int = 0,
)

/**
 * Decoded payload arriving from physical radio link.
 */
data class IncomingPacket(
    val id: String,
    val text: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    val priority: MessagePriority,
    val sentAtMs: Long,
    val packetBytes: Int,
    val originId: String,
    val originName: String,
    val hopCount: Int,
    val maxHops: Int,
    val semantic: SemanticPayload?,
    val recipientId: String?,
    val recipientName: String,
)

/**
 * Sealed cryptographic container for relay-blind routing.
 */
data class SealedPayload(
    val iv: String,
    val ciphertext: String
)

/**
 * Wire frame abstraction representing all frame types supported by S-NeTRA.
 */
sealed interface WireFrame {
    data class Message(val packet: IncomingPacket) : WireFrame
    data class SealedMessage(
        val id: String,
        val sentAtMs: Long,
        val originId: String,
        val recipientId: String,
        val hopCount: Int,
        val maxHops: Int,
        val senderPublicKey: String,
        val payload: SealedPayload,
    ) : WireFrame
    data class Acknowledgement(val messageId: String, val receivedAtMs: Long) : WireFrame
    data class ReadReceipt(val messageId: String, val readAtMs: Long) : WireFrame
    data class Hello(
        val nodeId: String,
        val name: String,
        val languageCode: String,
        val publicKey: String?,
        val role: String,
        val compactWire: Boolean,
        val sessionWire: Boolean,
        val binarySpeech: Boolean,
        val stcts: Boolean,
    ) : WireFrame
    data class SpeechCompletion(val messageId: String) : WireFrame
    data class Probe(val id: String, val sentAtMs: Long) : WireFrame
    data class ProbeReply(val id: String, val sentAtMs: Long) : WireFrame
}
