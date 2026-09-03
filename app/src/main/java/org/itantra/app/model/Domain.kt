package org.itantra.app.model

import java.util.UUID
import org.itantra.app.translation.TranslationMethod

data class LanguageOption(
    val code: String,
    val englishName: String,
    val nativeName: String,
)

val SupportedLanguages = listOf(
    LanguageOption("en", "English", "English"),
    LanguageOption("hi", "Hindi", "हिन्दी"),
    LanguageOption("gu", "Gujarati", "ગુજરાતી"),
    LanguageOption("mr", "Marathi", "मराठी"),
    LanguageOption("kn", "Kannada", "ಕನ್ನಡ"),
    LanguageOption("ml", "Malayalam", "മലയാളം"),
    LanguageOption("ta", "Tamil", "தமிழ்"),
    LanguageOption("te", "Telugu", "తెలుగు"),
    LanguageOption("or", "Odia", "ଓଡ଼ିଆ"),
    LanguageOption("bn", "Bengali", "বাংলা"),
)

/** Languages with speech recognition and speech playback bundled in the base APK. */
val OfflineVoiceLanguages = listOf("en", "hi", "ta", "te", "kn", "ml").map { code ->
    requireNotNull(SupportedLanguages.firstOrNull { it.code == code })
}

enum class MessagePriority { NORMAL, EMERGENCY }
enum class MessageDirection { SENT, RECEIVED, SYSTEM }
enum class DeliveryState { QUEUED, EXTERNAL_HANDOFF, SENT, ACKNOWLEDGED, READ, SPOKEN }
enum class ConversationMode { PUSH_TO_TALK, CONTINUOUS }
enum class LinkKind { WIFI_DIRECT, BLUETOOTH, LORA }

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
        fun fromWireCode(code: Int): SemanticIntent = entries.firstOrNull { it.wireCode == code } ?: UNKNOWN
    }
}

data class SemanticPayload(
    val schemaVersion: Int = 1,
    val intent: SemanticIntent,
    val confidence: Float,
    val entities: Map<String, String> = emptyMap(),
    val safetyFlags: Set<String> = emptySet(),
    val compactBytes: Int = 0,
)

data class RadioMessage(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    val priority: MessagePriority = MessagePriority.NORMAL,
    val direction: MessageDirection,
    val state: DeliveryState = DeliveryState.QUEUED,
    val sentAtMs: Long = System.currentTimeMillis(),
    val latencyMs: Long? = null,
    val packetBytes: Int = text.toByteArray(Charsets.UTF_8).size + 28,
    val semantic: SemanticPayload? = null,
    val recipientId: String? = null,
    val recipientName: String = "Everyone",
    val senderId: String? = null,
    val senderName: String = "iTantra phone",
    val readAtMs: Long? = null,
    val originalText: String? = null,
    val translationMethod: TranslationMethod = TranslationMethod.NONE,
    val translationConfidence: Float = 1f,
)

fun List<RadioMessage>.conversationWith(contactId: String?): List<RadioMessage> = filter { message ->
    when (message.direction) {
        MessageDirection.SENT -> message.recipientId == contactId
        MessageDirection.RECEIVED -> if (contactId == null) {
            message.recipientId == null
        } else {
            message.senderId == contactId && message.recipientId != null
        }
        MessageDirection.SYSTEM -> false
    }
}

data class EmergencyPreset(
    val title: String,
    val text: String,
    val code: Int,
    val localized: Map<String, String> = emptyMap(),
)

fun EmergencyPreset.textFor(languageCode: String): String = localized[languageCode] ?: text

val EmergencyPresets = listOf(
    EmergencyPreset("Medical", "Urgent medical assistance required at my location.", 1, mapOf(
        "hi" to "मेरे स्थान पर तत्काल चिकित्सा सहायता की आवश्यकता है।",
    )),
    EmergencyPreset("Fire", "Fire emergency. Evacuate the area and send assistance.", 2, mapOf(
        "hi" to "आग लगी है। क्षेत्र खाली करें और सहायता भेजें।",
    )),
    EmergencyPreset("Trapped", "People are trapped. Rescue support is required.", 3, mapOf(
        "hi" to "लोग फँसे हुए हैं। बचाव सहायता की आवश्यकता है।",
    )),
    EmergencyPreset("Water", "Safe drinking water is urgently required.", 4, mapOf(
        "hi" to "स्वच्छ पेयजल की तत्काल आवश्यकता है।",
    )),
)
