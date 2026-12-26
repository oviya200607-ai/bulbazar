package org.itantra.app.transport

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.CRC32
import kotlin.math.max

data class ImageChunkPacket(
    val transferId: String,
    val chunkIndex: Int,
    val totalChunks: Int,
    val imageSize: Long,
    val checksum: Long,
    val senderId: String,
    val recipientId: String?,
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as ImageChunkPacket
        return transferId == other.transferId && chunkIndex == other.chunkIndex
    }

    override fun hashCode(): Int = 31 * transferId.hashCode() + chunkIndex
}

data class ImageAckPacket(
    val transferId: String,
    val chunkIndex: Int,
    val senderId: String,
    val recipientId: String?,
)

sealed interface AssemblyStatus {
    data class InProgress(val transferId: String, val receivedCount: Int, val totalChunks: Int, val percent: Int) : AssemblyStatus
    data class Complete(val transferId: String, val imageBytes: ByteArray, val senderId: String) : AssemblyStatus
    data class Failed(val transferId: String, val reason: String) : AssemblyStatus
}

object RescueImageCodec {
    const val CHUNK_SIZE = 1024

    /**
     * Resizes and compresses image from file without high RAM usage.
     * Strips EXIF metadata by re-encoding, scales to max 640px dimension,
     * compresses to JPEG at 70% quality, and computes CRC32 checksum.
     */
    fun compressAndOptimize(file: File, maxDimension: Int = 640, quality: Int = 70): Pair<ByteArray, Long> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)

        var sampleSize = 1
        val origMax = max(options.outWidth, options.outHeight)
        while (origMax / (sampleSize * 2) >= maxDimension) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565 // Low memory footprint
        }
        val sampledBitmap = BitmapFactory.decodeFile(file.absolutePath, decodeOptions)
            ?: error("Could not decode image at ${file.absolutePath}")

        // Handle EXIF orientation rotation
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val rotationMatrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> rotationMatrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> rotationMatrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> rotationMatrix.postRotate(270f)
        }

        // Scale to target dimension
        val currentMax = max(sampledBitmap.width, sampledBitmap.height)
        if (currentMax > maxDimension) {
            val scale = maxDimension.toFloat() / currentMax
            rotationMatrix.postScale(scale, scale)
        }

        val finalBitmap = if (!rotationMatrix.isIdentity) {
            Bitmap.createBitmap(sampledBitmap, 0, 0, sampledBitmap.width, sampledBitmap.height, rotationMatrix, true).also {
                if (it !== sampledBitmap) sampledBitmap.recycle()
            }
        } else {
            sampledBitmap
        }

        val stream = ByteArrayOutputStream()
        finalBitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
        finalBitmap.recycle()

        val compressedBytes = stream.toByteArray()
        val crc = CRC32()
        crc.update(compressedBytes)
        return compressedBytes to crc.value
    }

    /**
     * Splits compressed image into manageable chunks for offline transport.
     */
    fun createChunks(
        transferId: String,
        imageBytes: ByteArray,
        senderId: String,
        recipientId: String?,
        checksum: Long,
        chunkSize: Int = CHUNK_SIZE,
    ): List<ImageChunkPacket> {
        val totalChunks = ((imageBytes.size + chunkSize - 1) / chunkSize).coerceAtLeast(1)
        val chunks = mutableListOf<ImageChunkPacket>()

        for (i in 0 until totalChunks) {
            val start = i * chunkSize
            val end = (start + chunkSize).coerceAtMost(imageBytes.size)
            val chunkPayload = imageBytes.copyOfRange(start, end)
            chunks.add(
                ImageChunkPacket(
                    transferId = transferId,
                    chunkIndex = i,
                    totalChunks = totalChunks,
                    imageSize = imageBytes.size.toLong(),
                    checksum = checksum,
                    senderId = senderId,
                    recipientId = recipientId,
                    payload = chunkPayload,
                )
            )
        }
        return chunks
    }

    fun encodeChunkToWire(chunk: ImageChunkPacket): String = JSONObject().apply {
        put("v", 3)
        put("type", "image-chunk")
        put("id", chunk.transferId)
        put("idx", chunk.chunkIndex)
        put("total", chunk.totalChunks)
        put("size", chunk.imageSize)
        put("crc", chunk.checksum)
        put("from", chunk.senderId)
        chunk.recipientId?.let { put("to", it) }
        put("payload", Base64.encodeToString(chunk.payload, Base64.NO_WRAP))
    }.toString()

    fun decodeChunkFromWire(json: JSONObject): ImageChunkPacket = ImageChunkPacket(
        transferId = json.getString("id"),
        chunkIndex = json.getInt("idx"),
        totalChunks = json.getInt("total"),
        imageSize = json.getLong("size"),
        checksum = json.getLong("crc"),
        senderId = json.getString("from"),
        recipientId = json.optString("to").takeIf { it.isNotBlank() },
        payload = Base64.decode(json.getString("payload"), Base64.DEFAULT),
    )

    fun encodeAckToWire(ack: ImageAckPacket): String = JSONObject().apply {
        put("v", 3)
        put("type", "image-ack")
        put("id", ack.transferId)
        put("idx", ack.chunkIndex)
        put("from", ack.senderId)
        ack.recipientId?.let { put("to", it) }
    }.toString()

    fun decodeAckFromWire(json: JSONObject): ImageAckPacket = ImageAckPacket(
        transferId = json.getString("id"),
        chunkIndex = json.getInt("idx"),
        senderId = json.getString("from"),
        recipientId = json.optString("to").takeIf { it.isNotBlank() },
    )
}

/**
 * Thread-safe receiver assembler that accumulates chunks, validates CRC32 integrity,
 * and yields the finalized image byte array.
 */
class ImageAssembler {
    private class Session(
        val transferId: String,
        val totalChunks: Int,
        val imageSize: Long,
        val checksum: Long,
        val senderId: String,
    ) {
        val chunks = ConcurrentHashMap<Int, ByteArray>()
    }

    private val sessions = ConcurrentHashMap<String, Session>()
    private val completedTransfers = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    fun processChunk(chunk: ImageChunkPacket): AssemblyStatus {
        if (completedTransfers.contains(chunk.transferId)) {
            return AssemblyStatus.InProgress(chunk.transferId, chunk.totalChunks, chunk.totalChunks, 100)
        }

        val session = sessions.computeIfAbsent(chunk.transferId) {
            Session(
                transferId = chunk.transferId,
                totalChunks = chunk.totalChunks,
                imageSize = chunk.imageSize,
                checksum = chunk.checksum,
                senderId = chunk.senderId,
            )
        }

        session.chunks[chunk.chunkIndex] = chunk.payload
        val hasAllChunks = (0 until session.totalChunks).all { session.chunks.containsKey(it) }

        if (!hasAllChunks) {
            val receivedCount = session.chunks.size
            val percent = (receivedCount * 100) / session.totalChunks
            return AssemblyStatus.InProgress(chunk.transferId, receivedCount, session.totalChunks, percent)
        }

        // All chunks received; reassemble in sequence
        val output = ByteArrayOutputStream(session.imageSize.toInt())
        for (i in 0 until session.totalChunks) {
            val part = session.chunks[i]
            if (part == null) {
                return AssemblyStatus.Failed(chunk.transferId, "Missing chunk $i")
            }
            output.write(part)
        }

        val reassembledBytes = output.toByteArray()
        val crc = CRC32()
        crc.update(reassembledBytes)

        sessions.remove(chunk.transferId)

        return if (crc.value == session.checksum) {
            completedTransfers.add(chunk.transferId)
            AssemblyStatus.Complete(chunk.transferId, reassembledBytes, session.senderId)
        } else {
            AssemblyStatus.Failed(chunk.transferId, "Checksum verification failed: expected ${session.checksum} but computed ${crc.value}")
        }
    }

    fun clear(transferId: String) {
        sessions.remove(transferId)
    }
}
