package org.itantra.app.speech

import android.content.Context
import java.io.File

/** Native CPU runner for the external, quantized Whisper Large-v3-Turbo pack. */
class WhisperTurboEngine private constructor(
    private val native: WhisperTurboNative,
    private var handle: Long,
) : AutoCloseable {

    fun transcribe(samples: FloatArray, knownNames: Collection<String>, languageCode: String = "en"): String {
        check(handle != 0L) { "Whisper Large-v3-Turbo is closed" }
        val names = knownNames.map(String::trim).filter(String::isNotBlank).take(20)
        val prompt = buildString {
            append("Emergency rescue communication. Preserve names, phone numbers, locations, and medical terms exactly.")
            if (names.isNotEmpty()) append(" Known names: ${names.joinToString(", ")}.")
        }
        return native.nativeTranscribe(handle, samples, prompt, languageCode)
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    override fun close() {
        if (handle != 0L) {
            native.nativeRelease(handle)
            handle = 0L
        }
    }

    companion object {
        const val MODEL_FILENAME = "ggml-large-v3-turbo-q5_0.bin"
        private const val MINIMUM_MODEL_BYTES = 500L * 1024L * 1024L

        fun modelFile(context: Context): File = File(
            SpeechModelPackStore(context).directory("en", SpeechPackKind.STT),
            MODEL_FILENAME,
        )

        fun isInstalled(context: Context): Boolean = modelFile(context).let { it.isFile && it.length() >= MINIMUM_MODEL_BYTES }

        fun load(context: Context): WhisperTurboEngine {
            val model = modelFile(context)
            require(model.isFile && model.length() >= MINIMUM_MODEL_BYTES) {
                "Whisper Large-v3-Turbo pack is missing or incomplete"
            }
            val native = WhisperTurboNative()
            return WhisperTurboEngine(native, native.nativeCreate(model.absolutePath))
        }
    }
}

class WhisperTurboNative {
    init { System.loadLibrary("itantra_whisper") }

    external fun nativeCreate(modelPath: String): Long
    external fun nativeTranscribe(handle: Long, audio: FloatArray, prompt: String, language: String): String
    external fun nativeRelease(handle: Long)
}
