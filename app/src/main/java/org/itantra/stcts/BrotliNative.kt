package org.itantra.stcts

object BrotliNative {
    val available: Boolean = runCatching { System.loadLibrary("itantra_stcts"); true }.getOrDefault(false)
    external fun compress(input: ByteArray): ByteArray
    external fun decompress(input: ByteArray, expectedSize: Int): ByteArray
}
