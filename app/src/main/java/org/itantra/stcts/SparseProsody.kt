package org.itantra.stcts

import java.io.*
import kotlin.math.*

/**
 * Independent Android adaptation of STCTS sparse pitch/energy delta coding.
 * Each utterance resets predictive state; signed two's-complement bit packing
 * preserves falling contours (unlike unsigned clipping in the supplied archive).
 */
data class Prosody(val durationMs: Int, val pitch: FloatArray, val energy: FloatArray,
    val profile: Int = 1) {
    init {
        require(durationMs in 1..120000 && pitch.isNotEmpty() && pitch.size <= 120 && pitch.size == energy.size)
        require(profile == 1)
        require(pitch.all { it.isFinite() } && energy.all { it.isFinite() })
    }
}

object SparseProsody {
    fun extract(samples: FloatArray, rate: Int): Prosody {
        require(rate in 8000..48000 && samples.isNotEmpty() && samples.size <= rate * 120)
        val count = ((samples.size + rate - 1) / rate).coerceAtLeast(1)
        val pitches = FloatArray(count)
        val energies = FloatArray(count)
        // One 40 ms representative voiced frame per one-second keyframe region.
        // Scan local windows to avoid choosing silence at an utterance boundary.
        for (k in 0 until count) {
            val begin = k * rate
            val end = min(samples.size, begin + rate)
            val frame = min(rate / 25, end - begin)
            var bestStart = begin
            var bestEnergy = 0.0
            var position = begin
            while (position + frame <= end) {
                var sum = 0.0
                for (j in position until position + frame) sum += samples[j].toDouble() * samples[j]
                if (sum > bestEnergy) { bestEnergy = sum; bestStart = position }
                position += max(1, frame)
            }
            energies[k] = sqrt(bestEnergy / frame.coerceAtLeast(1)).toFloat()
            if (energies[k] < 0.004f || frame < rate / 50) continue
            var bestCorrelation = 0.0
            var bestLag = 0
            for (lag in rate / 350..min(rate / 70, frame / 2)) {
                var xy = 0.0; var xx = 0.0; var yy = 0.0
                for (j in 0 until frame - lag) {
                    val x = samples[bestStart + j].toDouble()
                    val y = samples[bestStart + j + lag].toDouble()
                    xy += x*y; xx += x*x; yy += y*y
                }
                val correlation = xy / sqrt(xx*yy + 1e-12)
                if (correlation > bestCorrelation) { bestCorrelation = correlation; bestLag = lag }
            }
            if (bestCorrelation >= 0.55 && bestLag > 0) pitches[k] = ln(rate.toFloat()/bestLag)
        }
        val voiced = pitches.filter { it > 0 }
        val mean = if (voiced.isEmpty()) 0f else voiced.average().toFloat()
        val sigma = if (voiced.isEmpty()) 1f else sqrt(voiced.map { (it-mean).pow(2) }.average()).toFloat().coerceAtLeast(0.1f)
        val maxEnergy = energies.maxOrNull()?.coerceAtLeast(0.00001f) ?: 1f
        for (i in pitches.indices) {
            pitches[i] = if (pitches[i] > 0) ((pitches[i]-mean)/sigma).coerceIn(-3f,3f) else 0f
            energies[i] = (energies[i]/maxEnergy).coerceIn(0f,1f)
        }
        return Prosody((samples.size * 1000L / rate).toInt().coerceAtLeast(1), pitches, energies)
    }

    fun encode(value: Prosody): ByteArray {
        val output = ByteArrayOutputStream()
        val data = DataOutputStream(output)
        data.writeByte(1); data.writeInt(value.durationMs); data.writeByte(value.profile); data.writeByte(value.pitch.size)
        var bits = 0; var available = 0
        fun push(q: Int, width: Int) {
            bits = (bits shl width) or (q and ((1 shl width)-1)); available += width
            while (available >= 8) { available -= 8; data.writeByte(bits ushr available) }
        }
        var previousPitch = 0f; var previousEnergy = 0f
        for (i in value.pitch.indices) {
            fun quantize(delta: Float, width: Int, deadzone: Float): Int {
                if (abs(delta) < deadzone) return 0
                val step = 3f / (1 shl (width-1))
                return (sign(delta) * ceil(abs(delta)/step)).toInt()
                    .coerceIn(-(1 shl (width-1)), (1 shl (width-1))-1)
            }
            val p = quantize(value.pitch[i]-previousPitch, 6, 0.05f)
            val e = quantize(value.energy[i]-previousEnergy, 5, 0.02f)
            push(p,6); push(e,5)
            previousPitch += p * (3f/32); previousEnergy += e * (3f/16)
        }
        if (available > 0) data.writeByte(bits shl (8-available))
        return output.toByteArray()
    }

    fun decode(bytes: ByteArray): Prosody {
        val data = DataInputStream(ByteArrayInputStream(bytes))
        require(data.readUnsignedByte() == 1)
        val duration = data.readInt(); val profile = data.readUnsignedByte(); val count = data.readUnsignedByte()
        require(count in 1..120 && bytes.size == 7 + (count*11+7)/8)
        var bits = 0; var available = 0
        fun pull(width: Int): Int {
            while (available < width) { bits = (bits shl 8) or data.readUnsignedByte(); available += 8 }
            available -= width
            val raw = (bits ushr available) and ((1 shl width)-1)
            return if (raw and (1 shl (width-1)) != 0) raw - (1 shl width) else raw
        }
        var p = 0f; var e = 0f
        val pitch = FloatArray(count); val energy = FloatArray(count)
        repeat(count) { i ->
            p += pull(6)* (3f/32); e += pull(5)*(3f/16)
            pitch[i] = p.coerceIn(-3f,3f); energy[i] = e.coerceIn(0f,1f)
        }
        return Prosody(duration,pitch,energy,profile)
    }

    fun ssml(text: String, prosody: Prosody): String {
        // Time alignment is approximate (word position), not forced phoneme alignment.
        val words = Regex("\\S+\\s*").findAll(text).map { it.value }.toList()
        if (words.isEmpty()) return "<speak></speak>"
        fun escape(s: String) = s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;")
        fun interpolate(values: FloatArray, position: Float): Float {
            val point = position * (values.size-1)
            val left = point.toInt(); val right = min(left+1, values.lastIndex)
            return values[left] + (values[right]-values[left])*(point-left)
        }
        val rate = (words.size * 60000f / prosody.durationMs / 158 * 100).toInt().coerceIn(75,135)
        return buildString {
            append("<speak>")
            words.forEachIndexed { i, word ->
                val position = if (words.size <= 1) 0f else i.toFloat()/(words.size-1)
                val pitch = (50 + interpolate(prosody.pitch,position)*10).toInt().coerceIn(25,75)
                val volume = ((interpolate(prosody.energy,position)-0.5f)*6).toInt().coerceIn(-3,3)
                val db = if (volume >= 0) "+${volume}dB" else "${volume}dB"
                append("<prosody pitch=\"$pitch\" rate=\"$rate%\" volume=\"$db\">")
                append(escape(word)); append("</prosody>")
            }
            append("</speak>")
        }
    }
}

