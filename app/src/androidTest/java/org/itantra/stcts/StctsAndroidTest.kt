package org.itantra.stcts

import androidx.test.platform.app.InstrumentationRegistry
import org.itantra.app.model.*
import org.itantra.app.speech.*
import org.itantra.app.transport.*
import org.itantra.wire.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class StctsAndroidTest {
    @Test fun recordedEnglishThroughAsrBrotliProsodyEncryptionAndSpeaker() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assertTrue("Native Brotli must be installed", BrotliNative.available)
        val wav = instrumentation.context.assets.open("stcts-recorded-jfk.wav").use { it.readBytes() }
        val buffer = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var pcm = byteArrayOf()
        while (offset + 8 <= wav.size) {
            val name = wav.copyOfRange(offset, offset+4).toString(Charsets.US_ASCII)
            val size = buffer.getInt(offset+4)
            require(size >= 0 && offset+8L+size <= wav.size)
            if (name == "fmt ") {
                assertEquals(1, buffer.getShort(offset+8).toInt())
                assertEquals(1, buffer.getShort(offset+10).toInt())
                assertEquals(16000, buffer.getInt(offset+12))
                assertEquals(16, buffer.getShort(offset+22).toInt())
            }
            if (name == "data") pcm = wav.copyOfRange(offset+8, offset+8+size)
            offset += 8+size+(size and 1)
        }
        assertTrue(pcm.isNotEmpty())
        val durationMs = pcm.size * 1000L / 32000
        val cpuBefore = android.os.Process.getElapsedCpuTime()
        val recognizer = OfflineSpeechRecognizer(context, experimentalProsody = true)
        val final: AsrEvent.Final
        val sttStart: Long
        try {
            recognizer.prepare("en")
            val ready = withTimeout(120000) { recognizer.state.first { it.status == AsrStatus.READY || it.status == AsrStatus.ERROR } }
            assertEquals(AsrStatus.READY, ready.status)
            val transcript = async(start = CoroutineStart.UNDISPATCHED) {
                recognizer.events.first { it is AsrEvent.Final || it is AsrEvent.Failure }
            }
            sttStart = android.os.SystemClock.elapsedRealtime()
            recognizer.transcribeRecordedPcm(pcm)
            final = withTimeout(180000) { transcript.await() } as AsrEvent.Final
        } finally { recognizer.close() }
        val sttMs = android.os.SystemClock.elapsedRealtime() - sttStart
        assertTrue(final.text.isNotBlank())
        val features = requireNotNull(final.stctsProsody)
        assertEquals(durationMs.toInt(), SparseProsody.decode(java.util.Base64.getDecoder().decode(features)).durationMs)
        val message = RadioMessage(
            id = "12dabceb-2284-45d3-bae7-4bcc6068660d", text = final.text,
            sourceLanguage = "en", targetLanguage = "en", direction = MessageDirection.SENT,
            sentAtMs = 1788570000000L, recipientId = "stcts-receiver",
            semantic = SemanticPayload(intent = SemanticIntent.UNKNOWN, confidence = 0f,
                entities = mapOf(StctsSpeechCodec.ENTITY to features)))
        val sender = NodeCrypto(context, "stcts-benchmark-sender")
        val receiver = NodeCrypto(context, "stcts-benchmark-receiver")
        val plain = MessageCodec.encode(message, "stcts-sender", "Recorded benchmark")
        val packed = requireNotNull(StctsSpeechCodec.encode(plain))
        assertEquals(final.text, JSONObject(StctsSpeechCodec.decode(packed)).getString("text"))
        val baselineMessage = message.copy(semantic = message.semantic!!.copy(entities = emptyMap()))
        val baseline = MessageCodec.encodeSealed(baselineMessage, "stcts-sender", "Recorded benchmark", receiver.publicKey, sender)
        val experimental = MessageCodec.encodeSealed(message, "stcts-sender", "Recorded benchmark", receiver.publicKey, sender,
            binarySpeech = true, stcts = true)
        val opened = MessageCodec.open(MessageCodec.decodeFrame(experimental) as WireFrame.SealedMessage, receiver)
        assertEquals(final.text, opened.packet.text)
        assertEquals(features, opened.packet.semantic!!.entities[StctsSpeechCodec.ENTITY])
        val damaged = JSONObject(experimental)
        val ciphertext = java.util.Base64.getDecoder().decode(damaged.getString("ciphertext"))
        ciphertext[0] = (ciphertext[0].toInt() xor 1).toByte()
        damaged.put("ciphertext", java.util.Base64.getEncoder().encodeToString(ciphertext))
        assertTrue(runCatching { MessageCodec.open(MessageCodec.decodeFrame(damaged.toString()) as WireFrame.SealedMessage, receiver) }.isFailure)

        fun framedSession(frame: String, v2: Boolean): Long {
            val a = SessionWire(); val b = SessionWire()
            fun transfer(from: SessionWire, to: SessionWire, raw: String, enable: Boolean) {
                val bytes = ByteArrayOutputStream()
                from.write(DataOutputStream(bytes), raw, true, enable, raw)
                val restored = to.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray())), enable)
                assertEquals(JSONObject(raw).getString("type"), JSONObject(restored).getString("type"))
            }
            transfer(a,b,MessageCodec.encodeHello("stcts-sender","Recorded benchmark","en",sender.publicKey),false)
            transfer(b,a,MessageCodec.encodeHello("stcts-receiver","Receiver","en",receiver.publicKey),false)
            transfer(a,b,frame,v2)
            transfer(b,a,MessageCodec.encodeAcknowledgement(message.id),v2)
            return a.tx.get()+b.tx.get()
        }
        val baselineBytes = framedSession(baseline,false)
        val newBytes = framedSession(experimental,true)
        val live = if (InstrumentationRegistry.getArguments().getString("wifi") == "true") {
            JSONObject().put("baseline", liveSession(context, baselineMessage, false))
                .put("stcts", liveSession(context, message, true))
        } else null
        val loaded = CountDownLatch(1); val played = CountDownLatch(1)
        var ttsState: OfflineTtsState? = null
        val player = OfflineSpeechPlayer(context) {
            if (it.ready) loaded.countDown()
            if (it.playbackComplete) { ttsState = it; played.countDown() }
        }
        try {
            assertTrue("Bundled TTS loading", loaded.await(60,TimeUnit.SECONDS))
            player.speak(opened.packet.text,"en",false,features)
            assertTrue("STCTS receiver playback", played.await(120,TimeUnit.SECONDS))
        } finally { player.shutdown() }
        val report = JSONObject()
            .put("fixture","stcts-recorded-jfk.wav").put("audioMs",durationMs).put("sttMs",sttMs)
            .put("recognizedText",final.text).put("stctsPlainBytes",packed.size)
            .put("simulatedFramedBaselineBytes",baselineBytes).put("simulatedFramedStctsBytes",newBytes)
            .put("wifiDirectMeasured",live != null).put("live", live ?: JSONObject.NULL).put("opusAvailable",false)
            .put("ttsStreamingMs",ttsState!!.synthesisMs).put("ttsAudioMs",ttsState!!.audioMs)
            .put("processCpuDeltaMs",android.os.Process.getElapsedCpuTime()-cpuBefore)
            .put("finalProcessPssKb",android.os.Debug.getPss())
        File(context.filesDir,"stcts-recorded-benchmark.json").writeText(report.toString(2))
        android.util.Log.i("ITantraSTCTS","RECORDED_BENCHMARK "+report.toString())
        Unit
    }

    private fun liveSession(context: android.content.Context, original: RadioMessage, v2: Boolean): JSONObject {
        val ready = CountDownLatch(1)
        var info: android.net.wifi.p2p.WifiP2pInfo? = null
        val manager = context.getSystemService(android.content.Context.WIFI_P2P_SERVICE) as android.net.wifi.p2p.WifiP2pManager
        val channel = manager.initialize(context, context.mainLooper, null)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            manager.requestConnectionInfo(channel) { info = it; ready.countDown() }
        }
        assertTrue(ready.await(10,TimeUnit.SECONDS))
        val group = requireNotNull(info)
        require(group.groupFormed && !group.isGroupOwner) { "Run Wi-Fi benchmark on the joined client phone, with Narzo hosting" }
        val owner = requireNotNull(group.groupOwnerAddress)
        val identity = "benchmark-${java.util.UUID.randomUUID()}"
        val crypto = NodeCrypto(context,"stcts-live-benchmark")
        val wire = SessionWire()
        val started = android.os.SystemClock.elapsedRealtime()
        val cpuStart = android.os.Process.getElapsedCpuTime()
        java.net.Socket().use { socket ->
            socket.tcpNoDelay = true
            socket.soTimeout = 120000
            socket.connect(java.net.InetSocketAddress(owner,28973),5000)
            val input = DataInputStream(socket.getInputStream())
            val output = DataOutputStream(socket.getOutputStream())
            val hello = JSONObject(MessageCodec.encodeHello(identity,"STCTS recorded speech TEST","en",crypto.publicKey))
            if (!v2) { hello.remove("session"); hello.remove("speech") }
            wire.write(output,hello.toString(),false,false,hello.toString()); output.flush()
            val host = MessageCodec.decodeFrame(wire.read(input,false)) as WireFrame.Hello
            require(host.stcts) { "Update the host to STCTS 0.26.0 first" }
            val message = original.copy(id = java.util.UUID.randomUUID().toString(), recipientId = host.nodeId,
                sentAtMs = System.currentTimeMillis())
            val frame = MessageCodec.encodeSealed(message,identity,"STCTS recorded speech TEST",
                requireNotNull(host.publicKey),crypto,binarySpeech=v2,stcts=v2)
            val sentAt = android.os.SystemClock.elapsedRealtime()
            val messageBytes = wire.write(output,frame,host.compactWire,v2,frame); output.flush()
            var ackMs: Long? = null
            var completion: JSONObject? = null
            while (ackMs == null || completion == null) {
                val raw = JSONObject(SemanticTextCodec.decode(wire.read(input,v2)))
                when (raw.optString("type")) {
                    "ack" -> if (raw.optString("id") == message.id) ackMs = android.os.SystemClock.elapsedRealtime()-sentAt
                    "speech-done" -> if (raw.optString("id") == message.id) completion = raw
                    "probe" -> {
                        val reply = MessageCodec.encodeProbeReply(raw.getString("id"),raw.getLong("sentAt"))
                        wire.write(output,reply,host.compactWire,v2,reply); output.flush()
                    }
                }
            }
            return JSONObject().put("messageFrameBytes",messageBytes).put("txBytes",wire.tx.get()).put("rxBytes",wire.rx.get())
                .put("totalApplicationBytes",wire.tx.get()+wire.rx.get())
                .put("controlTxBytes",wire.controlTx.get()).put("controlRxBytes",wire.controlRx.get())
                .put("applicationRetransmittedTxBytes",wire.retransmittedTx.get())
                .put("ackRoundTripMs",ackMs).put("connectionToPlaybackMs",android.os.SystemClock.elapsedRealtime()-started)
                .put("receiverTtsStreamingMs",completion!!.getLong("ttsMs")).put("receiverAudioMs",completion!!.getLong("audioMs"))
                .put("cpuMs",android.os.Process.getElapsedCpuTime()-cpuStart).put("pssKb",android.os.Debug.getPss())
                .put("encodeNs",wire.encodeNanos.get()).put("decodeNs",wire.decodeNanos.get())
                .put("tcpIpAndWifiOverheadIncluded",false)
        }
    }
}
