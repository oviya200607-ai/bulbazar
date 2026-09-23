package org.itantra.app.handsfree

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.reecedunn.espeak.SpeechSynthesis
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.itantra.app.speech.bundledEspeakDataDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HeyITantraInstrumentedTest {
    @Test
    fun bundledKeywordSpotterDetectsSynthesizedWakePhrase() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val voiceData = bundledEspeakDataDirectory(context)
        assumeTrue("Bundled eSpeak data has not been prepared", voiceData.isDirectory)

        val pcm = ByteArrayOutputStream()
        val completed = CountDownLatch(1)
        val synthesis = SpeechSynthesis(voiceData.absolutePath, object : SpeechSynthesis.Callback {
            override fun onAudio(pcm16: ByteArray) {
                synchronized(pcm) { pcm.write(pcm16) }
            }

            override fun onComplete() {
                completed.countDown()
            }
        })
        assertTrue(synthesis.setLanguage("en"))
        synthesis.setRate(145)
        assertTrue(synthesis.synthesize("Hey eye Tantra"))
        assertTrue("Wake phrase synthesis timed out", completed.await(10, TimeUnit.SECONDS))

        val source = synchronized(pcm) { pcm.toByteArray() }
        val sourceSamples = FloatArray(source.size / 2) { index ->
            val low = source[index * 2].toInt() and 0xff
            val high = source[index * 2 + 1].toInt()
            ((high shl 8) or low).toShort() / 32768f
        }
        val samples16k = resample(sourceSamples, synthesis.sampleRate, 16_000)

        val base = "sherpa-onnx-kws-hey-itantra"
        val spotter = KeywordSpotter(
            context.assets,
            KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = "$base/encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx",
                        decoder = "$base/decoder-epoch-13-avg-2-chunk-16-left-64.onnx",
                        joiner = "$base/joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx",
                    ),
                    tokens = "$base/tokens.txt",
                    numThreads = 1,
                    debug = false,
                    provider = "cpu",
                    modelType = "",
                ),
                maxActivePaths = 4,
                keywordsFile = "$base/keywords.txt",
                keywordsScore = 4.0f,
                keywordsThreshold = 0.03f,
                numTrailingBlanks = 1,
            ),
        )
        try {
            val stream = spotter.createStream()
            try {
                var detected = ""
                val padded = FloatArray(8_000 + samples16k.size + 16_000)
                samples16k.copyInto(padded, destinationOffset = 8_000)
                padded.asList().chunked(1_600).forEach { chunk ->
                    stream.acceptWaveform(chunk.toFloatArray(), 16_000)
                    while (spotter.isReady(stream)) {
                        spotter.decode(stream)
                        detected = spotter.getResult(stream).keyword.ifBlank { detected }
                    }
                }
                assertEquals("HEY_ITANTRA", detected)
            } finally {
                stream.release()
            }
        } finally {
            spotter.release()
        }
    }

    private fun resample(source: FloatArray, sourceRate: Int, targetRate: Int): FloatArray {
        if (sourceRate == targetRate) return source
        val outputSize = (source.size.toLong() * targetRate / sourceRate).toInt().coerceAtLeast(1)
        return FloatArray(outputSize) { index ->
            val sourcePosition = index.toDouble() * sourceRate / targetRate
            val left = sourcePosition.toInt().coerceIn(0, source.lastIndex)
            val right = (left + 1).coerceAtMost(source.lastIndex)
            val fraction = (sourcePosition - left).toFloat()
            source[left] * (1f - fraction) + source[right] * fraction
        }
    }
}
