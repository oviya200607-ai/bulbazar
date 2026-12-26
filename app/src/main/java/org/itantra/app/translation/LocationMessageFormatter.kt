package org.itantra.app.translation

import org.itantra.app.model.SemanticIntent
import org.itantra.app.model.SemanticPayload
import java.util.Locale

/**
 * Deterministic multilingual formatter for GPS / battery location messages across all 11
 * iTantra languages. Prevents neural MT from dropping or mangling GPS coordinates while
 * ensuring both displayed text and spoken TTS adapt cleanly to the listener's language.
 */
object LocationMessageFormatter {

    private data class LocationVocab(
        val locationLabel: String,
        val lastKnown: String,
        val unavailable: String,
        val accuracy: String,
        val battery: String,
        val meters: String,
    )

    private val vocabByLang: Map<String, LocationVocab> = mapOf(
        "en" to LocationVocab("Location", "Last known location", "Location unavailable", "Accuracy", "Battery", "meters"),
        "hi" to LocationVocab("स्थान", "अंतिम ज्ञात स्थान", "स्थान अनुपलब्ध", "सटीकता", "बैटरी", "मीटर"),
        "ta" to LocationVocab("இருப்பிடம்", "கடைசியாக அறியப்பட்ட இடம்", "இருப்பிடம் கிடைக்கவில்லை", "துல்லியம்", "பேட்டரி", "மீட்டர்"),
        "te" to LocationVocab("స్థానం", "చివరిగా తెలిసిన ప్రదేశం", "స్థానం అందుబాటులో లేదు", "ఖచ్చితత్వం", "బ్యాటరీ", "మీటర్లు"),
        "kn" to LocationVocab("ಸ್ಥಳ", "ಕೊನೆಯದಾಗಿ ತಿಳಿದಿರುವ ಸ್ಥಳ", "ಸ್ಥಳ ಲಭ್ಯವಿಲ್ಲ", "ನಿಖರತೆ", "ಬ್ಯಾಟರಿ", "ಮೀಟರ್"),
        "ml" to LocationVocab("സ്ഥാനം", "അവസാനം അറിഞ്ഞ സ്ഥാനം", "സ്ഥാനം ലഭ്യമല്ല", "കൃത്യത", "ബാറ്ററി", "മീറ്റർ"),
        "bn" to LocationVocab("অবস্থান", "সর্বশেষ জানা অবস্থান", "অবস্থান অনুপলব্ধ", "নির্ভুলতা", "ব্যাটারি", "মিটার"),
        "mr" to LocationVocab("स्थान", "शेवटचे ज्ञात स्थान", "स्थान अनुपलब्ध", "अचूकता", "बॅटरी", "मीटर"),
        "gu" to LocationVocab("સ્થાન", "છેલ્લું જાણીતું સ્થાન", "સ્થાન અનુપલબ્ધ", "ચોકસાઈ", "બેટરી", "મીટર"),
        "pa" to LocationVocab("ਟਿਕਾਣਾ", "ਆਖਰੀ ਜਾਣਿਆ ਟਿਕਾਣਾ", "ਟਿਕਾਣਾ ਅਣਉਪਲਬਧ", "ਸ਼ੁੱਧਤਾ", "ਬੈਟਰੀ", "ਮੀਟਰ"),
        "or" to LocationVocab("ସ୍ଥାନ", "ଶେଷ ଜ୍ଞାତ ସ୍ଥାନ", "ସ୍ଥାନ ଅନୁପଲବ୍ଧ", "ସଠିକତା", "ବ୍ୟାଟେରୀ", "ମିଟର"),
    )

    private val coordRegex = Regex("(-?\\d{1,3}\\.\\d+)\\s*,\\s*(-?\\d{1,3}\\.\\d+)")
    private val accuracyRegex = Regex("(?:±|accuracy[:\\s]*)(\\d+)\\s*m", RegexOption.IGNORE_CASE)
    private val batteryRegex = Regex("(?:battery|बैटरी|பேட்டரி|ಬ್ಯಾಟರಿ|బ్యాటరీ|ബാറ്ററി|ব্যাটারি|बॅटरी|બેટરી|ਬੈਟਰੀ|ବ୍ୟାଟେରୀ)[:\\s]*(\\d{1,3})%", RegexOption.IGNORE_CASE)

    fun isLocationMessage(text: String, semantic: SemanticPayload?): Boolean {
        val entities = semantic?.entities.orEmpty()
        if (entities["isLocation"] == "true") return true
        val trimmed = text.trimStart()
        val hasPin = trimmed.startsWith("📍")
        if (hasPin) return true
        if (semantic?.intent == SemanticIntent.LOCATION_UPDATE &&
            (entities.containsKey("latitude") || entities["locationUnavailable"] == "true")
        ) {
            return true
        }
        return false
    }

    fun formatDisplay(text: String, semantic: SemanticPayload?, targetLanguage: String): String {
        val vocab = vocabByLang[targetLanguage] ?: vocabByLang.getValue("en")
        val parsed = extractFields(text, semantic)
        val batSuffix = parsed.batteryPct?.let { " · ${vocab.battery}: $it%" } ?: ""
        return if (parsed.lat != null && parsed.lon != null) {
            val coords = String.format(Locale.US, "%.5f, %.5f", parsed.lat, parsed.lon)
            val details = buildList {
                parsed.accuracyMeters?.let { add("±${it}m") }
                if (parsed.isLastKnown) add(vocab.lastKnown)
            }.joinToString(" · ")
            val detailGroup = if (details.isNotEmpty() || batSuffix.isNotEmpty()) {
                val combined = listOfNotNull(
                    details.takeIf { it.isNotEmpty() },
                    parsed.batteryPct?.let { "${vocab.battery}: $it%" },
                ).joinToString(" · ")
                " ($combined)"
            } else {
                ""
            }
            "📍 ${vocab.locationLabel}: $coords$detailGroup"
        } else if (parsed.unavailable || text.trimStart().startsWith("📍")) {
            "📍 ${vocab.unavailable}.$batSuffix"
        } else {
            text
        }
    }

    fun formatSpeech(text: String, semantic: SemanticPayload?, targetLanguage: String): String {
        val vocab = vocabByLang[targetLanguage] ?: vocabByLang.getValue("en")
        val parsed = extractFields(text, semantic)
        return if (parsed.lat != null && parsed.lon != null) {
            val coords = String.format(Locale.US, "%.5f, %.5f", parsed.lat, parsed.lon)
            buildList {
                add("${vocab.locationLabel}: $coords")
                if (parsed.isLastKnown) add(vocab.lastKnown)
                parsed.accuracyMeters?.let { add("${vocab.accuracy} $it ${vocab.meters}") }
                parsed.batteryPct?.let { add("${vocab.battery} $it%") }
            }.joinToString(", ")
        } else if (parsed.unavailable || text.trimStart().startsWith("📍")) {
            buildList {
                add(vocab.unavailable)
                parsed.batteryPct?.let { add("${vocab.battery} $it%") }
            }.joinToString(", ")
        } else {
            text.removePrefix("📍").trim()
        }
    }

    private data class ParsedLocation(
        val lat: Double?,
        val lon: Double?,
        val accuracyMeters: Int?,
        val isLastKnown: Boolean,
        val batteryPct: Int?,
        val unavailable: Boolean,
    )

    private fun extractFields(text: String, semantic: SemanticPayload?): ParsedLocation {
        val entities = semantic?.entities.orEmpty()
        var lat = entities["latitude"]?.toDoubleOrNull()
        var lon = entities["longitude"]?.toDoubleOrNull()
        if (lat == null || lon == null) {
            coordRegex.find(text)?.let { match ->
                lat = match.groupValues[1].toDoubleOrNull()
                lon = match.groupValues[2].toDoubleOrNull()
            }
        }
        val accuracyMeters = entities["accuracy"]?.toIntOrNull()
            ?: accuracyRegex.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val isLastKnown = entities["isLastKnown"] == "true" ||
            vocabByLang.values.any { text.contains(it.lastKnown, ignoreCase = true) }
        val batteryPct = entities["battery"]?.toIntOrNull()
            ?: batteryRegex.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val unavailable = entities["locationUnavailable"] == "true" ||
            (lat == null && text.trimStart().startsWith("📍"))
        return ParsedLocation(lat, lon, accuracyMeters, isLastKnown, batteryPct, unavailable)
    }
}
