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
    private val pack = File(context.getExternalFilesDir(null), "model-packs/indictrans2-en-indic-int8")
    // Loading ORT's native core is intentionally deferred until the first neural
    // translation; opening the radio/chat UI must not pay the AI initialization cost.
    private val environment: OrtEnvironment by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        OrtEnvironment.getEnvironment()
    }
    private var sourceTokenizer: HuggingFaceTokenizer? = null
    private var targetTokenizer: HuggingFaceTokenizer? = null
    private var encoder: OrtSession? = null
    private var decoder: OrtSession? = null
    private var decoderPast: OrtSession? = null

    val installed: Boolean get() = REQUIRED_FILES.all { File(pack, it).isFile }

    @Synchronized
    fun translate(text: String, source: String, target: String): NeuralTranslation? {
        if (source != "en" || target == "en" || !installed) return null
        ensureLoaded()
        val started = System.currentTimeMillis()
        val src = requireNotNull(sourceTokenizer)
        val tgt = requireNotNull(targetTokenizer)
        val sourceTag = src.encode("eng_Latn", false, false).ids.first()
        val targetTag = src.encode(requireNotNull(LANGUAGE_TAGS[target]), false, false).ids.first()
        val body = src.encode(if (text.startsWith(' ')) text else " $text")
        val ids = longArrayOf(sourceTag, targetTag, *body.ids).map { if (it < SRC_DICT_SIZE) it else UNK_ID }.toLongArray()
        val mask = longArrayOf(1, 1, *body.attentionMask).copyOf(ids.size)

        longTensor(ids).use { inputIds ->
            longTensor(mask).use { attention ->
                requireNotNull(encoder).run(mapOf("input_ids" to inputIds, "attention_mask" to attention)).use { encoded ->
                    val hidden = encoded.get(0) as OnnxTensor
                    val outputIds = decode(hidden, attention)
                    val safe = outputIds.map { if (it < TGT_DICT_SIZE) it else UNK_ID }.toLongArray()
                    val devanagari = tgt.decode(safe, true).trim()
                    return NeuralTranslation(
                        text = IndicScriptTransliterator.fromDevanagari(devanagari, target),
                        latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1),
                    )
                }
            }
        }
    }

    private fun decode(hidden: OnnxTensor, attention: OnnxTensor): List<Long> {
        val output = mutableListOf(DECODER_START_ID)
        var previous: OrtSession.Result? = null
        try {
            repeat(MAX_NEW_TOKENS) { step ->
                longTensor(longArrayOf(output.last())).use { decoderInput ->
                    val result = if (step == 0) {
                        requireNotNull(decoder).run(mapOf(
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
                        requireNotNull(decoderPast).run(feed)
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
                    output += best.toLong()
                    if (best.toLong() == EOS_ID) return output
                }
            }
            return output
        } finally {
            previous?.close()
        }
    }

    private fun longTensor(values: LongArray): OnnxTensor =
        OnnxTensor.createTensor(environment, LongBuffer.wrap(values), longArrayOf(1, values.size.toLong()))

    private fun ensureLoaded() {
        if (encoder != null) return
        require(installed) { "IndicTrans2 INT8 model pack is incomplete" }
        sourceTokenizer = HuggingFaceTokenizer.newInstance(File(pack, "tokenizer_src.json").toPath())
        targetTokenizer = HuggingFaceTokenizer.newInstance(File(pack, "tokenizer_tgt.json").toPath())
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(min(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)))
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        encoder = environment.createSession(File(pack, "encoder_model.onnx").absolutePath, options)
        decoder = environment.createSession(File(pack, "decoder_model.onnx").absolutePath, options)
        decoderPast = environment.createSession(File(pack, "decoder_with_past_model.onnx").absolutePath, options)
        options.close()
    }

    @Synchronized
    override fun close() {
        runCatching { sourceTokenizer?.close() }
        runCatching { targetTokenizer?.close() }
        runCatching { encoder?.close() }
        runCatching { decoder?.close() }
        runCatching { decoderPast?.close() }
        sourceTokenizer = null; targetTokenizer = null; encoder = null; decoder = null; decoderPast = null
    }

    private companion object {
        const val SRC_DICT_SIZE = 32_322L
        const val TGT_DICT_SIZE = 122_672L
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
            "hi" to "hin_Deva", "gu" to "guj_Gujr", "mr" to "mar_Deva", "kn" to "kan_Knda",
            "ml" to "mal_Mlym", "ta" to "tam_Taml", "te" to "tel_Telu", "or" to "ory_Orya", "bn" to "ben_Beng",
        )
    }
}

internal object IndicScriptTransliterator {
    private val starts = mapOf("hi" to 0x0900, "mr" to 0x0900, "bn" to 0x0980, "gu" to 0x0a80, "or" to 0x0b00, "ta" to 0x0b80, "te" to 0x0c00, "kn" to 0x0c80, "ml" to 0x0d00)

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
