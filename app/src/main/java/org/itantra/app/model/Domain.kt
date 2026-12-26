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
    LanguageOption("pa", "Punjabi", "ਪੰਜਾਬੀ"),
)

/** Languages with speech recognition and speech playback bundled in the base APK (11 offline languages). */
val OfflineVoiceLanguages = listOf("en", "hi", "ta", "te", "kn", "ml", "bn", "mr", "gu", "pa", "or").map { code ->
    requireNotNull(SupportedLanguages.firstOrNull { it.code == code })
}

enum class MessagePriority { NORMAL, EMERGENCY }
enum class MessageDirection { SENT, RECEIVED, SYSTEM }
enum class DeliveryState {
    QUEUED,
    EXTERNAL_HANDOFF,
    SENT,
    HUB_RECEIVED,
    QUEUED_FOR_RECIPIENT,
    ACKNOWLEDGED,
    READ,
    SPOKEN,
    FAILED,
}
enum class ConversationMode { PUSH_TO_TALK, CONTINUOUS }
enum class LinkKind { HUB_WIFI, WIFI_DIRECT, BLUETOOTH, LORA }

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

fun generateUniqueMessageId(): String =
    "MSG-${UUID.randomUUID().toString().replace("-", "").take(12).uppercase()}"

data class RadioMessage(
    val id: String = generateUniqueMessageId(),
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
    /** Current-process socket writes only; never inferred from serialized message size. */
    val measuredWifiTxBytes: Long? = null,
    val recordedDurationMs: Int = 0,
    val imageUri: String? = null,
    val transferProgress: Float? = null,
    val transferStatus: String? = null,
    val conversationId: String? = null,
    val replyToMessageId: String? = null,
    val attachmentId: String? = null,
    val mediaUrl: String? = null,
    val mediaMimeType: String? = null,
    val messageType: String? = null,
    val senderRole: String? = null,
    val deliveredCount: Int = 0,
    val readCount: Int = 0,
    val totalTargets: Int = 0,
)

fun List<RadioMessage>.conversationWith(
    contactId: String?,
    @Suppress("UNUSED_PARAMETER") contactName: String? = null,
    conversationId: String? = null,
): List<RadioMessage> = filter { message ->
    when (message.direction) {
        MessageDirection.SENT -> {
            if (contactId == null || contactId == "*") {
                message.recipientId == null || message.recipientId == "*"
            } else {
                message.recipientId == contactId ||
                    (!conversationId.isNullOrBlank() && message.conversationId == conversationId)
            }
        }
        MessageDirection.RECEIVED -> {
            if (contactId == null || contactId == "*") {
                message.recipientId == null || message.recipientId == "*"
            } else {
                (message.recipientId != null && message.recipientId != "*") &&
                    (message.senderId == contactId ||
                        (!conversationId.isNullOrBlank() && message.conversationId == conversationId))
            }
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
    EmergencyPreset("Medical Emergency", "Urgent medical assistance required at my location.", 1, mapOf(
        "hi" to "मेरे स्थान पर तत्काल चिकित्सा सहायता की आवश्यकता है।",
        "ta" to "எனது இருப்பிடத்தில் அவசர மருத்துவ உதவி தேவைப்படுகிறது.",
        "te" to "నా ప్రదేశంలో అత్యవసర వైద్య సహాయం అవసరం.",
        "kn" to "ನನ್ನ ಸ್ಥಳದಲ್ಲಿ ತುರ್ತು ವೈದ್ಯಕೀಯ ನೆರವು ಬೇಕಾಗಿದೆ.",
        "ml" to "എന്റെ സ്ഥലത്ത് അടിയന്തര വൈദ്യസഹായം ആവശ്യമാണ്.",
        "bn" to "আমার অবস্থানে জরুরি চিকিৎসা সহায়তা প্রয়োজন।",
        "mr" to "माझ्या ठिकाणी तातडीने वैद्यकीय मदतीची गरज आहे.",
        "gu" to "મારા સ્થાન પર તાત્કાલિક તબીબી સહાયની જરૂર છે.",
        "pa" to "ਮੇਰੇ ਸਥਾਨ 'ਤੇ ਤੁਰੰਤ ਡਾਕਟਰੀ ਸਹਾਇਤਾ ਦੀ ਲੋੜ ਹੈ।",
        "or" to "ମୋ ସ୍ଥାନରେ ତୁରନ୍ତ ଚିକିତ୍ସା ସହାୟତା ଆବଶ୍ୟକ।",
    )),
    EmergencyPreset("Fire / Smoke Hazard", "Active fire emergency. Evacuate area and send fire rescue.", 2, mapOf(
        "hi" to "आग लगी है। क्षेत्र खाली करें और अग्निशमन सहायता भेजें।",
        "ta" to "தீ விபத்து ஏற்பட்டுள்ளது. பகுதியை காலி செய்து தீயணைப்பு படையை அனுப்பவும்.",
        "te" to "అగ్ని ప్రమాదం సంభవించింది. ప్రాంతాన్ని ఖాళీ చేసి సహాయం పంపండి.",
        "kn" to "ಬೆಂಕಿ ಅವಘಡ ಸಂಭವಿಸಿದೆ. ಜಾಗವನ್ನು ತೆರವುಗೊಳಿಸಿ ಮತ್ತು ಅಗ್ನಿಶಾಮಕ ದಳವನ್ನು ಕಳುಹಿಸಿ.",
        "ml" to "തീപിടുത്തം ഉണ്ടായിട്ടുണ്ട്. പ്രദേശം ഒഴിപ്പിച്ച് സഹായം അയക്കുക.",
        "bn" to "আগুন লেগেছে। এলাকা খালি করুন এবং দমকল পাঠান।",
        "mr" to "आग लागली आहे. परिसर रिकामा करा आणि मदत पाठवा.",
        "gu" to "આગ લાગી છે. વિસ્તાર ખાલી કરો અને ફાયર રેસ્ક્યુ મોકલો.",
        "pa" to "ਅੱਗ ਲੱਗੀ ਹੈ। ਖੇਤਰ ਖਾਲੀ ਕਰੋ ਅਤੇ ਫਾਇਰ ਬ੍ਰਿਗੇਡ ਭੇਜੋ।",
        "or" to "ଅଗ୍ନିକାଣ୍ଡ ହୋଇଛି। ଅଞ୍ଚଳ ଖାଲି କରି ଦମକଳ ପଠାନ୍ତୁ।",
    )),
    EmergencyPreset("People Trapped", "People are trapped under debris. Immediate rescue equipment needed.", 3, mapOf(
        "hi" to "मलबे के नीचे लोग फँसे हुए हैं। तत्काल बचाव उपकरण की आवश्यकता है।",
        "ta" to "இடிபாடுகளில் மக்கள் சிக்கியுள்ளனர். உடனடியாக மீட்புக் குழு தேவை.",
        "te" to "శిథిలాల క్రింద ప్రజలు చిక్కుకున్నారు. తక్షణ రక్షణ పరికరాలు అవసరం.",
        "kn" to "ಅವಶೇಷಗಳ ಅಡಿಯಲ್ಲಿ ಜನರು ಸಿಲುಕಿಕೊಂಡಿದ್ದಾರೆ. ತಕ್ಷಣದ ಪಾರುಗಾಣಿಕಾ ಸಲಕರಣೆಗಳು ಬೇಕಾಗಿವೆ.",
        "ml" to "അവശിഷ്ടങ്ങൾക്കിടയിൽ ആളുകൾ കുടുങ്ങിക്കിടക്കുന്നു. അടിയന്തര രക്ഷാപ്രവർത്തനം ആവശ്യമാണ്.",
        "bn" to "ধ্বংসস্তূপের নিচে মানুষ আটকে আছে। অবিলম্বে উদ্ধার সরঞ্জাম প্রয়োজন।",
        "mr" to "ढिगाऱ्याखाली लोक अडकले आहेत. तातडीने बचाव साधनांची गरज आहे.",
        "gu" to "કાટમાળ નીચે લોકો ફસાયા છે. તાત્કાલિક બચાવ સાધનોની જરૂર છે.",
        "pa" to "ਮਲਬੇ ਹੇਠ ਲੋਕ ਫਸੇ ਹੋਏ ਹਨ। ਤੁਰੰਤ ਬਚਾਅ ਉਪਕਰਣਾਂ ਦੀ ਲੋੜ ਹੈ।",
        "or" to "ଭଗ୍ନାବଶେଷ ତଳେ ଲୋକମାନେ ଫସିଛନ୍ତି। ତୁରନ୍ତ ଉଦ୍ଧାର ଉପକରଣ ଆବଶ୍ୟକ।",
    )),
    EmergencyPreset("Clean Drinking Water", "Safe drinking water is urgently required for survival.", 4, mapOf(
        "hi" to "स्वच्छ पेयजल की तत्काल आवश्यकता है।",
        "ta" to "குடிநீர் அவசரமாக தேவைப்படுகிறது.",
        "te" to "త్రాగునీరు అత్యవసరంగా అవసరం.",
        "kn" to "ಕುಡಿಯುವ ನೀರಿನ ತುರ್ತು ಅಗತ್ಯವಿದೆ.",
        "ml" to "ശുദ്ധജലം അടിയന്തരമായി ആവശ്യമാണ്.",
        "bn" to "বিশুদ্ধ পানীয় জল জরুরিভাবে প্রয়োজন।",
        "mr" to "पिण्याच्या पाण्याची तातडीची गरज आहे.",
        "gu" to "પીવાના શુદ્ધ પાણીની તાકીદે જરૂર છે.",
        "pa" to "ਪੀਣ ਵਾਲੇ ਸਾਫ਼ ਪਾਣੀ ਦੀ ਤੁਰੰਤ ਲੋੜ ਹੈ।",
        "or" to "ବିଶୁଦ୍ଧ ପାନୀୟ ଜଳର ତୁରନ୍ତ ଆବଶ୍ୟକତା ଅଛି।",
    )),
    EmergencyPreset("Flood / Rising Waters", "Severe flooding. Rapid water rise. Immediate boat evacuation needed.", 5, mapOf(
        "hi" to "गंभीर बाढ़ आई है। जलस्तर तेजी से बढ़ रहा है। नाव द्वारा तुरंत निकासी की आवश्यकता है।",
        "ta" to "கடுமையான வெள்ளப்பெருக்கு. நீர்மட்டம் உயர்கிறது. படகு மூலம் வெளியேற்றப்பட வேண்டும்.",
        "te" to "తీవ్రమైన వరదలు. నీటి మట్టం పెరుగుతోంది. బోట్ల ద్వారా తక్షణ తరలింపు అవసరం.",
        "kn" to "ತೀವ್ರ ಪ್ರವಾಹ. ನೀರಿನ ಮಟ್ಟ ಏರುತ್ತಿದೆ. ದೋಣಿಯ ಮೂಲಕ ತಕ್ಷಣ ಸ್ಥಳಾಂತರಿಸಿ.",
        "ml" to "ഗുരുതരമായ വെള്ളപ്പൊക്കം. ജലനിരപ്പ് ഉയരുന്നു. ബോട്ട് രക്ഷാപ്രവർത്തനം ആവശ്യമാണ്.",
        "bn" to "ভয়াবহ বন্যা। জল বাড়ছে। নৌকায় তাৎক্ষণিক উদ্ধার প্রয়োজন।",
        "mr" to "भीषण पूर आला आहे. पाण्याची पातळी वाढत आहे. बोटीने बाहेर काढण्याची गरज आहे.",
        "gu" to "ભારે પૂર. પાણીનું સ્તર ઝડપથી વધી રહ્યું છે. બોટ દ્વારા બચાવની જરૂર છે.",
        "pa" to "ਭਾਰੀ ਹੜ੍ਹ ਆਇਆ ਹੈ। ਪਾਣੀ ਤੇਜ਼ੀ ਨਾਲ ਵੱਧ ਰਿਹਾ ਹੈ। ਕਿਸ਼ਤੀ ਰਾਹੀਂ ਤੁਰੰਤ ਬਚਾਅ ਦੀ ਲੋੜ ਹੈ।",
        "or" to "ଭୟାବହ ବନ୍ୟା। ପାଣି ଦ୍ରୁତ ବଢ଼ୁଛି। ଡଙ୍ଗା ଦ୍ୱାରା ତୁରନ୍ତ ଉଦ୍ଧାର ଆବଶ୍ୟକ।",
    )),
    EmergencyPreset("Food & Infant Supplies", "Emergency food, infant formula, and basic sustenance urgently needed.", 6, mapOf(
        "hi" to "आपातकालीन भोजन और बच्चों के आहार की तत्काल आवश्यकता है।",
        "ta" to "அவசர உணவு மற்றும் குழந்தைகள் உணவு அவசரமாக தேவைப்படுகிறது.",
        "te" to "అత్యవసర ఆహారం మరియు పిల్లల ఆహారం తక్షణమే అవసరం.",
        "kn" to "ತುರ್ತು ಆಹಾರ ಮತ್ತು ಶಿಶು ಆಹಾರ ತಕ್ಷಣ ಬೇಕಾಗಿದೆ.",
        "ml" to "അടിയന്തര ഭക്ഷണവും ശിശു ഭക്ഷണവും ആവശ്യമാണ്.",
        "bn" to "জরুরি খাবার এবং শিশুদের দুধ অবিলম্বে প্রয়োজন।",
        "mr" to "अन्न आणि लहान मुलांचे दूध तातडीने आवश्यक आहे.",
        "gu" to "કટોકટી ખોરાક અને બાળકોના દૂધની તાતી જરૂર છે.",
        "pa" to "ਐਮਰਜੈਂਸੀ ਭੋਜਨ ਅਤੇ ਬੱਚਿਆਂ ਦੇ ਦੁੱਧ ਦੀ ਤੁਰੰਤ ਲੋੜ ਹੈ।",
        "or" to "ଜରୁରୀ ଖାଦ୍ୟ ଏବଂ ଶିଶୁ ଖାଦ୍ୟ ତୁରନ୍ତ ଆବଶ୍ୟକ।",
    )),
    EmergencyPreset("Hazardous Gas Leak", "Toxic chemical or gas leak detected. Evacuate upwind immediately.", 7, mapOf(
        "hi" to "जहरीली गैस का रिसाव हुआ है। हवा की विपरीत दिशा में तुरंत निकलें।",
        "ta" to "விஷவாயுக் கசிவு ஏற்பட்டுள்ளது. உடனடியாக பாதுகாப்பான இடத்திற்கு செல்லவும்.",
        "te" to "విష వాయువు లీక్ అయింది. వెంటనే గాలికి వ్యతిరేక దిశలో వెళ్ళండి.",
        "kn" to "ವಿಷಕಾರಿ ಅನಿಲ ಸೋರಿಕೆ ಪತ್ತೆಯಾಗಿದೆ. ತಕ್ಷಣ ಸ್ಥಳಾಂತರಗೊಳ್ಳಿ.",
        "ml" to "വിഷവാതക ചോർച്ച കണ്ടെത്തി. ഉടനടി സുരക്ഷിത സ്ഥാനത്തേക്ക് മാറുക.",
        "bn" to "বিষাক্ত গ্যাস লিক হয়েছে। অবিলম্বে নিরাপদ স্থানে যান।",
        "mr" to "विषारी वायू गळती झाली आहे. लगेच सुरक्षित ठिकाणी जा.",
        "gu" to "ઝેરી ગેસ લીક થયો છે. તરત જ સુરક્ષિત સ્થળે પહોંચો.",
        "pa" to "ਜ਼ਹਿਰੀਲੀ ਗੈਸ ਲੀਕ ਹੋਈ ਹੈ। ਤੁਰੰਤ ਸੁਰੱਖਿਅਤ ਥਾਂ 'ਤੇ ਜਾਓ।",
        "or" to "ବିଷାକ୍ତ ଗ୍ୟାସ୍ ଲିକ୍ ହୋଇଛି। ତୁରନ୍ତ ସୁରକ୍ଷିତ ସ୍ଥାନକୁ ଯାଆନ୍ତୁ।",
    )),
    EmergencyPreset("Power / Oxygen Failure", "Critical power loss. Patient oxygen or life support backup required immediately.", 8, mapOf(
        "hi" to "बिजली गुल हो गई है। मरीज के लिए ऑक्सीजन या जीवन रक्षक बैकअप की तुरंत जरूरत है।",
        "ta" to "மின்சாரம் தடைபட்டுள்ளது. நோயாளிக்கு ஆக்சிஜன் அல்லது உயிர் காக்கும் கருவி தேவை.",
        "te" to "విద్యుత్ సరఫరా నిలిచిపోయింది. ఆక్సిజన్ లేదా లైఫ్ సపోర్ట్ తక్షణమే అవసరం.",
        "kn" to "ವಿದ್ಯುತ್ ಸ್ಥಗಿತಗೊಂಡಿದೆ. ಆಮ್ಲಜನಕ ಅಥವಾ ಜೀವ ರಕ್ಷಕ ಬೆಂಬಲ ತಕ್ಷಣ ಬೇಕು.",
        "ml" to "വൈദ്യുതി നിലച്ചു. രോഗിക്ക് ഓക്സിജൻ അല്ലെങ്കിൽ വെന്റിലേറ്റർ സഹായം ആവശ്യമാണ്.",
        "bn" to "বিদ্যুৎ সংযোগ বিচ্ছিন্ন। রোগীর জন্য অবিলম্বে অক্সিজেন ব্যাকআপ প্রয়োজন।",
        "mr" to "वीज गेली आहे. ऑक्सिजन किंवा व्हेंटिलेटरची तातडीने गरज आहे.",
        "gu" to "વીજળી ગુલ થઈ ગઈ છે. દર્દી માટે ઓક્સિજન સપોર્ટ તાત્કાલિક જરૂરી છે.",
        "pa" to "ਬਿਜਲੀ ਬੰਦ ਹੋ ਗਈ ਹੈ। ਮਰੀਜ਼ ਲਈ ਆਕਸੀਜਨ ਜਾਂ ਲਾਈਫ਼ ਸਪੋਰਟ ਦੀ ਤੁਰੰਤ ਲੋੜ ਹੈ।",
        "or" to "ବିଦ୍ୟୁତ୍ ବିଚ୍ଛିନ୍ନ ହୋଇଛି। ରୋଗୀଙ୍କ ପାଇଁ ଅମ୍ଳଜାନ ବା ଜୀବନରକ୍ଷକ ସହାୟତା ତୁରନ୍ତ ଆବଶ୍ୟକ।",
    )),
)

/**
 * Detects the language script from Unicode code points for offline translation & TTS routing.
 */
fun detectScriptLanguage(text: String): String? {
    var hasLatin = false
    for (char in text) {
        when (char.code) {
            in 0x0B80..0x0BFF -> return "ta" // Tamil
            in 0x0C00..0x0C7F -> return "te" // Telugu
            in 0x0C80..0x0CFF -> return "kn" // Kannada
            in 0x0D00..0x0D7F -> return "ml" // Malayalam
            in 0x0980..0x09FF -> return "bn" // Bengali
            in 0x0A00..0x0A7F -> return "pa" // Punjabi
            in 0x0A80..0x0AFF -> return "gu" // Gujarati
            in 0x0B00..0x0B7F -> return "or" // Odia
            in 0x0900..0x097F -> return "hi" // Devanagari (Hindi/Marathi)
            in 'a'.code..'z'.code, in 'A'.code..'Z'.code -> hasLatin = true
        }
    }
    return if (hasLatin) "en" else null
}

fun scriptMatchesLanguage(scriptCode: String?, targetLanguage: String): Boolean {
    if (scriptCode == null) return false
    if (scriptCode == targetLanguage) return true
    if (scriptCode == "hi" && targetLanguage == "mr") return true
    if (scriptCode == "mr" && targetLanguage == "hi") return true
    return false
}
