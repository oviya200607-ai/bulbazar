package org.itantra.app.translation

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import java.io.Closeable
import java.io.File
import java.nio.LongBuffer
import kotlin.math.min

data class NeuralTranslation(val text: String, val latencyMs: Long)

/** AI4Bharat IndicTrans2 distilled 200M, dynamic INT8, greedy CPU inference. */
class IndicTransInt8Engine(context: Context) : Closeable {
    private val externalPackRoot = context.getExternalFilesDir(null)?.let { File(it, "model-packs") }
    private val internalPackRoot = File(context.filesDir, "model-packs")
    private val englishToIndicPack: File
        get() = resolvePackDir("indictrans2-en-indic-int8")
    private val indicToEnglishPack: File
        get() = resolvePackDir("indictrans2-indic-en-int8")

    private fun resolvePackDir(name: String): File {
        val external = externalPackRoot?.let { File(it, name) }
        if (external != null && isPackInstalled(external)) return external
        val internal = File(internalPackRoot, name)
        if (isPackInstalled(internal)) return internal
        return external ?: internal
    }
    // Loading ORT's native core is intentionally deferred until the first neural
    // translation; opening the radio/chat UI must not pay the AI initialization cost.
    private val environment: OrtEnvironment by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        OrtEnvironment.getEnvironment()
    }
    private class DirectionSession(
        val sourceTokenizer: HuggingFaceTokenizer,
        val targetTokenizer: HuggingFaceTokenizer,
        val encoder: OrtSession,
        val decoder: OrtSession,
        val decoderPast: OrtSession,
    ) : Closeable {
        override fun close() {
            runCatching { sourceTokenizer.close() }
            runCatching { targetTokenizer.close() }
            runCatching { encoder.close() }
            runCatching { decoder.close() }
            runCatching { decoderPast.close() }
        }
    }

    private val loadedSessions = HashMap<Direction, DirectionSession>()

    /** Kept for the existing English-to-Indic pack checks. */
    val installed: Boolean get() = isPackInstalled(englishToIndicPack)
    val indicToEnglishInstalled: Boolean get() = isPackInstalled(indicToEnglishPack)
    val sixLanguageInstalled: Boolean get() = installed && indicToEnglishInstalled

    fun missingPacksFor(source: String, target: String): List<String> {
        if (source == target || source !in LANGUAGE_TAGS || target !in LANGUAGE_TAGS) return emptyList()
        val missing = mutableListOf<String>()
        if (source != "en" && !indicToEnglishInstalled) missing += "indictrans2-indic-en-int8"
        if (target != "en" && !installed) missing += "indictrans2-en-indic-int8"
        return missing
    }

    fun supportsPairOffline(source: String, target: String): Boolean =
        source in LANGUAGE_TAGS && target in LANGUAGE_TAGS && missingPacksFor(source, target).isEmpty()

    @Synchronized
    fun translate(text: String, source: String, target: String): NeuralTranslation? {
        if (source == target || source !in LANGUAGE_TAGS || target !in LANGUAGE_TAGS) return null
        return when {
            source == "en" -> translateDirection(text, source, target, Direction.ENGLISH_TO_INDIC)
            target == "en" -> translateDirection(text, source, target, Direction.INDIC_TO_ENGLISH)
            else -> {
                val english = translateDirection(text, source, "en", Direction.INDIC_TO_ENGLISH) ?: return null
                val translated = translateDirection(english.text, "en", target, Direction.ENGLISH_TO_INDIC) ?: return null
                translated.copy(latencyMs = english.latencyMs + translated.latencyMs)
            }
        }
    }

    private fun translateDirection(text: String, source: String, target: String, direction: Direction): NeuralTranslation? {
        val pack = packFor(direction)
        if (!isPackInstalled(pack)) return null
        return try {
            val session = ensureLoaded(direction, pack)
            val started = System.currentTimeMillis()
            val src = session.sourceTokenizer
            val tgt = session.targetTokenizer
            val cleanText = text.trim()
            if (cleanText.isEmpty()) return null
            val sourceTag = requireNotNull(LANGUAGE_TAGS[source])
            val targetTag = requireNotNull(LANGUAGE_TAGS[target])
            val normalized = if (source == "en") normalizeSpacing(cleanText) else IndicScriptTransliterator.toDevanagari(cleanText, source)
            val prompt = "$sourceTag $targetTag $normalized"
            val encoded = src.encode(prompt)
            val ids = encoded.ids
                .map { if (it < direction.sourceDictionarySize) it else UNK_ID }
                .toLongArray()
            val mask = encoded.attentionMask

            longTensor(ids).use { inputIds ->
                longTensor(mask).use { attention ->
                    session.encoder.run(mapOf("input_ids" to inputIds, "attention_mask" to attention)).use { encodedOut ->
                        val hidden = encodedOut.get(0) as OnnxTensor
                        val outputIds = decode(session, hidden, attention)
                        val safe = outputIds.map { if (it < direction.targetDictionarySize) it else UNK_ID }.toLongArray()
                        val devanagari = tgt.decode(safe, true).trim()
                        val cleanDevanagari = normalizeSpacing(devanagari.replace('▁', ' ').replace('\u2581', ' '))
                        val rawTranslated = if (target == "en") cleanDevanagari else IndicScriptTransliterator.fromDevanagari(cleanDevanagari, target)
                        val translatedText = normalizeSpacing(rawTranslated)
                        android.util.Log.i("IndicTrans", "translateDirection $source->$target latencyMs=${System.currentTimeMillis() - started} output=\"$translatedText\"")
                        NeuralTranslation(
                            text = translatedText,
                            latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1),
                        )
                    }
                }
            }
        } catch (error: Throwable) {
            android.util.Log.e("IndicTrans", "Neural translation failed ($source->$target): ${error.message}", error)
            null
        }
    }

    private fun decode(session: DirectionSession, hidden: OnnxTensor, attention: OnnxTensor): List<Long> {
        val output = mutableListOf<Long>()
        var previous: OrtSession.Result? = null
        try {
            repeat(MAX_NEW_TOKENS) { step ->
                val inputToken = if (step == 0) DECODER_START_ID else output.last()
                longTensor(longArrayOf(inputToken)).use { decoderInput ->
                    val result = if (step == 0) {
                        session.decoder.run(mapOf(
                            "input_ids" to decoderInput,
                            "encoder_hidden_states" to hidden,
                            "encoder_attention_mask" to attention,
                        ))
                    } else {
                        val old = requireNotNull(previous)
                        val feed = linkedMapOf<String, OnnxTensor>(
                            "input_ids" to decoderInput,
                            "encoder_attention_mask" to attention,
                        )
                        repeat(NUM_LAYERS) { layer ->
                            val offset = 1 + layer * 4
                            feed["past_key_values.$layer.decoder.key"] = old.get(offset) as OnnxTensor
                            feed["past_key_values.$layer.decoder.value"] = old.get(offset + 1) as OnnxTensor
                            feed["past_key_values.$layer.encoder.key"] = old.get(offset + 2) as OnnxTensor
                            feed["past_key_values.$layer.encoder.value"] = old.get(offset + 3) as OnnxTensor
                        }
                        session.decoderPast.run(feed)
                    }
                    val logits = result.get(0) as OnnxTensor
                    val shape = (logits.info as TensorInfo).shape
                    val vocabulary = shape.last().toInt()
                    val sequence = shape[shape.size - 2].toInt()
                    val values = logits.floatBuffer
                    val start = (sequence - 1) * vocabulary
                    var best = 0
                    var score = Float.NEGATIVE_INFINITY
                    for (index in 0 until vocabulary) {
                        val value = values.get(start + index)
                        if (value > score) { score = value; best = index }
                    }
                    previous?.close()
                    previous = result
                    val predictedId = best.toLong()
                    if (predictedId == EOS_ID) return output
                    output += predictedId
                }
            }
            return output
        } finally {
            previous?.close()
        }
    }

    private fun longTensor(values: LongArray): OnnxTensor =
        OnnxTensor.createTensor(environment, LongBuffer.wrap(values), longArrayOf(1, values.size.toLong()))

    private fun ensureLoaded(direction: Direction, pack: File): DirectionSession {
        loadedSessions[direction]?.let { return it }
        // Evict opposite direction session to prevent dual ~700MB ORT models (~1.4GB) coexisting in RAM and crashing devices
        loadedSessions.entries.toList().forEach { (d, s) ->
            if (d != direction) {
                runCatching { s.close() }
                loadedSessions.remove(d)
            }
        }
        System.gc()
        require(isPackInstalled(pack)) { "IndicTrans2 INT8 ${direction.packName} model pack is incomplete" }
        val src = HuggingFaceTokenizer.newInstance(File(pack, "tokenizer_src.json").toPath())
        val tgt = HuggingFaceTokenizer.newInstance(File(pack, "tokenizer_tgt.json").toPath())
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(min(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)))
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
        }
        val enc = environment.createSession(File(pack, "encoder_model.onnx").absolutePath, options)
        val dec = environment.createSession(File(pack, "decoder_model.onnx").absolutePath, options)
        val decPast = environment.createSession(File(pack, "decoder_with_past_model.onnx").absolutePath, options)
        options.close()
        val session = DirectionSession(src, tgt, enc, dec, decPast)
        loadedSessions[direction] = session
        return session
    }

    @Synchronized
    override fun close() {
        loadedSessions.values.forEach { it.close() }
        loadedSessions.clear()
    }

    private fun isPackInstalled(pack: File): Boolean = REQUIRED_FILES.all { File(pack, it).isFile }

    private fun packFor(direction: Direction): File = when (direction) {
        Direction.ENGLISH_TO_INDIC -> englishToIndicPack
        Direction.INDIC_TO_ENGLISH -> indicToEnglishPack
    }

    private fun normalizeSpacing(text: String): String = text.trim()
        .replace(Regex("\\s+"), " ")
        .replace(Regex("\\s+([,.!?;:\u0964\u0965])"), "$1")

    private companion object {
        const val UNK_ID = 3L
        const val DECODER_START_ID = 2L
        const val EOS_ID = 2L
        const val NUM_LAYERS = 18
        const val MAX_NEW_TOKENS = 96
        val REQUIRED_FILES = listOf(
            "encoder_model.onnx", "encoder_model.onnx.data", "decoder_model.onnx",
            "decoder_shared.onnx.data", "decoder_with_past_model.onnx", "tokenizer_src.json", "tokenizer_tgt.json",
        )
        val LANGUAGE_TAGS = mapOf(
            "en" to "eng_Latn", "hi" to "hin_Deva", "kn" to "kan_Knda", "ml" to "mal_Mlym",
            "ta" to "tam_Taml", "te" to "tel_Telu", "bn" to "ben_Beng", "gu" to "guj_Gujr",
            "mr" to "mar_Deva", "pa" to "pan_Guru", "or" to "ory_Orya",
        )
    }

    private enum class Direction(
        val packName: String,
        val sourceDictionarySize: Long,
        val targetDictionarySize: Long,
    ) {
        ENGLISH_TO_INDIC("English-to-Indic", 32_322L, 122_672L),
        INDIC_TO_ENGLISH("Indic-to-English", 122_672L, 32_322L),
    }
}

internal object IndicScriptTransliterator {
    private val starts = mapOf(
        "hi" to 0x0900, "mr" to 0x0900, "bn" to 0x0980, "pa" to 0x0a00,
        "gu" to 0x0a80, "or" to 0x0b00, "ta" to 0x0b80, "te" to 0x0c00,
        "kn" to 0x0c80, "ml" to 0x0d00
    )

    fun fromDevanagari(text: String, target: String): String {
        val targetStart = starts[target] ?: return text
        if (targetStart == 0x0900) return text
        return buildString(text.length) {
            text.forEach { character ->
                var offset = character.code - 0x0900
                if (offset in 0..0x6f && character != '\u0964' && character != '\u0965') {
                    if (target == "ta") offset = correctTamil(offset)
                    append((targetStart + offset).toChar())
                } else append(character)
            }
        }
    }

    fun toDevanagari(text: String, source: String): String {
        val sourceStart = starts[source] ?: return text
        val normalized = if (source == "ml") normalizeMalayalamChillus(text) else text
        if (sourceStart == 0x0900) return normalizeDigits(normalized, sourceStart)
        return buildString(normalized.length) {
            normalized.forEach { character ->
                val offset = character.code - sourceStart
                when {
                    offset in 0x66..0x6f -> append(('0'.code + offset - 0x66).toChar())
                    offset in 0..0x6f -> append((0x0900 + offset).toChar())
                    else -> append(character)
                }
            }
        }
    }

    private fun normalizeDigits(text: String, scriptStart: Int): String = buildString(text.length) {
        text.forEach { character ->
            val offset = character.code - scriptStart
            if (offset in 0x66..0x6f) append(('0'.code + offset - 0x66).toChar()) else append(character)
        }
    }

    private fun normalizeMalayalamChillus(text: String): String = text
        .replace("ൺ", "ണ്")
        .replace("ൻ", "ന്")
        .replace("ർ", "ര്")
        .replace("ൽ", "ല്")
        .replace("ൾ", "ള്")
        .replace("ൿ", "ക്")

    private fun correctTamil(value: Int): Int {
        var offset = value
        if (offset in 0x15..0x28 && offset != 0x1c) {
            val remainder = (offset - 0x15) % 5
            if (remainder != 0 && remainder != 4) offset = 0x15 + 5 * ((offset - 0x15) / 5)
        }
        if (offset in 0x2b..0x2d) offset = 0x2a
        if (offset == 0x36) offset = 0x37
        return offset
    }
}
