package org.itantra.app.translation

import org.itantra.app.model.SemanticIntent
import org.itantra.app.model.SemanticPayload
import org.itantra.app.semantic.SemanticEngine

enum class TranslationMethod { NONE, SEMANTIC_SAFETY, PHRASEBOOK, NEURAL_INT8 }

data class TranslationResult(
    val text: String,
    val originalText: String? = null,
    val method: TranslationMethod = TranslationMethod.NONE,
    val confidence: Float = 1f,
)

/**
 * Small, deterministic, fully offline translation tier for the prototype.
 * Critical meanings use the multilingual semantic templates. Ordinary English-to-Hindi uses a
 * bounded phrasebook and token lexicon and abstains when coverage is low.
 */
object OfflineTranslator {
    fun translate(text: String, sourceLanguage: String, targetLanguage: String, semantic: SemanticPayload?): TranslationResult {
        if (sourceLanguage == targetLanguage) return TranslationResult(text)
        if (semantic != null && semantic.intent != SemanticIntent.UNKNOWN && semantic.confidence >= .55f) {
            return TranslationResult(
                text = SemanticEngine.reconstruct(semantic, targetLanguage, text),
                originalText = text,
                method = TranslationMethod.SEMANTIC_SAFETY,
                confidence = semantic.confidence,
            )
        }
        if (sourceLanguage == "en") {
            exactPhrases[normalize(text)]?.get(targetLanguage)?.let { translated ->
                return TranslationResult(translated, text, TranslationMethod.PHRASEBOOK, .90f)
            }
            translateEnglishWords(text, targetLanguage)?.let { return it }
        }
        return TranslationResult(text, method = TranslationMethod.NONE, confidence = 0f)
    }

    private fun translateEnglishWords(text: String, targetLanguage: String): TranslationResult? {
        val tokens = Regex("[A-Za-z']+|\\d+|[^A-Za-z'\\d\\s]+").findAll(text).map { it.value }.toList()
        val wordTokens = tokens.count { it.firstOrNull()?.isLetter() == true }
        if (wordTokens == 0) return null
        var translatedWords = 0
        val rendered = tokens.map { token ->
            val replacement = englishLexicon[token.lowercase()]?.get(targetLanguage)
            if (replacement != null) { translatedWords++; replacement }
            else token
        }
        val coverage = translatedWords.toFloat() / wordTokens
        if (coverage < .55f) return null
        val output = rendered.joinToString(" ")
            .replace(Regex("\\s+([,.!?])"), "$1")
            .replace(Regex("\\s+"), " ")
            .trim()
        return TranslationResult(output, text, TranslationMethod.PHRASEBOOK, (.55f + coverage * .30f).coerceAtMost(.85f))
    }

    private fun normalize(value: String) = value.lowercase().trim().replace(Regex("[^a-z0-9 ]"), "").replace(Regex("\\s+"), " ")

    private fun words(hi: String, gu: String, mr: String, kn: String, ml: String, ta: String, te: String, or: String, bn: String) =
        mapOf("hi" to hi, "gu" to gu, "mr" to mr, "kn" to kn, "ml" to ml, "ta" to ta, "te" to te, "or" to or, "bn" to bn)

    /** Compact high-frequency rescue vocabulary; unknown sentences abstain instead of inventing meaning. */
    private val englishLexicon = mapOf(
        "i" to words("मैं","હું","मी","ನಾನು","ഞാൻ","நான்","నేను","ମୁଁ","আমি"),
        "we" to words("हम","અમે","आम्ही","ನಾವು","ഞങ്ങൾ","நாங்கள்","మేము","ଆମେ","আমরা"),
        "you" to words("आप","તમે","तुम्ही","ನೀವು","നിങ്ങൾ","நீங்கள்","మీరు","ଆପଣ","আপনি"),
        "am" to words("हूँ","છું","आहे","ಇದ್ದೇನೆ","ആണ്","இருக்கிறேன்","ఉన్నాను","ଅଛି","আছি"),
        "are" to words("हैं","છો","आहात","ಇದ್ದೀರಿ","ആണ്","இருக்கிறீர்கள்","ఉన్నారు","ଅଛନ୍ତି","আছেন"),
        "need" to words("चाहिए","જોઈએ","हवी","ಬೇಕು","വേണം","தேவை","కావాలి","ଦରକାର","দরকার"),
        "help" to words("मदद","મદદ","मदत","ಸಹಾಯ","സഹായം","உதவி","సహాయం","ସାହାଯ୍ୟ","সাহায্য"),
        "please" to words("कृपया","કૃપા કરીને","कृपया","ದಯವಿಟ್ಟು","ദയവായി","தயவுசெய்து","దయచేసి","ଦୟାକରି","অনুগ্রহ করে"),
        "come" to words("आइए","આવો","या","ಬನ್ನಿ","വരൂ","வாருங்கள்","రండి","ଆସନ୍ତୁ","আসুন"),
        "send" to words("भेजें","મોકલો","पाठवा","ಕಳುಹಿಸಿ","അയയ്ക്കൂ","அனுப்புங்கள்","పంపండి","ପଠାନ୍ତୁ","পাঠান"),
        "wait" to words("रुकिए","રાહ જુઓ","थांबा","ಕಾಯಿರಿ","കാത്തിരിക്കൂ","காத்திருங்கள்","వేచి ఉండండి","ଅପେକ୍ଷା କରନ୍ତୁ","অপেক্ষা করুন"),
        "safe" to words("सुरक्षित","સુરક્ષિત","सुरक्षित","ಸುರಕ್ಷಿತ","സുരക്ഷിതം","பாதுகாப்பாக","సురక్షితం","ସୁରକ୍ଷିତ","নিরাপদ"),
        "yes" to words("हाँ","હા","हो","ಹೌದು","അതെ","ஆம்","అవును","ହଁ","হ্যাঁ"),
        "no" to words("नहीं","ના","नाही","ಇಲ್ಲ","ഇല്ല","இல்லை","లేదు","ନା","না"),
        "now" to words("अभी","હમણાં","आता","ಈಗ","ഇപ്പോൾ","இப்போது","ఇప్పుడు","ବର୍ତ୍ତମାନ","এখন"),
        "here" to words("यहाँ","અહીં","येथे","ಇಲ್ಲಿ","ഇവിടെ","இங்கே","ఇక్కడ","ଏଠାରେ","এখানে"),
        "where" to words("कहाँ","ક્યાં","कुठे","ಎಲ್ಲಿ","എവിടെ","எங்கே","ఎక్కడ","କେଉଁଠି","কোথায়"),
        "home" to words("घर","ઘર","घर","ಮನೆ","വീട്","வீடு","ఇల్లు","ଘର","বাড়ি"),
        "hospital" to words("अस्पताल","હોસ્પિટલ","रुग्णालय","ಆಸ್ಪತ್ರೆ","ആശുപത്രി","மருத்துவமனை","ఆసుపత్రి","ଡାକ୍ତରଖାନା","হাসপাতাল"),
        "doctor" to words("डॉक्टर","ડૉક્ટર","डॉक्टर","ವೈದ್ಯರು","ഡോക്ടർ","மருத்துவர்","వైద్యుడు","ଡାକ୍ତର","ডাক্তার"),
        "ambulance" to words("एम्बुलेंस","એમ્બ્યુલન્સ","रुग्णवाहिका","ಆಂಬುಲೆನ್ಸ್","ആംബുലൻസ്","ஆம்புலன்ஸ்","అంబులెన్స్","ଆମ୍ବୁଲାନ୍ସ","অ্যাম্বুলেন্স"),
        "police" to words("पुलिस","પોલીસ","पोलीस","ಪೊಲೀಸ್","പോലീസ്","காவல்துறை","పోలీసు","ପୋଲିସ","পুলিশ"),
        "food" to words("भोजन","ખોરાક","अन्न","ಆಹಾರ","ഭക്ഷണം","உணவு","ఆహారం","ଖାଦ୍ୟ","খাবার"),
        "water" to words("पानी","પાણી","पाणी","ನೀರು","വെള്ളം","தண்ணீர்","నీరు","ପାଣି","পানি"),
        "phone" to words("फ़ोन","ફોન","फोन","ಫೋನ್","ഫോൺ","தொலைபேசி","ఫోన్","ଫୋନ","ফোন"),
        "battery" to words("बैटरी","બેટરી","बॅटरी","ಬ್ಯಾಟರಿ","ബാറ്ററി","மின்கலம்","బ్యాటరీ","ବ୍ୟାଟେରୀ","ব্যাটারি"),
        "signal" to words("सिग्नल","સિગ્નલ","सिग्नल","ಸಿಗ್ನಲ್","സിഗ്നൽ","சிக்னல்","సిగ్నల్","ସିଗନାଲ","সিগন্যাল"),
        "people" to words("लोग","લોકો","लोक","ಜನರು","ആളുകൾ","மக்கள்","ప్రజలు","ଲୋକମାନେ","মানুষ"),
        "one" to words("एक","એક","एक","ಒಂದು","ഒന്ന്","ஒன்று","ఒకటి","ଏକ","এক"),
        "two" to words("दो","બે","दोन","ಎರಡು","രണ്ട്","இரண்டு","రెండు","ଦୁଇ","দুই"),
        "three" to words("तीन","ત્રણ","तीन","ಮೂರು","മൂന്ന്","மூன்று","మూడు","ତିନି","তিন"),
        "minutes" to words("मिनट","મિનિટ","मिनिटे","ನಿಮಿಷಗಳು","മിനിറ്റ്","நிமிடங்கள்","నిమిషాలు","ମିନିଟ୍","মিনিট"),
        "in" to words("में","માં","मध्ये","ನಲ್ಲಿ","ൽ","இல்","లో","ରେ","তে"),
        "my" to words("मेरा","મારું","माझे","ನನ್ನ","എന്റെ","என்","నా","ମୋର","আমার"),
        "and" to words("और","અને","आणि","ಮತ್ತು","കൂടാതെ","மற்றும்","మరియు","ଏବଂ","এবং"),
    )

    private fun phrases(vararg values: Pair<String, String>) = values.toMap()
    private val exactPhrases = mapOf(
        "hello" to phrases("hi" to "नमस्ते", "gu" to "નમસ્તે", "mr" to "नमस्कार", "kn" to "ನಮಸ್ಕಾರ", "ml" to "നമസ്കാരം", "ta" to "வணக்கம்", "te" to "నమస్కారం", "or" to "ନମସ୍କାର", "bn" to "নমস্কার"),
        "how are you" to phrases("hi" to "आप कैसे हैं?", "gu" to "તમે કેમ છો?", "mr" to "तुम्ही कसे आहात?", "kn" to "ನೀವು ಹೇಗಿದ್ದೀರಿ?", "ml" to "സുഖമാണോ?", "ta" to "நீங்கள் எப்படி இருக்கிறீர்கள்?", "te" to "మీరు ఎలా ఉన్నారు?", "or" to "ଆପଣ କେମିତି ଅଛନ୍ତି?", "bn" to "আপনি কেমন আছেন?"),
        "where are you" to phrases("hi" to "आप कहाँ हैं?", "gu" to "તમે ક્યાં છો?", "mr" to "तुम्ही कुठे आहात?", "kn" to "ನೀವು ಎಲ್ಲಿದ್ದೀರಿ?", "ml" to "നിങ്ങൾ എവിടെയാണ്?", "ta" to "நீங்கள் எங்கே இருக்கிறீர்கள்?", "te" to "మీరు ఎక్కడ ఉన్నారు?", "or" to "ଆପଣ କେଉଁଠି ଅଛନ୍ତି?", "bn" to "আপনি কোথায় আছেন?"),
        "please come here" to phrases("hi" to "कृपया यहाँ आइए।", "gu" to "કૃપા કરીને અહીં આવો.", "mr" to "कृपया येथे या.", "kn" to "ದಯವಿಟ್ಟು ಇಲ್ಲಿಗೆ ಬನ್ನಿ.", "ml" to "ദയവായി ഇവിടെ വരൂ.", "ta" to "தயவுசெய்து இங்கே வாருங்கள்.", "te" to "దయచేసి ఇక్కడికి రండి.", "or" to "ଦୟାକରି ଏଠାକୁ ଆସନ୍ତୁ।", "bn" to "অনুগ্রহ করে এখানে আসুন।"),
        "i will reach in ten minutes" to phrases("hi" to "मैं दस मिनट में पहुँचूँगा।", "gu" to "હું દસ મિનિટમાં પહોંચીશ.", "mr" to "मी दहा मिनिटांत पोहोचेन.", "kn" to "ನಾನು ಹತ್ತು ನಿಮಿಷಗಳಲ್ಲಿ ತಲುಪುತ್ತೇನೆ.", "ml" to "ഞാൻ പത്ത് മിനിറ്റിനുള്ളിൽ എത്തും.", "ta" to "நான் பத்து நிமிடங்களில் வந்துவிடுவேன்.", "te" to "నేను పది నిమిషాల్లో చేరుకుంటాను.", "or" to "ମୁଁ ଦଶ ମିନିଟ୍‌ରେ ପହଞ୍ଚିବି।", "bn" to "আমি দশ মিনিটের মধ্যে পৌঁছাব।"),
    )
}
