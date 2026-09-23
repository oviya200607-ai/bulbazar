package org.itantra.stcts

import org.json.JSONObject
import org.itantra.wire.CompactWire
import org.itantra.wire.SemanticTextCodec
import java.io.*
import java.util.Base64

/** Content + sparse prosody + local voice profile, before AES-GCM. English first. */
object StctsSpeechCodec {
    const val CAPABILITY = "itantra-stcts-en-1"
    const val ENTITY = "stctsProsody"
    private val magic = byteArrayOf(0, 73, 83, 1)
    fun isPacket(bytes: ByteArray) = bytes.size >= 4 && bytes.copyOfRange(0, 4).contentEquals(magic)
    fun encode(plain: String): ByteArray? {
        val started = System.nanoTime()
        if (!BrotliNative.available) return null
        if (org.itantra.wire.SnetraPacketCodec.isSnetraPacket(plain)) return null
        val decoded = runCatching { SemanticTextCodec.decode(plain) }.getOrNull() ?: return null
        val json = runCatching { JSONObject(decoded) }.getOrNull() ?: return null
        if (json.optString("src") != "en" || json.optString("dst") != "en") return null
        val entities = json.optJSONObject("semantic")?.optJSONObject("entities") ?: return null
        val encodedFeatures = entities.optString(ENTITY).takeIf { it.isNotEmpty() } ?: return null
        val prosody = Base64.getDecoder().decode(encodedFeatures)
        val features = SparseProsody.decode(prosody)
        val text = json.getString("text").toByteArray(Charsets.UTF_8)
        require(text.size in 1..65534 && prosody.size <= 255)
        val compressed = BrotliNative.compress(text)
        val useBrotli = compressed.size < text.size
        val content = if (useBrotli) compressed else text
        json.remove("text"); entities.remove(ENTITY)
        val metadata = CompactWire.encode(json.toString())
        val bytes = ByteArrayOutputStream().also { buffer ->
            DataOutputStream(buffer).apply {
                write(magic); writeByte(if (useBrotli) 1 else 0)
                writeShort(text.size); writeShort(content.size); writeByte(prosody.size); writeShort(metadata.size)
                write(content); write(prosody); write(metadata)
            }
        }.toByteArray()
        require(bytes.size <= 65534)
        android.util.Log.i("ITantraSTCTS", "encoded contentBytes=${content.size} prosodyBytes=${prosody.size} metadataBytes=${metadata.size} headerBytes=12 totalPlainBytes=${bytes.size} audioMs=${features.durationMs} encodeNs=${System.nanoTime()-started}")
        return bytes
    }
    fun decode(bytes: ByteArray): String {
        val started = System.nanoTime()
        require(isPacket(bytes) && bytes.size <= 65534)
        val data = DataInputStream(ByteArrayInputStream(bytes))
        data.skipBytes(4)
        val mode = data.readUnsignedByte(); require(mode in 0..1)
        val original = data.readUnsignedShort()
        val contentSize = data.readUnsignedShort()
        val prosodySize = data.readUnsignedByte()
        val metadataSize = data.readUnsignedShort()
        require(original > 0 && contentSize + prosodySize + metadataSize == data.available())
        val content = ByteArray(contentSize).also(data::readFully)
        val prosody = ByteArray(prosodySize).also(data::readFully)
        val metadata = ByteArray(metadataSize).also(data::readFully)
        SparseProsody.decode(prosody)
        val text = if (mode == 1) BrotliNative.decompress(content, original) else content.also { require(it.size == original) }
        val json = JSONObject(CompactWire.decode(metadata))
        require(json.optString("src") == "en" && json.optString("dst") == "en")
        json.put("text", text.toString(Charsets.UTF_8))
        val semantic = json.optJSONObject("semantic") ?: error("Missing STCTS metadata")
        val entities = semantic.optJSONObject("entities") ?: JSONObject().also { semantic.put("entities",it) }
        entities.put(ENTITY, Base64.getEncoder().encodeToString(prosody))
        android.util.Log.i("ITantraSTCTS", "decoded payloadBytes=${bytes.size} decodeNs=${System.nanoTime()-started}")
        return json.toString()
    }
}
