package org.itantra.app.speech

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.reecedunn.espeak.SpeechSynthesis
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.sin
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PremiumSpeechEnginesInstrumentedTest {
    @Test
    fun whisperTurboPackLoadsThroughNativeRuntime() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assumeTrue("Premium English pack is not installed on this device", WhisperTurboEngine.isInstalled(context))
        WhisperTurboEngine.load(context).use { engine ->
            assertNotNull(engine)
        }
    }

    @Test
    fun ai4BharatPackLoadsAllThreeOnnxSessions() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assumeTrue("AI4Bharat pack is not installed on this device", AI4BharatIndicConformerEngine.isInstalled(context))
        AI4BharatIndicConformerEngine.load(context).use { engine ->
            assertNotNull(engine)
        }
    }

    @Test
    fun ai4BharatPackRunsAnEndToEndOfflineInference() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assumeTrue("AI4Bharat pack is not installed on this device", AI4BharatIndicConformerEngine.isInstalled(context))
        AI4BharatIndicConformerEngine.load(context).use { engine ->
            assertNotNull(engine.transcribe(FloatArray(16_000), "hi"))
        }
    }

    @Test
    fun bundledWhisperSmallCompletesPhoneSizedInference() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val base = "sherpa-onnx-whisper-small"
        val recognizer = OfflineRecognizer(
            context.assets,
            OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = "$base/small-encoder.int8.onnx",
                        decoder = "$base/small-decoder.int8.onnx",
                        language = "en",
                        task = "transcribe",
                        tailPaddings = -1,
                    ),
                    tokens = "$base/small-tokens.txt",
                    numThreads = 4,
                    debug = false,
                    provider = "cpu",
                    modelType = "whisper",
                ),
                decodingMethod = "greedy_search",
            ),
        )
        try {
            val stream = recognizer.createStream()
            try {
                val samples = FloatArray(16_000) { index ->
                    (sin(index * 2.0 * Math.PI * 220.0 / 16_000.0) * 0.08).toFloat()
                }
                stream.acceptWaveform(samples, 16_000)
                val started = System.currentTimeMillis()
                recognizer.decode(stream)
                val elapsed = System.currentTimeMillis() - started
                assertNotNull(recognizer.getResult(stream).text)
                assertTrue("Whisper Small took ${elapsed}ms", elapsed < 30_000L)
            } finally {
                stream.release()
            }
        } finally {
            recognizer.release()
        }
    }

    @Test
    fun bundledWhisperSmallRecognizesEmergencyWords() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val voiceData = bundledEspeakDataDirectory(context)
        assumeTrue("Bundled eSpeak data has not been prepared", voiceData.isDirectory)
        val samples = synthesizeEnglish("I need rescue", voiceData.absolutePath)
        val base = "sherpa-onnx-whisper-small"
        val recognizer = OfflineRecognizer(
            context.assets,
            OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = "$base/small-encoder.int8.onnx",
                        decoder = "$base/small-decoder.int8.onnx",
                        language = "en",
                        task = "transcribe",
                        tailPaddings = -1,
                    ),
                    tokens = "$base/small-tokens.txt",
                    numThreads = 4,
                    debug = false,
                    provider = "cpu",
                    modelType = "whisper",
                ),
                decodingMethod = "greedy_search",
            ),
        )
        try {
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(samples, 16_000)
                recognizer.decode(stream)
                val text = recognizer.getResult(stream).text.lowercase()
                assertTrue("Emergency phrase was transcribed as '$text'", "rescue" in text)
            } finally {
                stream.release()
            }
        } finally {
            recognizer.release()
        }
    }

    private fun synthesizeEnglish(text: String, dataPath: String): FloatArray {
        val pcm = ByteArrayOutputStream()
        val completed = CountDownLatch(1)
        val synthesis = SpeechSynthesis(dataPath, object : SpeechSynthesis.Callback {
            override fun onAudio(pcm16: ByteArray) {
                synchronized(pcm) { pcm.write(pcm16) }
            }

            override fun onComplete() {
                completed.countDown()
            }
        })
        assertTrue(synthesis.setLanguage("en"))
        synthesis.setRate(145)
        assertTrue(synthesis.synthesize(text))
        assertTrue("Speech synthesis timed out", completed.await(10, TimeUnit.SECONDS))
        val source = synchronized(pcm) { pcm.toByteArray() }
        val sourceSamples = FloatArray(source.size / 2) { index ->
            val low = source[index * 2].toInt() and 0xff
            val high = source[index * 2 + 1].toInt()
            ((high shl 8) or low).toShort() / 32768f
        }
        val outputSize = (sourceSamples.size.toLong() * 16_000 / synthesis.sampleRate).toInt()
        return FloatArray(outputSize + 8_000) { index ->
            if (index >= outputSize) 0f else {
                val position = index.toDouble() * synthesis.sampleRate / 16_000
                val left = position.toInt().coerceIn(0, sourceSamples.lastIndex)
                val right = (left + 1).coerceAtMost(sourceSamples.lastIndex)
                val fraction = (position - left).toFloat()
                sourceSamples[left] * (1f - fraction) + sourceSamples[right] * fraction
            }
        }
    }
}
