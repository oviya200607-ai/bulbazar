package org.itantra.app.speech

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.min
import org.json.JSONObject

/**
 * Fully offline CTC runner for the quantized AI4Bharat IndicConformer 600M export.
 * One shared model serves Hindi, Kannada, Malayalam, Tamil and Telugu; only one
 * model instance is resident in RAM.
 */
class AI4BharatIndicConformerEngine private constructor(
    private val environment: OrtEnvironment,
    private val preprocessor: OrtSession,
    private val encoder: OrtSession,
    private val ctcDecoder: OrtSession,
    private val vocabulary: Map<String, List<String>>,
) : AutoCloseable {

    @Synchronized
    fun transcribe(samples: FloatArray, languageCode: String): String {
        require(languageCode in LANGUAGE_STARTS) { "Unsupported AI4Bharat language: $languageCode" }
        val tokens = requireNotNull(vocabulary[languageCode]) { "Vocabulary missing for $languageCode" }
        floatTensor(samples).use { waveform ->
            longTensor(longArrayOf(samples.size.toLong())).use { waveformLength ->
                preprocessor.run(mapOf("waveforms" to waveform, "waveforms_lens" to waveformLength)).use { prepared ->
                    val features = prepared.get(0) as OnnxTensor
                    val featureLengths = prepared.get(1) as OnnxTensor
                    encoder.run(mapOf("audio_signal" to features, "length" to featureLengths)).use { encoded ->
                        val encodedAudio = encoded.get(0) as OnnxTensor
                        val encodedLengths = encoded.get(1) as OnnxTensor
                        ctcDecoder.run(mapOf("encoder_output" to encodedAudio)).use { decoded ->
                            return greedyCtc(
                                logits = decoded.get(0) as OnnxTensor,
                                encodedFrames = encodedLengths.longBuffer.get(0).toInt(),
                                languageCode = languageCode,
                                tokens = tokens,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun greedyCtc(
        logits: OnnxTensor,
        encodedFrames: Int,
        languageCode: String,
        tokens: List<String>,
    ): String {
        val shape = (logits.info as TensorInfo).shape
        require(shape.size == 3 && shape.last() >= TOTAL_VOCABULARY) {
            "Unexpected AI4Bharat CTC output: ${shape.joinToString("x")}" 
        }
        val frames = min(encodedFrames, shape[1].toInt())
        val vocabularySize = shape[2].toInt()
        val languageStart = requireNotNull(LANGUAGE_STARTS[languageCode])
        val values = logits.floatBuffer
        val transcript = StringBuilder()
        var previousGlobalId = -1
        repeat(frames) { frame ->
            val frameOffset = frame * vocabularySize
            var bestGlobalId = BLANK_ID
            var bestScore = values.get(frameOffset + BLANK_ID)
            repeat(LANGUAGE_VOCABULARY) { localId ->
                val globalId = languageStart + localId
                val score = values.get(frameOffset + globalId)
                if (score > bestScore) {
                    bestScore = score
                    bestGlobalId = globalId
                }
            }
            if (bestGlobalId != BLANK_ID && bestGlobalId != previousGlobalId) {
                val token = tokens.getOrNull(bestGlobalId - languageStart) ?: ""
                if (token.isNotEmpty() && token != "<unk>" && token != "|") {
                    transcript.append(token)
                }
            }
            previousGlobalId = bestGlobalId
        }
        val result = transcript.toString()
            .replace('▁', ' ')
            .replace('\u2581', ' ')
            .replace(Regex("\\s+"), " ")
            .replace(Regex("\\s+([,.!?;:])"), "$1")
            .trim()
        android.util.Log.i("IndicConformer", "transcribe language=$languageCode frames=$frames result=\"$result\"")
        return result
    }

    private fun floatTensor(values: FloatArray): OnnxTensor = OnnxTensor.createTensor(
        environment,
        FloatBuffer.wrap(values),
        longArrayOf(1, values.size.toLong()),
    )

    private fun longTensor(values: LongArray): OnnxTensor = OnnxTensor.createTensor(
        environment,
        LongBuffer.wrap(values),
        longArrayOf(values.size.toLong()),
    )

    override fun close() {
        runCatching { preprocessor.close() }
        runCatching { encoder.close() }
        runCatching { ctcDecoder.close() }
    }

    companion object {
        const val PACK_DIRECTORY = "indicconformer-600m-int8"
        private const val BLANK_ID = 5632
        private const val TOTAL_VOCABULARY = 5633
        private const val LANGUAGE_VOCABULARY = 256
        private const val MINIMUM_ENCODER_BYTES = 600L * 1024L * 1024L
        private val REQUIRED_FILES = listOf(
            "nemo128.onnx",
            "encoder.android.onnx",
            "Constant_1970_attr__value",
            "ctc_decoder.onnx",
            "vocab.json",
        )
        private val LANGUAGE_STARTS = mapOf(
            "hi" to 1536,
            "kn" to 1792,
            "ml" to 2560,
            "ta" to 4864,
            "te" to 5120,
            "bn" to 256,
            "gu" to 1280,
            "mr" to 2816,
            "or" to 3584,
            "pa" to 3840,
        )

        fun directory(context: Context): File = File(
            SpeechModelPackStore(context).rootDirectory(),
            "shared/$PACK_DIRECTORY",
        )

        fun isInstalled(context: Context): Boolean {
            val directory = directory(context)
            return REQUIRED_FILES.all { File(directory, it).isFile } &&
                File(directory, "encoder.android.onnx").length() >= MINIMUM_ENCODER_BYTES
        }

        fun load(context: Context): AI4BharatIndicConformerEngine {
            val directory = directory(context)
            require(isInstalled(context)) { "AI4Bharat IndicConformer INT8 pack is missing or incomplete" }
            val environment = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(min(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)))
                setInterOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
            }
            try {
                val vocabularyJson = JSONObject(File(directory, "vocab.json").readText())
                val vocabulary = LANGUAGE_STARTS.keys.associateWith { language ->
                    val array = vocabularyJson.getJSONArray(language)
                    List(array.length()) { index -> array.getString(index) }
                }
                return AI4BharatIndicConformerEngine(
                    environment = environment,
                    preprocessor = environment.createSession(File(directory, "nemo128.onnx").absolutePath, options),
                    encoder = environment.createSession(File(directory, "encoder.android.onnx").absolutePath, options),
                    ctcDecoder = environment.createSession(File(directory, "ctc_decoder.onnx").absolutePath, options),
                    vocabulary = vocabulary,
                )
            } finally {
                options.close()
            }
        }
    }
}
