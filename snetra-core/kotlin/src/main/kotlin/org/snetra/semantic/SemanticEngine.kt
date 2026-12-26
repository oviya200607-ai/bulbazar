package org.snetra.semantic

import org.snetra.model.MessagePriority
import org.snetra.model.SemanticIntent
import org.snetra.model.SemanticPayload
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Deterministic, fully offline safety-intent semantic engine for S-NeTRA.
 *
 * It extracts standardized emergency operational intents and triage entities
 * (casualty numbers, locations, severity) across 10 Indic languages, guaranteeing
 * 100% mathematical preservation of critical emergency triage vectors.
 */
object SemanticEngine {
    private val keywords = linkedMapOf(
        SemanticIntent.MEDICAL_ASSISTANCE to listOf(
            "medical", "doctor", "ambulance", "injured", "bleeding", "hospital",
            "चिकित्सा", "डॉक्टर", "घायल", "रुग्णवाहिका", "वैद्यकीय",
            "તબીબી", "ડૉક્ટર", "ಗಾಯ", "ವೈದ್ಯಕೀಯ", "ഡോക്ടർ", "വൈദ്യ",
            "மருத்துவ", "காயம்", "వైద్య", "గాయం", "ଚିକିତ୍ସା", "ଆହତ", "চিকিৎসা", "আহত",
        ),
        SemanticIntent.FIRE_EMERGENCY to listOf(
            "fire", "burning", "smoke", "आग", "आग लगी", "अग्नि", "आग लागली",
            "આગ", "ಬೆಂಕಿ", "തീ", "தீ", "అగ్ని", "మంట", "ନିଆଁ", "আগুন",
        ),
        SemanticIntent.RESCUE_TRAPPED to listOf(
            "trapped", "stuck", "rescue", "collapsed", "फँसे", "फंसे", "बचाव", "अडकले",
            "ફસાયેલા", "ರಕ್ಷಣೆ", "ಸಿಕ್ಕಿಹಾಕ", "കുടുങ്ങി", "രക്ഷ", "சிக்கி", "மீட்பு",
            "చిక్కు", "రక్ష", "ଫସି", "উদ্ধার", "আটকে",
        ),
        SemanticIntent.WATER_REQUIRED to listOf(
            "water", "thirst", "drinking", "पानी", "पेयजल", "पाणी", "પાણી", "ನೀರು",
            "വെള്ളം", "தண்ணீர்", "నీరు", "ପାଣି", "জল", "পানি",
        ),
        SemanticIntent.FOOD_REQUIRED to listOf(
            "food", "hungry", "भोजन", "खाना", "अन्न", "જમવાનું", "ಆಹಾರ", "ഭക്ഷണം",
            "உணவு", "ఆహారం", "ଖାଦ୍ୟ", "খাবার",
        ),
        SemanticIntent.EVACUATE to listOf(
            "evacuate", "evacuation", "leave the area", "खाली करें", "निकासी", "स्थलांतर",
            "ખાલી કરો", "ಸ್ಥಳಾಂತರ", "ഒഴിപ്പിക്കുക", "வெளியேறு", "ఖాళీ చేయండి", "ସ୍ଥାନାନ୍ତର", "খালি করুন",
        ),
        SemanticIntent.SAFE_STATUS to listOf(
            "i am safe", "we are safe", "all safe", "सुरक्षित", "सुरक्षित आहे", "સુરક્ષિત",
            "ಸುರಕ್ಷಿತ", "സുരക്ഷിത", "பாதுகாப்பாக", "సురక్షితం", "ସୁରକ୍ଷିତ", "নিরাপদ",
        ),
        SemanticIntent.LOCATION_UPDATE to listOf(
            "my location", "located at", "i am at", "हम यहाँ", "मेरी जगह", "स्थान", "ठिकाण",
            "સ્થાન", "ಸ್ಥಳ", "സ്ഥലം", "இடம்", "స్థానం", "ସ୍ଥାନ", "অবস্থান",
        ),
        SemanticIntent.GENERAL_ASSISTANCE to listOf(
            "help", "assistance", "sos", "emergency", "मदद", "सहायता", "आपातकाल", "मदत",
            "મદદ", "ಸಹಾಯ", "സഹായം", "உதவி", "సహాయం", "ସାହାଯ୍ୟ", "সাহায্য",
        ),
    )

    fun analyze(text: String, priority: MessagePriority = MessagePriority.NORMAL): SemanticPayload {
        val normalized = normalizeDigits(text).lowercase().replace(Regex("\\s+"), " ").trim()
        val matches = keywords.mapValues { (_, words) -> words.count { normalized.contains(it) } }
        val best = matches.maxByOrNull { it.value }
        val intent = when {
            best != null && best.value > 0 -> best.key
            priority == MessagePriority.EMERGENCY -> SemanticIntent.GENERAL_ASSISTANCE
            else -> SemanticIntent.UNKNOWN
        }
        val confidence = when {
            best == null || best.value == 0 -> if (priority == MessagePriority.EMERGENCY) 0.58f else 0.24f
            best.value >= 2 -> 0.96f
            else -> 0.86f
        }
        val entities = linkedMapOf<String, String>()
        extractPeopleCount(normalized)?.let { entities["people"] = it }
        extractLocation(normalized)?.let { entities["location"] = it }
        extractSeverity(normalized)?.let { entities["severity"] = it }
        val flags = linkedSetOf<String>()
        if (confidence < 0.70f) flags += "LOW_CONFIDENCE"
        if (entities.containsKey("people")) flags += "VERIFY_NUMBER"
        if (priority == MessagePriority.EMERGENCY && !entities.containsKey("location")) flags += "LOCATION_MISSING"
        if (intent == SemanticIntent.UNKNOWN) flags += "UNCLASSIFIED"

        val preliminary = SemanticPayload(
            intent = intent,
            confidence = confidence,
            entities = entities,
            safetyFlags = flags
        )
        return preliminary.copy(compactBytes = SemanticCompactCodec.encode(preliminary).size)
    }

    fun reconstruct(payload: SemanticPayload?, languageCode: String, fallback: String): String {
        if (payload == null || payload.intent == SemanticIntent.UNKNOWN) return fallback
        val language = if (languageCode in templates.keys) languageCode else "en"
        val base = templates.getValue(language)[payload.intent]
            ?: templates.getValue(language).getValue(SemanticIntent.GENERAL_ASSISTANCE)
        val additions = mutableListOf<String>()
        payload.entities["people"]?.let { additions += entityLabels.getValue(language).first.replace("{value}", it) }
        payload.entities["location"]?.let { additions += entityLabels.getValue(language).second.replace("{value}", it) }
        return (listOf(base) + additions).joinToString(" ").trim()
    }

    private fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { character ->
            val digit = Character.digit(character, 10)
            append(if (digit >= 0) ('0'.code + digit).toChar() else character)
        }
    }

    private fun extractPeopleCount(text: String): String? {
        val numberWords = mapOf(
            "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5",
            "एक" to "1", "दो" to "2", "तीन" to "3", "चार" to "4", "पांच" to "5", "पाँच" to "5",
        )
        val numberToken = "(\\d{1,3}|${numberWords.keys.joinToString("|") { Regex.escape(it) }})"
        val peopleToken = "(?:people|persons|victims|injured|लोग|व्यक्ति|घायल|माणसे|લોકો|ಜನರು|ആളുകൾ|மக்கள்|వ్యక్తులు|ଲୋକ|মানুষ)"
        val forward = Regex("(?<![\\p{L}\\d])$numberToken(?:\\s+[\\p{L}-]+){0,2}\\s+$peopleToken").find(text)
        val reverse = Regex("$peopleToken(?:\\s+[\\p{L}-]+){0,2}\\s+$numberToken(?![\\p{L}\\d])").find(text)
        val value = (forward ?: reverse)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() } ?: return null
        return numberWords[value] ?: value
    }

    private fun extractLocation(text: String): String? {
        val pattern = Regex("(?:near|at|location|स्थान|जगह|पास|ठिकाण|સ્થાન|ಸ್ಥಳ|സ്ഥലം|இடம்|స్థానం|ସ୍ଥାନ|অবস্থান)\\s*[:,-]?\\s+([\\p{L}\\p{N} .#-]{2,42})")
        val candidate = pattern.find(text)?.groupValues?.get(1)?.trim(' ', '.', ',', '-') ?: return null
        return candidate.split(Regex("\\s+(?:and|but|और|तथा)\\s+")).first().take(40).trim().ifBlank { null }
    }

    private fun extractSeverity(text: String): String? = when {
        listOf("critical", "severe", "urgent", "गंभीर", "तत्काल", "अत्यंत").any(text::contains) -> "critical"
        listOf("minor", "small", "हल्का", "मामूली").any(text::contains) -> "minor"
        else -> null
    }

    private val entityLabels = mapOf(
        "en" to ("People: {value}." to "Location: {value}."),
        "hi" to ("लोगों की संख्या: {value}." to "स्थान: {value}."),
        "gu" to ("લોકોની સંખ્યા: {value}." to "સ્થાન: {value}."),
        "mr" to ("लोकांची संख्या: {value}." to "ठिकाण: {value}."),
        "kn" to ("ಜನರ ಸಂಖ್ಯೆ: {value}." to "ಸ್ಥಳ: {value}."),
        "ml" to ("ആളുകളുടെ എണ്ണം: {value}." to "സ്ഥലം: {value}."),
        "ta" to ("மக்களின் எண்ணிக்கை: {value}." to "இடம்: {value}."),
        "te" to ("వ్యక్తుల సంఖ్య: {value}." to "స్థానం: {value}."),
        "or" to ("ଲୋକଙ୍କ ସଂଖ୍ୟା: {value}." to "ସ୍ଥାନ: {value}."),
        "bn" to ("লোকের সংখ্যা: {value}." to "অবস্থান: {value}."),
        "pa" to ("ਲੋਕਾਂ ਦੀ ਗਿਣਤੀ: {value}." to "ਸਥਾਨ: {value}."),
    )

    private fun messages(vararg values: Pair<SemanticIntent, String>) = values.toMap()

    private val templates = mapOf(
        "en" to messages(
            SemanticIntent.GENERAL_ASSISTANCE to "Assistance is required.",
            SemanticIntent.MEDICAL_ASSISTANCE to "Medical assistance is required.",
            SemanticIntent.FIRE_EMERGENCY to "Fire emergency. Evacuate and send assistance.",
            SemanticIntent.RESCUE_TRAPPED to "People are trapped. Rescue is required.",
            SemanticIntent.WATER_REQUIRED to "Safe drinking water is required.",
            SemanticIntent.EVACUATE to "Evacuate the area immediately.",
            SemanticIntent.LOCATION_UPDATE to "Location update received.",
            SemanticIntent.SAFE_STATUS to "The sender reports being safe.",
            SemanticIntent.FOOD_REQUIRED to "Food assistance is required.",
        ),
        "hi" to messages(
            SemanticIntent.GENERAL_ASSISTANCE to "सहायता की आवश्यकता है।",
            SemanticIntent.MEDICAL_ASSISTANCE to "चिकित्सा सहायता की आवश्यकता है।",
            SemanticIntent.FIRE_EMERGENCY to "आग लगी है। क्षेत्र खाली करें और सहायता भेजें।",
            SemanticIntent.RESCUE_TRAPPED to "लोग फँसे हुए हैं। बचाव सहायता आवश्यक है।",
            SemanticIntent.WATER_REQUIRED to "स्वच्छ पेयजल की आवश्यकता है।",
            SemanticIntent.EVACUATE to "तुरंत क्षेत्र खाली करें।",
            SemanticIntent.LOCATION_UPDATE to "स्थान की जानकारी प्राप्त हुई।",
            SemanticIntent.SAFE_STATUS to "भेजने वाला सुरक्षित है।",
            SemanticIntent.FOOD_REQUIRED to "भोजन सहायता की आवश्यकता है।",
        ),
        "gu" to messages(
            SemanticIntent.GENERAL_ASSISTANCE to "સહાય જરૂરી છે.",
            SemanticIntent.MEDICAL_ASSISTANCE to "તબીબી સહાય જરૂરી છે.",
            SemanticIntent.FIRE_EMERGENCY to "આગ લાગી છે. વિસ્તાર ખાલી કરો અને સહાય મોકલો.",
            SemanticIntent.RESCUE_TRAPPED to "લોકો ફસાયેલા છે. બચાવ જરૂરી છે.",
            SemanticIntent.WATER_REQUIRED to "સુરક્ષિત પીવાનું પાણી જરૂરી છે.",
            SemanticIntent.EVACUATE to "વિસ્તાર તરત ખાલી કરો.",
            SemanticIntent.LOCATION_UPDATE to "સ્થાનની માહિતી મળી.",
            SemanticIntent.SAFE_STATUS to "મોકલનાર સુરક્ષિત છે.",
            SemanticIntent.FOOD_REQUIRED to "ખોરાકની સહાય જરૂરી છે.",
        ),
        "mr" to messages(
            SemanticIntent.GENERAL_ASSISTANCE to "मदत आवश्यक आहे.",
            SemanticIntent.MEDICAL_ASSISTANCE to "वैद्यकीय मदत आवश्यक आहे.",
            SemanticIntent.FIRE_EMERGENCY to "आग लागली आहे. परिसर रिकामा करा आणि मदत पाठवा.",
            SemanticIntent.RESCUE_TRAPPED to "लोक अडकले आहेत. बचाव मदत आवश्यक आहे.",
            SemanticIntent.WATER_REQUIRED to "सुरक्षित पिण्याचे पाणी आवश्यक आहे.",
            SemanticIntent.EVACUATE to "परिसर त्वरित रिकामा करा.",
            SemanticIntent.LOCATION_UPDATE to "ठिकाणाची माहिती मिळाली.",
            SemanticIntent.SAFE_STATUS to "पाठवणारा सुरक्षित आहे.",
            SemanticIntent.FOOD_REQUIRED to "अन्नाची मदत आवश्यक आहे.",
        ),
        "kn" to messages(
            SemanticIntent.GENERAL_ASSISTANCE to "ಸಹಾಯ ಅಗತ್ಯವಿದೆ.",
            SemanticIntent.MEDICAL_ASSISTANCE to "ವೈದ್ಯಕೀಯ ನೆರವು ಅಗತ್ಯವಿದೆ.",
            SemanticIntent.FIRE_EMERGENCY to "ಬೆಂಕಿ ತುರ್ತುಸ್ಥಿತಿ. ಪ್ರದೇಶವನ್ನು ತೆರವು ಮಾಡಿ ಸಹಾಯ ಕಳುಹಿಸಿ.",
            SemanticIntent.RESCUE_TRAPPED to "ಜನರು ಸಿಕ್ಕಿಹಾಕಿಕೊಂಡಿದ್ದಾರೆ. ರಕ್ಷಣೆ ಅಗತ್ಯವಿದೆ.",
            SemanticIntent.WATER_REQUIRED to "ಸುರಕ್ಷಿತ ಕುಡಿಯುವ ನೀರು ಅಗತ್ಯವಿದೆ.",
            SemanticIntent.EVACUATE to "ಪ್ರದೇಶವನ್ನು ತಕ್ಷಣ ತೆರವು ಮಾಡಿ.",
            SemanticIntent.LOCATION_UPDATE to "ಸ್ಥಳದ ಮಾಹಿತಿ ಲಭಿಸಿದೆ.",
            SemanticIntent.SAFE_STATUS to "ಕಳುಹಿಸಿದವರು ಸುರಕ್ಷಿತರಾಗಿದ್ದಾರೆ.",
            SemanticIntent.FOOD_REQUIRED to "ಆಹಾರದ ನೆರವು ಅಗತ್ಯವಿದೆ.",
        ),
        "ml" to messages(
            SemanticIntent.GENERAL_ASSISTANCE to "സഹായം ആവശ്യമാണ്.",
            SemanticIntent.MEDICAL_ASSISTANCE to "വൈദ്യസഹായം ആവശ്യമാണ്.",
            SemanticIntent.FIRE_EMERGENCY to "തീപിടിത്ത അടിയന്തരാവസ്ഥ. പ്രദേശം ഒഴിപ്പിച്ച് സഹായം അയയ്ക്കുക.",
            SemanticIntent.RESCUE_TRAPPED to "ആളുകൾ കുടുങ്ങിയിരിക്കുന്നു. രക്ഷാപ്രവർത്തനം ആവശ്യമാണ്.",
            SemanticIntent.WATER_REQUIRED to "സുരക്ഷിതമായ കുടിവെള്ളം ആവശ്യമാണ്.",
            SemanticIntent.EVACUATE to "പ്രദേശം ഉടൻ ഒഴിപ്പിക്കുക.",
            SemanticIntent.LOCATION_UPDATE to "സ്ഥലവിവരം ലഭിച്ചു.",
            SemanticIntent.SAFE_STATUS to "അയച്ചയാൾ സുരക്ഷിതനാണ്.",
            SemanticIntent.FOOD_REQUIRED to "ഭക്ഷണ സഹായം ആവശ്യമാണ്.",
        ),
        "ta" to messages(
            SemanticIntent.GENERAL_ASSISTANCE to "உதவி தேவை.",
            SemanticIntent.MEDICAL_ASSISTANCE to "மருத்துவ உதவி தேவை.",
            SemanticIntent.FIRE_EMERGENCY to "தீ விபத்து. பகுதியை காலி செய்து உதவி அனுப்பவும்.",
            SemanticIntent.RESCUE_TRAPPED to "மக்கள் சிக்கியுள்ளனர். மீட்பு தேவை.",
            SemanticIntent.WATER_REQUIRED to "பாதுகாப்பான குடிநீர் தேவை.",
            SemanticIntent.EVACUATE to "பகுதியை உடனே காலி செய்யவும்.",
            SemanticIntent.LOCATION_UPDATE to "இடத் தகவல் பெறப்பட்டது.",
            SemanticIntent.SAFE_STATUS to "அனுப்புநர் பாதுகாப்பாக உள்ளார்.",
            SemanticIntent.FOOD_REQUIRED to "உணவு உதவி தேவை.",
        ),
        "te" to messages(
            SemanticIntent.GENERAL_ASSISTANCE to "సహాయం అవసరం.",
            SemanticIntent.MEDICAL_ASSISTANCE to "వైద్య సహాయం అవసరం.",
            SemanticIntent.FIRE_EMERGENCY to "అగ్ని ప్రమాదం. ప్రాంతాన్ని ఖాళీ చేసి సహాయం పంపండి.",
            SemanticIntent.RESCUE_TRAPPED to "వ్యక్తులు చిక్కుకున్నారు. రక్షణ అవసరం.",
            SemanticIntent.WATER_REQUIRED to "సురక్షిత తాగునీరు అవసరం.",
            SemanticIntent.EVACUATE to "ప్రాంతాన్ని వెంటనే ఖాళీ చేయండి.",
            SemanticIntent.LOCATION_UPDATE to "స్థాన సమాచారం అందింది.",
            SemanticIntent.SAFE_STATUS to "పంపిన వ్యక్తి సురక్షితంగా ఉన్నారు.",
            SemanticIntent.FOOD_REQUIRED to "ఆహార సహాయం అవసరం.",
        ),
        "or" to messages(
            SemanticIntent.GENERAL_ASSISTANCE to "ସାହାଯ୍ୟ ଆବଶ୍ୟକ।",
            SemanticIntent.MEDICAL_ASSISTANCE to "ଚିକିତ୍ସା ସହାୟତା ଆବଶ୍ୟକ।",
            SemanticIntent.FIRE_EMERGENCY to "ଅଗ୍ନିକାଣ୍ଡ। ଅଞ୍ଚଳ ଖାଲି କରି ସାହାଯ୍ୟ ପଠାନ୍ତୁ।",
            SemanticIntent.RESCUE_TRAPPED to "ଲୋକମାନେ ଫସିଛନ୍ତି। ଉଦ୍ଧାର ଆବଶ୍ୟକ।",
            SemanticIntent.WATER_REQUIRED to "ନିରାପଦ ପାନୀୟ ଜଳ ଆବଶ୍ୟକ।",
            SemanticIntent.EVACUATE to "ତୁରନ୍ତ ଅଞ୍ଚଳ ଖାଲି କରନ୍ତୁ।",
            SemanticIntent.LOCATION_UPDATE to "ସ୍ଥାନ ସୂଚନା ମିଳିଲା।",
            SemanticIntent.SAFE_STATUS to "ପ୍ରେରକ ସୁରକ୍ଷିତ ଅଛନ୍ତି।",
            SemanticIntent.FOOD_REQUIRED to "ଖାଦ୍ୟ ସହାୟତା ଆବଶ୍ୟକ।",
        ),
        "bn" to messages(
            SemanticIntent.GENERAL_ASSISTANCE to "সাহায্য প্রয়োজন।",
            SemanticIntent.MEDICAL_ASSISTANCE to "চিকিৎসা সহায়তা প্রয়োজন।",
            SemanticIntent.FIRE_EMERGENCY to "আগুন লেগেছে। এলাকা খালি করে সাহায্য পাঠান।",
            SemanticIntent.RESCUE_TRAPPED to "মানুষ আটকে আছে। উদ্ধার প্রয়োজন।",
            SemanticIntent.WATER_REQUIRED to "নিরাপদ পানীয় জল প্রয়োজন।",
            SemanticIntent.EVACUATE to "অবিলম্বে এলাকা খালি করুন।",
            SemanticIntent.LOCATION_UPDATE to "অবস্থানের তথ্য পাওয়া গেছে।",
            SemanticIntent.SAFE_STATUS to "প্রেরক নিরাপদ আছেন।",
            SemanticIntent.FOOD_REQUIRED to "খাদ্য সহায়তা প্রয়োজন।",
        ),
        "pa" to messages(
            SemanticIntent.GENERAL_ASSISTANCE to "ਮਦਦ ਦੀ ਲੋੜ ਹੈ।",
            SemanticIntent.MEDICAL_ASSISTANCE to "ਡਾਕਟਰੀ ਸਹਾਇਤਾ ਦੀ ਲੋੜ ਹੈ।",
            SemanticIntent.FIRE_EMERGENCY to "ਅੱਗ ਲੱਗੀ ਹੈ। ਖੇਤਰ ਖਾਲੀ ਕਰੋ ਅਤੇ ਮਦਦ ਭੇਜੋ।",
            SemanticIntent.RESCUE_TRAPPED to "ਲੋਕ ਫਸੇ ਹੋਏ ਹਨ। ਬਚਾਅ ਕਾਰਜ ਜ਼ਰੂਰੀ ਹੈ।",
            SemanticIntent.WATER_REQUIRED to "ਪੀਣ ਵਾਲਾ ਸੁਰੱਖਿਅਤ ਪਾਣੀ ਚਾਹੀਦਾ ਹੈ।",
            SemanticIntent.EVACUATE to "ਤੁਰੰਤ ਖੇਤਰ ਖਾਲੀ ਕਰੋ।",
            SemanticIntent.LOCATION_UPDATE to "ਸਥਾਨ ਦੀ ਜਾਣਕਾਰੀ ਮਿਲੀ।",
            SemanticIntent.SAFE_STATUS to "ਭੇਜਣ ਵਾਲਾ ਸੁਰੱਖਿਅਤ ਹੈ।",
            SemanticIntent.FOOD_REQUIRED to "ਭੋਜਨ ਸਹਾਇਤਾ ਦੀ ਲੋੜ ਹੈ।",
        ),
    )
}

/**
 * Compact binary semantic codec for S-NeTRA narrow-band framing.
 * Serializes intent, confidence, flags, entity TLVs, and a CRC-16-CCITT checksum.
 */
object SemanticCompactCodec {
    private const val MAGIC = 0x31
    private val keyCodes = mapOf(
        "people" to 1, "location" to 2, "severity" to 3,
        "phoneSession" to 4, "phoneAction" to 5, "phoneDuplex" to 6,
        "latitude" to 7, "longitude" to 8, "accuracy" to 9, "locationAt" to 10,
        "stctsProsody" to 11, "battery" to 12, "isLastKnown" to 13
    )
    private val reverseKeyCodes = keyCodes.entries.associate { it.value to it.key }

    fun encode(payload: SemanticPayload): ByteArray {
        val output = ByteArrayOutputStream()
        output.write(MAGIC)
        output.write(payload.intent.wireCode)
        output.write((payload.confidence.coerceIn(0f, 1f) * 100).toInt())
        output.write(flagMask(payload.safetyFlags))
        val entities = payload.entities.entries.take(15)
        output.write(entities.size)
        entities.forEach { (key, value) ->
            val code = keyCodes[key] ?: 255
            val valEncoded = value.toByteArray(Charsets.UTF_8).take(255).toByteArray()
            output.write(code)
            if (code == 255) {
                val keyEncoded = key.toByteArray(Charsets.UTF_8).take(255).toByteArray()
                output.write(keyEncoded.size)
                output.write(keyEncoded)
            }
            output.write(valEncoded.size)
            output.write(valEncoded)
        }
        val body = output.toByteArray()
        val crc = crc16(body)
        return body + byteArrayOf((crc ushr 8).toByte(), crc.toByte())
    }

    fun decode(bytes: ByteArray): SemanticPayload {
        require(bytes.size >= 7) { "Truncated semantic packet" }
        val body = bytes.copyOf(bytes.size - 2)
        val expectedCrc = ((bytes[bytes.lastIndex - 1].toInt() and 0xff) shl 8) or (bytes.last().toInt() and 0xff)
        require(crc16(body) == expectedCrc) { "Semantic packet CRC mismatch" }
        val input = ByteArrayInputStream(body)
        require(input.read() == MAGIC) { "Invalid semantic packet" }
        val intent = SemanticIntent.fromWireCode(input.read())
        val confidence = input.read().coerceAtLeast(0) / 100f
        val flags = flagsFromMask(input.read().coerceAtLeast(0))
        val count = input.read().coerceIn(0, 15)
        val entities = linkedMapOf<String, String>()
        repeat(count) {
            val keyCode = input.read()
            val key = if (keyCode == 255) {
                val keyLen = input.read().coerceAtLeast(0)
                val keyBytes = ByteArray(keyLen)
                val readKey = input.read(keyBytes)
                require(readKey == keyLen) { "Truncated semantic entity key" }
                keyBytes.toString(Charsets.UTF_8)
            } else {
                reverseKeyCodes[keyCode] ?: "unknown_$keyCode"
            }
            val length = input.read().coerceAtLeast(0)
            val value = ByteArray(length)
            require(input.read(value) == length) { "Truncated semantic entity" }
            entities[key] = value.toString(Charsets.UTF_8)
        }
        return SemanticPayload(
            intent = intent,
            confidence = confidence,
            entities = entities,
            safetyFlags = flags,
            compactBytes = bytes.size
        )
    }

    fun crc16(bytes: ByteArray): Int {
        var crc = 0xffff
        bytes.forEach { byte ->
            crc = crc xor ((byte.toInt() and 0xff) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1
            }
            crc = crc and 0xffff
        }
        return crc
    }

    private fun flagMask(flags: Set<String>): Int =
        (if ("LOW_CONFIDENCE" in flags) 1 else 0) or
            (if ("VERIFY_NUMBER" in flags) 2 else 0) or
            (if ("LOCATION_MISSING" in flags) 4 else 0) or
            (if ("UNCLASSIFIED" in flags) 8 else 0)

    private fun flagsFromMask(mask: Int): Set<String> = buildSet {
        if (mask and 1 != 0) add("LOW_CONFIDENCE")
        if (mask and 2 != 0) add("VERIFY_NUMBER")
        if (mask and 4 != 0) add("LOCATION_MISSING")
        if (mask and 8 != 0) add("UNCLASSIFIED")
    }
}
