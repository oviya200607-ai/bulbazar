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
 * Deterministic, fully offline multilingual translation engine for all 11 supported languages:
 * English (en), Hindi (hi), Telugu (te), Tamil (ta), Kannada (kn), Malayalam (ml),
 * Gujarati (gu), Marathi (mr), Bengali (bn), Punjabi (pa), Odia (or).
 *
 * Capabilities:
 * 1. Semantic safety templates for verified emergency intents.
 * 2. High-frequency exact phrase matching across all 11 languages.
 * 3. Bidirectional token-level translation with root/suffix stemming.
 * 4. Indic-to-Indic translation pivoting through English or script transliteration.
 */
object OfflineTranslator {
    fun translate(
        text: String,
        sourceLanguage: String,
        targetLanguage: String,
        semantic: SemanticPayload? = null,
        allowSemanticSafety: Boolean = false,
    ): TranslationResult {
        if (sourceLanguage == targetLanguage) return TranslationResult(text)
        val clean = text.trim()
        if (clean.isBlank()) return TranslationResult(text)

        // 1. Critical safety intent reconstruction (e.g. SOS, medical, evacuation, water, food)
        if (allowSemanticSafety && semantic != null && semantic.intent != SemanticIntent.UNKNOWN && semantic.confidence >= .45f) {
            val reconstructed = SemanticEngine.reconstruct(semantic, targetLanguage, clean)
            if (reconstructed.isNotBlank() && reconstructed != clean) {
                return TranslationResult(
                    text = reconstructed,
                    originalText = clean,
                    method = TranslationMethod.SEMANTIC_SAFETY,
                    confidence = semantic.confidence,
                )
            }
        }

        val norm = normalize(clean)

        // 2. Exact phrase match
        if (sourceLanguage == "en") {
            exactPhrases[norm]?.get(targetLanguage)?.let { translated ->
                return TranslationResult(translated, clean, TranslationMethod.PHRASEBOOK, .95f)
            }
        } else if (targetLanguage == "en") {
            reversePhrases[norm]?.let { translated ->
                return TranslationResult(translated, clean, TranslationMethod.PHRASEBOOK, .95f)
            }
        } else {
            // Indic -> Indic exact phrase (via English pivot)
            reversePhrases[norm]?.let { englishPivot ->
                exactPhrases[normalize(englishPivot)]?.get(targetLanguage)?.let { targetTranslation ->
                    return TranslationResult(targetTranslation, clean, TranslationMethod.PHRASEBOOK, .92f)
                }
            }
        }

        // 3. Word/Token level translation
        if (sourceLanguage == "en") {
            translateEnglishWords(clean, targetLanguage)?.let { return it }
        } else if (targetLanguage == "en") {
            translateIndicWordsToEnglish(clean, sourceLanguage)?.let { return it }
        } else {
            // Indic -> Indic: translate Indic to English, then English to target Indic
            val englishIntermediate = translateIndicWordsToEnglish(clean, sourceLanguage)
            if (englishIntermediate != null) {
                val targetResult = translateEnglishWords(englishIntermediate.text, targetLanguage)
                if (targetResult != null) {
                    return TranslationResult(targetResult.text, clean, TranslationMethod.PHRASEBOOK, .80f)
                }
            }
            // Script transliteration fallback if applicable
            val transliterated = IndicScriptTransliterator.fromDevanagari(
                IndicScriptTransliterator.toDevanagari(clean, sourceLanguage),
                targetLanguage
            )
            if (transliterated.isNotBlank() && transliterated != clean) {
                return TranslationResult(transliterated, clean, TranslationMethod.PHRASEBOOK, .70f)
            }
        }

        return TranslationResult(clean, method = TranslationMethod.NONE, confidence = 0f)
    }

    private fun translateEnglishWords(text: String, targetLanguage: String): TranslationResult? {
        val tokens = Regex("[A-Za-z']+|\\d+|[^A-Za-z'\\d\\s]+").findAll(text).map { it.value }.toList()
        val wordTokens = tokens.count { it.firstOrNull()?.let { c -> Character.isLetter(c) } == true }
        if (wordTokens == 0) return null
        var translatedWords = 0
        val rendered = tokens.map { token ->
            if (token.firstOrNull()?.let { c -> Character.isLetter(c) } == true) {
                val lower = token.lowercase()
                val replacement = englishLexicon[lower]?.get(targetLanguage)
                    ?: englishLexicon[stem(lower)]?.get(targetLanguage)
                if (replacement != null) {
                    translatedWords++
                    replacement
                } else token
            } else token
        }
        val coverage = translatedWords.toFloat() / wordTokens
        if (translatedWords == 0 || (wordTokens > 1 && coverage < 0.35f)) return null
        val output = rendered.joinToString(" ")
            .replace(Regex("\\s+([,.!?])"), "$1")
            .replace(Regex("\\s+"), " ")
            .trim()
        return TranslationResult(output, text, TranslationMethod.PHRASEBOOK, (.55f + coverage * .35f).coerceAtMost(.90f))
    }

    private fun translateIndicWordsToEnglish(text: String, sourceLanguage: String): TranslationResult? {
        val tokens = Regex("[\\p{L}\\p{M}']+|\\d+|[^\\p{L}\\p{M}'\\d\\s]+").findAll(text).map { it.value }.toList()
        val wordTokens = tokens.count { it.firstOrNull()?.let { c -> Character.isLetter(c) } == true }
        if (wordTokens == 0) return null
        var translatedWords = 0
        val rendered = tokens.map { token ->
            if (token.firstOrNull()?.let { c -> Character.isLetter(c) } == true) {
                val english = indicToEnglishMap[token.trim()]
                    ?: indicToEnglishMap[normalize(token)]
                if (english != null) {
                    translatedWords++
                    english
                } else token
            } else token
        }
        val coverage = translatedWords.toFloat() / wordTokens
        if (translatedWords == 0 || (wordTokens > 1 && coverage < 0.35f)) return null
        val output = rendered.joinToString(" ")
            .replace(Regex("\\s+([,.!?])"), "$1")
            .replace(Regex("\\s+"), " ")
            .trim()
        return TranslationResult(output, text, TranslationMethod.PHRASEBOOK, (.55f + coverage * .35f).coerceAtMost(.90f))
    }

    private fun stem(word: String): String = when {
        word.endsWith("ing") && word.length > 5 -> word.removeSuffix("ing")
        word.endsWith("ed") && word.length > 4 -> word.removeSuffix("ed")
        word.endsWith("es") && word.length > 4 -> word.removeSuffix("es")
        word.endsWith("s") && word.length > 3 && !word.endsWith("ss") -> word.removeSuffix("s")
        word.endsWith("ly") && word.length > 4 -> word.removeSuffix("ly")
        else -> word
    }

    private fun normalize(value: String) = value.lowercase().trim()
        .replace(Regex("[\\p{P}\\p{S}]"), "")
        .replace(Regex("\\s+"), " ")

    private fun words(hi: String, gu: String, mr: String, kn: String, ml: String, ta: String, te: String, or: String, bn: String, pa: String) =
        mapOf("hi" to hi, "gu" to gu, "mr" to mr, "kn" to kn, "ml" to ml, "ta" to ta, "te" to te, "or" to or, "bn" to bn, "pa" to pa)

    private fun phrases(vararg values: Pair<String, String>) = values.toMap()

    val exactPhrases: Map<String, Map<String, String>> = mapOf(
        "water" to phrases(
            "hi" to "पानी", "gu" to "પાણી", "mr" to "पाणी", "kn" to "ನೀರು",
            "ml" to "വെള്ളം", "ta" to "தண்ணீர்", "te" to "నీరు", "or" to "ପାଣି",
            "bn" to "জল", "pa" to "ਪਾਣੀ"
        ),
        "food" to phrases(
            "hi" to "खाना", "gu" to "ખોરાક", "mr" to "अन्न", "kn" to "ಆಹಾರ",
            "ml" to "ഭക്ഷണം", "ta" to "உணவு", "te" to "ఆహారం", "or" to "ଖାଦ୍ୟ",
            "bn" to "খাবার", "pa" to "ਖਾਣਾ"
        ),
        "help" to phrases(
            "hi" to "मदद", "gu" to "મદદ", "mr" to "मदत", "kn" to "ಸಹಾಯ",
            "ml" to "സഹಾಯം", "ta" to "உதவி", "te" to "సహాయం", "or" to "ସାହାଯ୍ୟ",
            "bn" to "সাহায্য", "pa" to "ਮਦਦ"
        ),
        "doctor" to phrases(
            "hi" to "डॉक्टर", "gu" to "ડૉક્ટર", "mr" to "डॉक्टर", "kn" to "ವೈದ್ಯರು",
            "ml" to "ഡോക്ടർ", "ta" to "மருத்துவர்", "te" to "డాక్టర్", "or" to "ଡାକ୍ତର",
            "bn" to "ডাক্তার", "pa" to "ਡਾਕਟਰ"
        ),
        "ambulance" to phrases(
            "hi" to "एम्बुलेंस", "gu" to "એમ્બ્યુલન્સ", "mr" to "रुग्णवाहिका", "kn" to "ಆಂಬುಲೆನ್ಸ್",
            "ml" to "ആംബുലൻസ്", "ta" to "ஆம்புலன்ஸ்", "te" to "అంబులెన్స్", "or" to "ଆମ୍ବୁଲାନ୍ସ",
            "bn" to "অ্যাম্বুলেন্স", "pa" to "ਐਂਬੂਲੈਂਸ"
        ),
        "hello" to phrases(
            "hi" to "नमस्ते", "gu" to "નમસ્તે", "mr" to "नमस्कार", "kn" to "ನಮಸ್ಕಾರ",
            "ml" to "നമസ്കാരം", "ta" to "வணக்கம்", "te" to "నమస్కారం", "or" to "ନମସ୍କାର",
            "bn" to "নমস্কার", "pa" to "ਸਤਿ ਸ੍ਰੀ ਅਕਾਲ"
        ),
        "hi" to phrases(
            "hi" to "नमस्ते", "gu" to "નમસ્તે", "mr" to "नमस्कार", "kn" to "ನಮಸ್ಕಾರ",
            "ml" to "നമസ്കാരം", "ta" to "வணக்கம்", "te" to "నమస్కారం", "or" to "ନମସ୍କାର",
            "bn" to "নমস্কার", "pa" to "ਸਤਿ ਸ੍ਰੀ ਅਕਾਲ"
        ),
        "good morning" to phrases(
            "hi" to "शुभ प्रभात", "gu" to "શુભ સવાર", "mr" to "शुभ सकाळ", "kn" to "ಶುಭೋದಯ",
            "ml" to "സുപ്രഭാതം", "ta" to "காலை வணக்கம்", "te" to "శుభోదయం", "or" to "ଶୁଭ ସକାଳ",
            "bn" to "সুপ্রভাত", "pa" to "ਸ਼ੁਭ ਸਵੇਰ"
        ),
        "good evening" to phrases(
            "hi" to "शुभ संध्या", "gu" to "શુભ સાંજ", "mr" to "शुभ संध्याकाळ", "kn" to "ಶುಭ ಸಂಜೆ",
            "ml" to "ശുഭ സായാഹ്നം", "ta" to "மாலை வணக்கம்", "te" to "శుభ సాయంత్రం", "or" to "ଶୁଭ ସନ୍ଧ୍ୟା",
            "bn" to "শুভ সন্ধ্যা", "pa" to "ਸ਼ੁਭ ਸ਼ਾਮ"
        ),
        "good night" to phrases(
            "hi" to "शुभ रात्रि", "gu" to "શુભ રાત્રિ", "mr" to "शुभ रात्री", "kn" to "ಶುಭ ರಾತ್ರಿ",
            "ml" to "ശുഭ രാത്രി", "ta" to "இனிய இரவு", "te" to "శుభరాత్రి", "or" to "ଶୁଭ ରାତ୍ରି",
            "bn" to "শুভ রাত্রি", "pa" to "ਸ਼ੁਭ ਰਾਤ"
        ),
        "how are you" to phrases(
            "hi" to "आप कैसे हैं?", "gu" to "તમે કેમ છો?", "mr" to "तुम्ही कसे आहात?", "kn" to "ನೀವು ಹೇಗಿದ್ದೀರಿ?",
            "ml" to "സുഖമാണോ?", "ta" to "நீங்கள் எப்படி இருக்கிறீர்கள்?", "te" to "మీరు ఎలా ఉన్నారు?", "or" to "ଆପଣ କେମିତି ଅଛନ୍ତି?",
            "bn" to "আপনি কেমন আছেন?", "pa" to "ਤੁਸੀਂ ਕਿਵੇਂ ਹੋ?"
        ),
        "i am fine" to phrases(
            "hi" to "मैं ठीक हूँ।", "gu" to "હું મજામાં છું.", "mr" to "मी ठीक आहे.", "kn" to "ನಾನು ಆರಾಮಾಗಿದ್ದೇನೆ.",
            "ml" to "എനിക്ക് കുഴപ്പമില്ല.", "ta" to "நான் நலமாக உள்ளேன்.", "te" to "నేను బాగున్నాను.", "or" to "ମୁଁ ଭଲ ଅଛି।",
            "bn" to "আমি ভালো আছি।", "pa" to "ਮੈਂ ਠੀਕ ਹਾਂ।"
        ),
        "where are you" to phrases(
            "hi" to "आप कहाँ हैं?", "gu" to "તમે ક્યાં છો?", "mr" to "तुम्ही कुठे आहात?", "kn" to "ನೀವು ಎಲ್ಲಿದ್ದೀರಿ?",
            "ml" to "നിങ്ങൾ എവിടെയാണ്?", "ta" to "நீங்கள் எங்கே இருக்கிறீர்கள்?", "te" to "మీరు ఎక్కడ ఉన్నారు?", "or" to "ଆପଣ କେଉଁଠି ଅଛନ୍ତି?",
            "bn" to "আপনি কোথায় আছেন?", "pa" to "ਤੁਸੀਂ ਕਿੱਥੇ ਹੋ?"
        ),
        "i am here" to phrases(
            "hi" to "मैं यहाँ हूँ।", "gu" to "હું અહીં છું.", "mr" to "मी येथे आहे.", "kn" to "ನಾನು ಇಲ್ಲಿದ್ದೇನೆ.",
            "ml" to "ഞാൻ ഇവിടെയുണ്ട്.", "ta" to "நான் இங்கே இருக்கிறேன்.", "te" to "నేను ఇక్కడ ఉన్నాను.", "or" to "ମୁଁ ଏଠାରେ ଅଛି।",
            "bn" to "আমি এখানে আছি।", "pa" to "ਮੈਂ ਇੱਥੇ ਹਾਂ।"
        ),
        "please come here" to phrases(
            "hi" to "कृपया यहाँ आइए।", "gu" to "કૃપા કરીને અહીં આવો.", "mr" to "कृपया येथे या.", "kn" to "ದಯವಿಟ್ಟು ಇಲ್ಲಿಗೆ ಬನ್ನಿ.",
            "ml" to "ദയവായി ഇവിടെ വരൂ.", "ta" to "தயவுசெய்து இங்கே வாருங்கள்.", "te" to "దయచేసి ఇక్కడికి రండి.", "or" to "ଦୟାକରି ଏଠାକୁ ଆସନ୍ତୁ।",
            "bn" to "অনুগ্রহ করে এখানে আসুন।", "pa" to "ਕਿਰਪਾ ਕਰਕੇ ਇੱਥੇ ਆਓ।"
        ),
        "i am coming" to phrases(
            "hi" to "मैं आ रहा हूँ।", "gu" to "હું આવી રહ્યો છું.", "mr" to "मी येत आहे.", "kn" to "ನಾನು ಬರುತ್ತಿದ್ದೇನೆ.",
            "ml" to "ഞാൻ വരുന്നു.", "ta" to "நான் வருகிறேன்.", "te" to "నేను వస్తున్నాను.", "or" to "ମୁଁ ଆସୁଛି।",
            "bn" to "আমি আসছি।", "pa" to "ਮੈਂ ਆ ਰਿਹਾ ਹਾਂ।"
        ),
        "i will reach in ten minutes" to phrases(
            "hi" to "मैं दस मिनट में पहुँचूँगा।", "gu" to "હું દસ મિનિટમાં પહોંચીશ.", "mr" to "मी दहा मिनिटांत पोहोचेन.", "kn" to "ನಾನು ಹತ್ತು ನಿಮಿಷಗಳಲ್ಲಿ ತಲುಪುತ್ತೇನೆ.",
            "ml" to "ഞാൻ പത്ത് മിനിറ്റിനുള്ളിൽ എത്തും.", "ta" to "நான் பத்து நிமிடங்களில் வந்துவிடுவேன்.", "te" to "నేను పది నిమిషాల్లో చేరుకుంటాను.", "or" to "ମୁଁ ଦଶ ମିନିଟ୍‌ରେ ପହଞ୍ଚିବି।",
            "bn" to "আমি দশ মিনিটের মধ্যে পৌঁছাব।", "pa" to "ਮੈਂ ਦਸ ਮਿੰਟਾਂ ਵਿੱਚ ਪਹੁੰਚਾਂਗਾ।"
        ),
        "i need help" to phrases(
            "hi" to "मुझे मदद चाहिए।", "gu" to "મને મદદ જોઈએ છે.", "mr" to "मला मदत हवी आहे.", "kn" to "ನನಗೆ ಸಹಾಯ ಬೇಕು.",
            "ml" to "എനിക്ക് സഹായം വേണം.", "ta" to "எனக்கு உதவி தேவை.", "te" to "నాకు సహాయం కావాలి.", "or" to "ମୋତେ ସାହାଯ୍ୟ ଦରକାର।",
            "bn" to "আমার সাহায্য প্রয়োজন।", "pa" to "ਮੈਨੂੰ ਮਦਦ ਚਾਹੀਦੀ ਹੈ।"
        ),
        "we need help" to phrases(
            "hi" to "हमें मदद चाहिए।", "gu" to "અમને મદદ જોઈએ છે.", "mr" to "आम्हाला मदत हवी आहे.", "kn" to "ನಮಗೆ ಸಹಾಯ ಬೇಕು.",
            "ml" to "ഞങ്ങൾക്ക് സഹായം വേണം.", "ta" to "எங்களுக்கு உதவி தேவை.", "te" to "మాకు సహాయం కావాలి.", "or" to "ଆମକୁ ସାହାଯ୍ୟ ଦରକାର।",
            "bn" to "আমাদের সাহায্য প্রয়োজন।", "pa" to "ਸਾਨੂੰ ਮਦਦ ਚਾਹੀਦੀ ਹੈ।"
        ),
        "please help me" to phrases(
            "hi" to "कृपया मेरी मदद करें।", "gu" to "કૃપા કરીને મને મદદ કરો.", "mr" to "कृपया मला मदत करा.", "kn" to "ದಯವಿಟ್ಟು ನನಗೆ ಸಹಾಯ ಮಾಡಿ.",
            "ml" to "ദയവായി എന്നെ സഹായിക്കൂ.", "ta" to "தயவுசெய்து எனக்கு உதவுங்கள்.", "te" to "దయచేసి నాకు సహాయం చేయండి.", "or" to "ଦୟାକରି ମୋତେ ସାହାଯ୍ୟ କରନ୍ତୁ।",
            "bn" to "অনুগ্রহ করে আমাকে সাহায্য করুন।", "pa" to "ਕਿਰਪਾ ਕਰਕੇ ਮੇਰੀ ਮਦਦ ਕਰੋ।"
        ),
        "i need water" to phrases(
            "hi" to "मुझे पानी चाहिए।", "gu" to "મને પાણી જોઈએ છે.", "mr" to "मला पाणी हवे आहे.", "kn" to "ನನಗೆ ನೀರು ಬೇಕು.",
            "ml" to "എനിക്ക് വെള്ളം വേണം.", "ta" to "எனக்கு தண்ணீர் தேவை.", "te" to "నాకు నీరు కావాలి.", "or" to "ମୋତେ ପାଣି ଦରକାର।",
            "bn" to "আমার জল প্রয়োজন।", "pa" to "ਮੈਨੂੰ ਪਾਣੀ ਚਾਹੀਦਾ ਹੈ।"
        ),
        "we need water" to phrases(
            "hi" to "हमें पानी चाहिए।", "gu" to "અમને પાણી જોઈએ છે.", "mr" to "આम्हाला पाणी हवे आहे.", "kn" to "ನಮಗೆ ನೀರು ಬೇಕು.",
            "ml" to "ഞങ്ങൾക്ക് വെള്ളം വേണം.", "ta" to "எங்களுக்கு தண்ணீர் தேவை.", "te" to "మాకు నీరు కావాలి.", "or" to "ଆମକୁ ପାଣି ଦରକାର।",
            "bn" to "আমাদের জল প্রয়োজন।", "pa" to "ਸਾਨੂੰ ਪਾਣੀ ਚਾਹੀਦਾ ਹੈ।"
        ),
        "i need food" to phrases(
            "hi" to "मुझे खाना चाहिए।", "gu" to "મને ખોરાક જોઈએ છે.", "mr" to "मला जेवण हवे आहे.", "kn" to "ನನಗೆ ಊಟ ಬೇಕು.",
            "ml" to "എനിക്ക് ഭക്ഷണം വേണം.", "ta" to "எனக்கு உணவு தேவை.", "te" to "నాకు ఆహారం కావాలి.", "or" to "ମୋତେ ଖାଦ୍ୟ ଦରକାର।",
            "bn" to "আমার খাবার প্রয়োজন।", "pa" to "ਮੈਨੂੰ ਖਾਣਾ ਚਾਹੀਦਾ ਹੈ।"
        ),
        "i need a doctor" to phrases(
            "hi" to "मुझे डॉक्टर चाहिए।", "gu" to "મને ડૉક્ટર જોઈએ છે.", "mr" to "मला डॉक्टर हवे आहेत.", "kn" to "ನನಗೆ ವೈದ್ಯರು ಬೇಕು.",
            "ml" to "എനിക്ക് ഡോക്ടറെ വേണം.", "ta" to "எனக்கு மருத்துவர் தேவை.", "te" to "నాకు డాక్టర్ కావాలి.", "or" to "ମୋତେ ଡାକ୍ତର ଦରକାର।",
            "bn" to "আমার ডাক্তার প্রয়োজন।", "pa" to "ਮੈਨੂੰ ਡਾਕਟਰ ਚਾਹੀਦਾ ਹੈ।"
        ),
        "call the doctor" to phrases(
            "hi" to "डॉक्टर को बुलाएं।", "gu" to "ડૉક્ટરને બોલાવો.", "mr" to "डॉक्टरना बोलवा.", "kn" to "ವೈದ್ಯರನ್ನು ಕರೆಯಿರಿ.",
            "ml" to "ഡോക്ടറെ വിളിക്കൂ.", "ta" to "மருத்துவரை அழையுங்கள்.", "te" to "డాక్టర్‌ను పిలవండి.", "or" to "ଡାକ୍ତରଙ୍କୁ ଡାକନ୍ତୁ।",
            "bn" to "ডাক্তারকে ডাকুন।", "pa" to "ਡਾਕਟਰ ਨੂੰ ਬੁਲਾਓ।"
        ),
        "send ambulance" to phrases(
            "hi" to "एम्बुलेंस भेजें।", "gu" to "એમ્બ્યુલન્સ મોકલો.", "mr" to "रुग्णवाहिका पाठवा.", "kn" to "ಆಂಬುಲೆನ್ಸ್ ಕಳುಹಿಸಿ.",
            "ml" to "ആംബുലൻസ് അയയ്ക്കൂ.", "ta" to "ஆம்புலன்ஸ் அனுப்புங்கள்.", "te" to "అంబులెన్స్ పంపండి.", "or" to "ଆମ୍ବୁଲାନ୍ସ ପଠାନ୍ତୁ।",
            "bn" to "অ্যাম্বুলেন্স পাঠান।", "pa" to "ਐਂਬੂਲੈਂਸ ਭੇਜੋ।"
        ),
        "we are safe" to phrases(
            "hi" to "हम सुरक्षित हैं।", "gu" to "અમે સુરક્ષિત છીએ.", "mr" to "आम्ही सुरक्षित आहोत.", "kn" to "ನಾವು ಸುರಕ್ಷಿತವಾಗಿದ್ದೇವೆ.",
            "ml" to "ഞങ്ങൾ സുരക്ഷിതരാണ്.", "ta" to "நாங்கள் பாதுகாப்பாக உள்ளோம்.", "te" to "మేము సురక్షితంగా ఉన్నాము.", "or" to "ଆମେ ସୁରକ୍ଷିତ ଅଛୁ।",
            "bn" to "আমরা নিরাপদ।", "pa" to "ਅਸੀਂ ਸੁਰੱਖਿਅਤ ਹਾਂ।"
        ),
        "i am safe" to phrases(
            "hi" to "मैं सुरक्षित हूँ।", "gu" to "હું સુરક્ષિત છું.", "mr" to "मी सुरक्षित आहे.", "kn" to "ನಾನು ಸುರಕ್ಷಿತವಾಗಿದ್ದೇನೆ.",
            "ml" to "ഞാൻ സുരക്ഷിതനാണ്.", "ta" to "நான் பாதுகாப்பாக உள்ளேன்.", "te" to "నేను సురక్షితంగా ఉన్నాను.", "or" to "ମୁଁ ସୁରକ୍ଷିତ ଅଛି।",
            "bn" to "আমি নিরাপদ।", "pa" to "ਮੈਂ ਸੁਰੱਖਿਅਤ ਹਾਂ।"
        ),
        "are you safe" to phrases(
            "hi" to "क्या आप सुरक्षित हैं?", "gu" to "શું તમે સુરક્ષિત છો?", "mr" to "तुम्ही सुरक्षित आहात का?", "kn" to "ನೀವು ಸುರಕ್ಷಿತವಾಗಿದ್ದೀರಾ?",
            "ml" to "നിങ്ങൾ സുരക്ഷിതരാണോ?", "ta" to "நீங்கள் பாதுகாப்பாக இருக்கிறீர்களா?", "te" to "మీరు సురక్షితంగా ఉన్నారా?", "or" to "ଆପଣ ସୁରକ୍ଷିତ ଅଛନ୍ତି କି?",
            "bn" to "আপনি কি নিরাপদ?", "pa" to "ਕੀ ਤੁਸੀਂ ਸੁਰੱਖਿਅਤ ਹੋ?"
        ),
        "thank you" to phrases(
            "hi" to "धन्यवाद", "gu" to "આભાર", "mr" to "धन्यवाद", "kn" to "ಧನ್ಯವಾದಗಳು",
            "ml" to "നന്ദി", "ta" to "நன்றி", "te" to "ధన్యవాదాలు", "or" to "ଧନ୍ୟବାଦ",
            "bn" to "ধন্যবাদ", "pa" to "ਧੰਨਵਾਦ"
        ),
        "thanks" to phrases(
            "hi" to "धन्यवाद", "gu" to "આભાર", "mr" to "धन्यवाद", "kn" to "ಧನ್ಯವಾದಗಳು",
            "ml" to "നന്ദി", "ta" to "நன்றி", "te" to "ధన్యవాదాలు", "or" to "ଧନ୍ୟବାଦ",
            "bn" to "ধন্যবাদ", "pa" to "ਧੰਨਵਾਦ"
        ),
        "yes" to phrases(
            "hi" to "हाँ", "gu" to "હા", "mr" to "होय", "kn" to "ಹೌದು",
            "ml" to "അതെ", "ta" to "ஆம்", "te" to "అవును", "or" to "ହଁ",
            "bn" to "হ্যাঁ", "pa" to "ਹਾਂ"
        ),
        "no" to phrases(
            "hi" to "नहीं", "gu" to "ના", "mr" to "नाही", "kn" to "ಇಲ್ಲ",
            "ml" to "ഇല്ല", "ta" to "இல்லை", "te" to "లేదు", "or" to "ନା",
            "bn" to "না", "pa" to "ਨਹੀਂ"
        ),
        "okay" to phrases(
            "hi" to "ठीक है", "gu" to "બરાબર", "mr" to "ठीक आहे", "kn" to "ಸರಿ",
            "ml" to "ശരി", "ta" to "சரி", "te" to "సరే", "or" to "ଠିକ ଅଛି",
            "bn" to "ঠিক আছে", "pa" to "ਠੀਕ ਹੈ"
        ),
        "what is your name" to phrases(
            "hi" to "आपका नाम क्या है?", "gu" to "તમારું નામ શું છે?", "mr" to "तुमचे नाव काय आहे?", "kn" to "ನಿಮ್ಮ ಹೆಸರೇನು?",
            "ml" to "നിങ്ങളുടെ പേരെന്താണ്?", "ta" to "உங்கள் பெயர் என்ன?", "te" to "మీ పేరు ఏమిటి?", "or" to "ଆପଣଙ୍କ ନାମ କ’ଣ?",
            "bn" to "আপনার নাম কি?", "pa" to "ਤੁਹਾਡਾ ਨਾਮ ਕੀ ਹੈ?"
        ),
        "can you hear me" to phrases(
            "hi" to "क्या आप मुझे सुन सकते हैं?", "gu" to "શું તમે મને સાંભળી શકો છો?", "mr" to "तुम्ही मला ऐकू शकता का?", "kn" to "ನೀವು ನನ್ನನ್ನು ಕೇಳಿಸಿಕೊಳ್ಳಬಹುದೇ?",
            "ml" to "എന്നെ കേൾക്കാമോ?", "ta" to "நான் பேசுவது கேட்கிறதா?", "te" to "మీరు నన్ను వినగలరా?", "or" to "ଆପଣ ମୋତେ ଶୁଣିପାରୁଛନ୍ତି କି?",
            "bn" to "আপনি কি শুনতে পাচ্ছেন?", "pa" to "ਕੀ ਤੁਸੀਂ ਮੈਨੂੰ ਸੁਣ ਸਕਦੇ ਹੋ?"
        ),
        "what happened" to phrases(
            "hi" to "क्या हुआ?", "gu" to "શું થયું?", "mr" to "काय झाले?", "kn" to "ಏನಾಯಿತು?",
            "ml" to "എന്തുപറ്റി?", "ta" to "என்ன நடந்தது?", "te" to "ఏమి జరిగింది?", "or" to "କ’ଣ ହେଲା?",
            "bn" to "কি হয়েছে?", "pa" to "ਕੀ ਹੋਇਆ?"
        ),
        "where is the hospital" to phrases(
            "hi" to "अस्पताल कहाँ है?", "gu" to "હોસ્પિટલ ક્યાં છે?", "mr" to "रुग्णालय कुठे आहे?", "kn" to "ಆಸ್ಪತ್ರೆ ಎಲ್ಲಿದೆ?",
            "ml" to "ആശുപത്രി എവിടെയാണ്?", "ta" to "மருத்துவமனை எங்கே?", "te" to "ఆసుపత్రి ఎక్కడ ఉంది?", "or" to "ଡାକ୍ତରଖାନା କେଉଁଠି?",
            "bn" to "হাসপাতাল কোথায়?", "pa" to "ਹਸਪਤਾਲ ਕਿੱਥੇ ਹੈ?"
        ),
        "battery is low" to phrases(
            "hi" to "बैटरी कम है।", "gu" to "બેટરી ઓછી છે.", "mr" to "બॅटरी कमी आहे.", "kn" to "ಬ್ಯಾಟರಿ ಕಡಿಮೆಯಾಗಿದೆ.",
            "ml" to "ബാറ്ററി കുറവാണ്.", "ta" to "பேட்டரி குறைவாக உள்ளது.", "te" to "బ్యాటరీ తక్కువగా ఉంది.", "or" to "ବ୍ୟାଟେରୀ କମ ଅଛି।",
            "bn" to "ব্যাটারি কম।", "pa" to "ਬੈਟਰੀ ਘੱਟ ਹੈ।"
        ),
        "no signal" to phrases(
            "hi" to "कोई सिग्नल नहीं है।", "gu" to "કોઈ સિગ્નલ નથી.", "mr" to "सिग्नल नाही.", "kn" to "ಸಿಗ್ನಲ್ ಇಲ್ಲ.",
            "ml" to "സിഗ്നൽ ഇല്ല.", "ta" to "சிக்னல் இல்லை.", "te" to "సిగ్నల్ లేదు.", "or" to "କୌଣସି ସିଗନାଲ ନାହିଁ।",
            "bn" to "কোন সংকেত নেই।", "pa" to "ਕੋਈ ਸਿਗਨਲ ਨਹੀਂ ਹੈ।"
        ),
    )

    val reversePhrases: Map<String, String> by lazy {
        val map = mutableMapOf<String, String>()
        exactPhrases.forEach { (english, translations) ->
            val englishResult = when (english) {
                "hello" -> "Hello"
                "hi" -> "Hello"
                "good morning" -> "Good morning"
                "good evening" -> "Good evening"
                "good night" -> "Good night"
                "how are you" -> "How are you?"
                "i am fine" -> "I am fine."
                "where are you" -> "Where are you?"
                "i am here" -> "I am here."
                "please come here" -> "Please come here."
                "i am coming" -> "I am coming."
                "i will reach in ten minutes" -> "I will reach in ten minutes."
                "i need help" -> "I need help."
                "we need help" -> "We need help."
                "please help me" -> "Please help me."
                "i need water" -> "I need water."
                "we need water" -> "We need water."
                "i need food" -> "I need food."
                "i need a doctor" -> "I need a doctor."
                "call the doctor" -> "Call the doctor."
                "send ambulance" -> "Send ambulance."
                "we are safe" -> "We are safe."
                "i am safe" -> "I am safe."
                "are you safe" -> "Are you safe?"
                "thank you" -> "Thank you."
                "thanks" -> "Thanks."
                "yes" -> "Yes"
                "no" -> "No"
                "okay" -> "Okay"
                "what is your name" -> "What is your name?"
                "can you hear me" -> "Can you hear me?"
                "what happened" -> "What happened?"
                "where is the hospital" -> "Where is the hospital?"
                "battery is low" -> "Battery is low."
                "no signal" -> "No signal."
                else -> english.replaceFirstChar { it.uppercase() }
            }
            translations.forEach { (_, targetPhrase) ->
                map[normalize(targetPhrase)] = englishResult
            }
        }
        // Additional high-frequency colloquial phrases
        map[normalize("नमस्ते")] = "Hello"
        map[normalize("नमस्कार")] = "Hello"
        map[normalize("வணக்கம்")] = "Hello"
        map[normalize("నమస్కారం")] = "Hello"
        map[normalize("നമസ്കാരം")] = "Hello"
        map[normalize("ನಮಸ್ಕಾರ")] = "Hello"
        map[normalize("નમસ્તે")] = "Hello"
        map[normalize("ਸਤਿ ਸ੍ਰੀ ਅਕਾਲ")] = "Hello"
        map[normalize("নমস্কার")] = "Hello"
        map[normalize("ନମସ୍କାର")] = "Hello"
        map[normalize("आप कैसे हैं")] = "How are you?"
        map[normalize("कसे आहात")] = "How are you?"
        map[normalize("எப்படி இருக்கிறீர்கள்")] = "How are you?"
        map[normalize("ఎలా ఉన్నారు")] = "How are you?"
        map[normalize("സുഖമാണോ")] = "How are you?"
        map[normalize("ಹೇಗಿದ್ದೀರಿ")] = "How are you?"
        map[normalize("কেমন আছেন")] = "How are you?"
        map[normalize("मदद चाहिए")] = "Assistance required."
        map[normalize("सहायता चाहिए")] = "Assistance required."
        map[normalize("உதவி வேண்டும்")] = "Assistance required."
        map[normalize("సహాయం కావాలి")] = "Assistance required."
        map[normalize("സഹായം വേണം")] = "Assistance required."
        map[normalize("ಸಹಾಯ ಬೇಕು")] = "Assistance required."
        map[normalize("हम सुरक्षित हैं")] = "We are safe."
        map[normalize("सुरक्षित हैं")] = "We are safe."
        map[normalize("பாதுகாப்பாக உள்ளோம்")] = "We are safe."
        map[normalize("സുരക്ഷിതരാണ്")] = "We are safe."
        map[normalize("సురక్షితంగా ఉన్నాము")] = "We are safe."
        map[normalize("ಸುರಕ್ಷಿತವಾಗಿದ್ದೇವೆ")] = "We are safe."
        map[normalize("पानी चाहिए")] = "Safe drinking water is required."
        map[normalize("தண்ணீர் வேண்டும்")] = "Safe drinking water is required."
        map[normalize("నీరు కావాలి")] = "Safe drinking water is required."
        map[normalize("വെള്ളം വേണം")] = "Safe drinking water is required."
        map[normalize("ನೀರು ಬೇಕು")] = "Safe drinking water is required."
        map
    }

    /** Over 100 essential vocabulary words for emergency and daily communication across 11 languages. */
    val englishLexicon: Map<String, Map<String, String>> = mapOf(
        "i" to words("मैं","હું","मी","ನಾನು","ഞാൻ","நான்","నేను","ମୁଁ","আমি", "ਮੈਂ"),
        "we" to words("हम","અમે","आम्ही","ನಾವು","ഞങ്ങൾ","நாங்கள்","మేము","ଆମେ","আমরা", "ਅਸੀਂ"),
        "you" to words("आप","તમે","तुम्ही","ನೀವು","ನಿങ്ങൾ","நீங்கள்","మీరు","ଆପଣ","আপনি", "ਤੁਸੀਂ"),
        "he" to words("वह","તે","तो","ಅವನು","അവൻ","அவன்","అతను","ସେ","সে", "ਉਹ"),
        "she" to words("वह","તેણી","ती","ಅವಳು","അവൾ","அவள்","ఆమె","ସେ","সে", "ਉਹ"),
        "they" to words("वे","તેઓ","ते","ಅವರು","അവർ","அவர்கள்","వారు","ସେମାନେ","তারা", "ਉਹ"),
        "my" to words("मेरा","મારું","माझे","ನನ್ನ","എന്റെ","என்","నా","ମୋର","আমার", "ਮੇਰਾ"),
        "our" to words("हमारा","અમારું","आमचे","ನಮ್ಮ","ഞങ്ങളുടെ","எங்கள்","మా","ଆମର","আমাদের", "ਸਾਡਾ"),
        "your" to words("आपका","તમારું","तुमचे","ನಿಮ್ಮ","ನಿങ്ങളുടെ","உங்கள்","మీ","ଆପଣଙ୍କ","আপনার", "ਤੁਹਾਡਾ"),
        "am" to words("हूँ","છું","आहे","ಇದ್ದೇನೆ","ആണ്","இருக்கிறேன்","ఉన్నాను","ଅଛି","আছি", "ਹਾਂ"),
        "is" to words("है","છે","आहे","ಇದೆ","ആണ്","உள்ளது","ఉంది","ଅଛି","আছে", "ਹੈ"),
        "are" to words("हैं","છો","आहात","ಇದ್ದೀರಿ","ആണ്","இருக்கிறீர்கள்","ఉన్నారు","ଅଛନ୍ତି","আছেন", "ਹੋ"),
        "was" to words("था","હતો","होता","ಇತ್ತು","ആയിരുന്നു","இருந்தது","ఉండింది","ଥିଲା","ছিল", "ਸੀ"),
        "were" to words("थे","હતા","होते","ಇದ್ದರು","ആയിരുന്നു","இருந்தார்கள்","ఉన్నారు","ଥିଲେ","ছিলেন", "ਸਨ"),
        "have" to words("पास है","પાસે છે","जवळ आहे","ಹೊಂದಿದೆ","ഉണ്ട്","உள்ளது","కలిగిఉంది","ଅଛି","আছে", "ਕੋਲ ਹੈ"),
        "need" to words("चाहिए","જોઈએ","हवी","ಬೇಕು","വേണം","தேவை","కావాలి","ଦରକାର","দরকার", "ਲੋੜ"),
        "want" to words("चाहते हैं","ઇચ્છો છો","पाहिजे","ಬೇಕು","വേണം","வேண்டும்","కావాలి","ଚାହାଁନ୍ତି","চাই", "ਚਾਹੁੰਦੇ"),
        "help" to words("मदद","મદદ","मदत","ಸಹಾಯ","ಸಹಾಯം","உதவி","సహాయం","ସାହାଯ୍ୟ","সাহায্য", "ਮਦਦ"),
        "please" to words("कृपया","કૃપા કરીને","कृपया","ದಯವಿಟ್ಟು","ദയവായി","தயவுசெய்து","దయచేసి","ଦୟାକରି","অনুগ্রহ করে", "ਕਿਰਪਾ ਕਰਕੇ"),
        "come" to words("आइए","આવો","या","ಬನ್ನಿ","വരൂ","வாருங்கள்","రండి","ଆସନ୍ତୁ","আসুন", "ਆਓ"),
        "go" to words("जाओ","જાઓ","जा","ಹೋಗಿ","പോകൂ","போங்கள்","వెళ్లండి","ଯାଆନ୍ତୁ","যান", "ਜਾਓ"),
        "send" to words("भेजें","મોકલો","पाठवा","ಕಳುಹಿಸಿ","അയയ്ക്കൂ","அனுப்புங்கள்","పంపండి","ପଠାନ୍ତୁ","পাঠান", "ਭੇਜੋ"),
        "wait" to words("रुकिए","રાહ જુઓ","थांबा","ಕಾಯಿರಿ","കാത്തിരിക്കൂ","காத்திருங்கள்","వేచి ఉండండి","ଅପେକ୍ଷା କରନ୍ତୁ","অপেক্ষা করুন", "ਉਡੀਕੋ"),
        "reach" to words("पहुँचें","પહોંચો","पोहोचा","ತಲುಪಿ","എത്തൂ","சேருங்கள்","చేరుకోండి","ପହଞ୍ଚନ୍ତୁ","পৌঁছান", "ਪਹੁੰਚੋ"),
        "call" to words("बुलाएं","બોલાવો","बोलवा","ಕರೆಯಿರಿ","വിളിക്കൂ","அழையுங்கள்","పిలవండి","ଡାକନ୍ତୁ","ডাকুন", "ਬੁਲਾਓ"),
        "give" to words("दीजिए","આપો","द्या","ಕೊಡಿ","തരൂ","கொடுங்கள்","ఇవ్వండి","ଦିଅନ୍ତୁ","দিন", "ਦਿਓ"),
        "stop" to words("रुकें","રોકો","थांबा","ನಿಲ್ಲಿಸಿ","ನಿർത്തೂ","நிறுத்துங்கள்","ఆపండి","ଅଟକନ୍ତୁ","থামুন", "ਰੁਕੋ"),
        "safe" to words("सुरक्षित","સુરક્ષિત","सुरक्षित","સુರક્ષિત","സുരക്ഷിതം","பாதுகாப்பாக","సురక్షితం","ସୁരକ୍ଷିତ","নিরাপদ", "ਸੁਰੱਖਿਅਤ"),
        "danger" to words("खतरा","જોખમ","धोका","ಅಪಾಯ","അപകടം","ஆபத்து","ప్రమాదం","ବିପଦ","বিপদ", "ਖ਼ਤਰਾ"),
        "injured" to words("घायल","ઇજાગ્રસ્ત","जखमी","ಗಾಯಗೊಂಡ","പരിക്കേറ്റ","காயமடைந்த","గాయపడిన","ଆହତ","আহত", "ਜ਼ਖਮੀ"),
        "trapped" to words("फँसे","ફસાયેલા","अडकलेले","ಸಿಲುಕಿಕೊಂಡ","കുടുങ്ങിയ","சிக்கிய","చిక్కుకున్న","ଫସିରହିଥିବା","আটকে", "ਫਸੇ"),
        "alive" to words("जीवित","જીવંત","जिवंत","ಜೀವಂತ","ജീവനോടെ","உயிருடன்","సజీవంగా","ଜୀବିତ","জীবিত", "ਜਿਉਂਦਾ"),
        "yes" to words("हाँ","હા","हो","ಹೌದು","അതെ","ஆம்","அవును","ହଁ","হ্যাঁ", "ਹਾਂ"),
        "no" to words("नहीं","ના","नाही","ಇಲ್ಲ","ಇല്ല","இல்லை","లేదు","ନା","না", "ਨਹੀਂ"),
        "now" to words("अभी","હમણાં","आता","ಈಗ","ഇപ്പോൾ","ഇப்போது","ఇప్పుడు","ବର୍ତ୍ତମାନ","এখন", "ਹੁਣ"),
        "here" to words("यहाँ","અહીં","येथे","ಇಲ್ಲಿ","ഇവിടെ","இங்கே","ఇక్కడ","ଏଠାରେ","এখানে", "ਇੱਥੇ"),
        "there" to words("वहाँ","ત્યાં","तेथे","ಅಲ್ಲಿ","അവിടെ","அங்கே","అక్కడ","ସେଠାରେ","সেখানে", "ਉੱਥੇ"),
        "where" to words("कहाँ","ક્યાં","कुठे","ಎಲ್ಲಿ","എവിടെ","எங்கே","ఎక్కడ","କେଉଁଠି","কোথায়", "ਕਿੱਥੇ"),
        "what" to words("क्या","શું","काय","ಏನು","എന്ത്","என்ன","ఏమిటి","କ’ଣ","কি", "ਕੀ"),
        "who" to words("कौन","કોણ","कोण","ಯಾರು","ആര്","யார்","ఎవరు","କିଏ","কে", "ਕੌਣ"),
        "how" to words("कैसे","કેવી રીતે","कसे","ಹೇಗೆ","എങ്ങനെ","எப்படி","ఎలా","କିପରି","কীভাবে", "ਕਿਵੇਂ"),
        "home" to words("घर","ઘર","घर","ಮನೆ","വീട്","வீடு","ఇల్లు","ଘର","বাড়ি", "ਘਰ"),
        "hospital" to words("अस्पताल","હોસ્પિટલ","रुग्णालय","ಆಸ್ಪತ್ರೆ","ಆಶുപത്രി","மருத்துவமனை","ఆసుపత్రి","ଡାକ୍ତରଖାନା","হাসপাতাল", "ਹਸਪਤਾਲ"),
        "doctor" to words("डॉक्टर","ડૉક્ટર","डॉक्टर","ವೈದ್ಯರು","ഡോക്ടർ","மருத்துவர்","వైద్యుడు","ଡାക്ടର","ডাক্তার", "ਡਾਕਟਰ"),
        "ambulance" to words("एम्बुलेंस","એમ્બ્યુલન્સ","रुग्णवाहिका","ಆಂಬುಲೆನ್ಸ್","ആംബുലൻസ്","ஆம்புலன்ஸ்","అంబులెన్స్","ଆମ୍ବୁଲାନ୍ସ","অ্যাম্বুলেন্স", "ਐਂਬੂਲੈਂਸ"),
        "police" to words("पुलिस","પોલીસ","पोलीस","ಪೊಲೀಸ್","പോലീസ്","காவல்துறை","పోలీసు","ପୋଲିସ","পুলিশ", "ਪੁਲਿਸ"),
        "food" to words("भोजन","ખોરાક","अन्न","ಆಹಾರ","ഭക്ഷണം","உணவு","ఆహారం","ଖାଦ୍ୟ","খাবার", "ਖਾਣਾ"),
        "water" to words("पानी","પાણી","पाणी","ನೀರು","വെള്ളം","தண்ணீர்","నీరు","ପାଣି","জল", "ਪਾਣੀ"),
        "medicine" to words("दवा","દવા","औषध","ಔಷಧ","മരുന്ന്","மருந்து","మందు","ଔଷଧ","ওষুধ", "ਦਵਾਈ"),
        "phone" to words("फ़ोन","ફોન","फोन","ಫೋನ್","ഫോൺ","தொலைபேசி","ఫోన్","ଫୋନ","ফোন", "ਫ਼ੋਨ"),
        "battery" to words("बैटरी","બેટરી","બॅटरी","ಬ್ಯಾಟರಿ","ബാറ്ററി","மின்கலம்","బ్యాటరీ","ବ୍ୟାଟେରୀ","ব্যাটারি", "ਬੈਟਰੀ"),
        "signal" to words("सिग्नल","સિગ્નલ","सिग्नल","ಸಿಗ್ನಲ್","സിഗ്നൽ","சிக்னல்","సిగ్నల్","ସିଗନାଲ","সিগন্যাল", "ਸਿਗਨਲ"),
        "people" to words("लोग","લોકો","लोक","ಜನರು","ആളുകൾ","மக்கள்","ప్రజలు","ଲୋକମାନେ","মানুষ", "ਲੋਕ"),
        "child" to words("बच्चा","બાળક","बाळ","ಮಗು","കുട്ടി","குழந்தை","పిల్లవాడు","ଶିଶୁ","শিশু", "ਬੱਚਾ"),
        "children" to words("बच्चे","બાળકો","मुले","ಮಕ್ಕಳು","കുട്ടികൾ","குழந்தைகள்","పిల్లలు","ପିଲାମାନେ","বাচ্চারা", "ਬੱਚੇ"),
        "family" to words("परिवार","પરિવાર","कुटुंब","ಕುಟುಂಬ","കുടുംബം","குடும்பம்","కుటుంబం","ପରିବାର","পরিবার", "ਪਰਿਵਾਰ"),
        "road" to words("सड़क","રસ્તો","रस्ता","ರಸ್ತೆ","റോഡ്","சாலை","రోడ్డు","ରାସ୍ତା","রাস্তা", "ਸੜਕ"),
        "camp" to words("शिविर","શિબિર","शिबिर","ಶಿಬಿರ","ക്യാമ്പ്","முகாம்","శిబిరం","ଶିବିର","শিবির", "ਕੈਂਪ"),
        "shelter" to words("आश्रय","આશ્રય","निवारा","ಆಶ್ರಯ","അഭയകേന്ദ്രം","தங்குமிடம்","ఆశ్రయం","ଆଶ୍ରୟ","আশ্রয়", "ਆਸਰਾ"),
        "fire" to words("आग","આગ","आग","ಬೆಂಕಿ","തീ","தீ","మంట","ନିଆଁ","আগুন", "ਅੱਗ"),
        "blood" to words("खून","લોહી","રક્ત","ರಕ್ತ","രക്തം","இரத்தம்","రక్తం","ରକ୍ତ","রক্ত", "ਖੂਨ"),
        "pain" to words("दर्द","દર્દ","वेदना","ನೋವು","വേദന","வலி","నొప్పి","ଯନ୍ତ୍ରଣା","ব্যথা", "ਦਰਦ"),
        "one" to words("एक","એક","एक","ಒಂದು","ಒಂದು","ஒன்று","ఒకటి","ଏକ","এক", "ਇੱਕ"),
        "two" to words("दो","બે","दोन","ಎರಡು","രണ്ട്","இரண்டு","రెండు","ଦୁଇ","দুই", "ਦੋ"),
        "three" to words("तीन","ત્રણ","तीन","ಮೂರು","മൂന്ന്","மூன்று","మూడు","ତିନି","তিন", "ਤਿੰਨ"),
        "four" to words("चार","ચાર","चार","ನಾಲ್ಕು","നാല്","நான்கு","నాలుగు","ଚାରି","চার", "ਚਾਰ"),
        "five" to words("पाँच","પાંચ","पाच","ಐದು","ಅഞ്ച്","ஐந்து","ఐదు","ପାଞ୍ଚ","পাঁচ", "ਪੰਜ"),
        "ten" to words("दस","દસ","दहा","ಹತ್ತು","പത്ത്","பத்து","పది","ଦଶ","দশ", "ਦਸ"),
        "minutes" to words("मिनट","મિનિટ","मिनिटे","ನಿಮಿಷಗಳು","മിനിറ്റ്","நிமிடங்கள்","నిమిషాలు","ମିନିଟ୍","ମିନିଟ୍", "ਮਿੰਟ"),
        "minute" to words("मिनट","મિનિટ","मिनिट","ನಿಮಿಷ","മിനിറ്റ്","நிமிடம்","నిమిషం","ମିନିଟ୍","ମିନିଟ୍", "ਮਿੰਟ"),
        "in" to words("में","માં","मध्ये","ನಲ್ಲಿ","ൽ","இல்","లో","ରେ","তে", "ਵਿੱਚ"),
        "and" to words("और","અને","आणि","ಮತ್ತು","കൂടാതെ","மற்றும்","మరియు","ଏବଂ","এবং", "ਅਤੇ"),
        "with" to words("साथ","સાથે","सोबत","ಜೊತೆಗೆ","കൂടെ","உடன்","తో","ସହିତ","সাথে", "ਨਾਲ"),
        "near" to words("पास","પાસે","जवळ","ಹತ್ತಿರ","അടുത്ത്","அருகில்","దగ్గర","ନିକଟରେ","কাছে", "ਨੇੜੇ"),
        "quickly" to words("जल्दी","ઝડપથી","लवकर","ಬೇಗನೆ","പെട്ടെന്ന്","விரைவாக","త్వరగా","ଶୀଘ୍ର","তাড়াতাড়ি", "ਜਲਦੀ"),
        "urgently" to words("तत्काल","તાત્કાલિક","तातडीने","ತುರ್ತಾಗಿ","അടിയന്തരമായി","அவசரமாக","అత్యవసరంగా","ଜରୁରୀ","জরুরীভাবে", "ਤੁਰੰਤ"),
        "immediately" to words("तुरंत","તરત","त्वरित","ತಕ್ಷಣ","ഉടൻ തന്നെ","உடனடியாக","వెంటనే","ତୁରନ୍ତ","অবিলম্বে", "ਤੁਰੰਤ"),
        "good" to words("अच्छा","સારું","चांगले","ಒಳ್ಳೆಯದು","നല്ലത്","நல்லது","మంచిది","ଭଲ","ভালো", "ਚੰਗਾ"),
        "bad" to words("खराब","ખરાબ","वाईट","ಕೆಟ್ಟದ್ದು","മോശം","மோசமானது","చెడ్డది","ଖରାପ","খারাপ", "ਮਾੜਾ"),
    )

    private val indicToEnglishMap: Map<String, String> by lazy {
        val map = mutableMapOf<String, String>()
        englishLexicon.forEach { (english, translations) ->
            translations.forEach { (_, indicWord) ->
                val cleanIndic = normalize(indicWord)
                if (cleanIndic.isNotBlank() && !map.containsKey(cleanIndic)) {
                    map[cleanIndic] = english
                }
                map[indicWord.trim()] = english
            }
        }
        map
    }
}
