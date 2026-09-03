package org.itantra.app.offline

import android.content.Context
import android.os.StatFs
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

data class OfflinePackProgress(
    val completedFiles: Int,
    val totalFiles: Int,
    val currentFile: String,
)

/**
 * Extracts the complete-demo APK's embedded neural assets to the app-specific files
 * directory required by ONNX Runtime. Each file is SHA-256 verified and atomically
 * activated, so an interrupted first launch cannot replace a valid installed pack.
 */
class EmbeddedOfflinePackInstaller(private val context: Context) {
    fun install(onProgress: (OfflinePackProgress) -> Unit) = synchronized(INSTALL_LOCK) {
        val manifest = readManifest()
        val root = requireNotNull(context.getExternalFilesDir(null)) {
            "Shared device storage is unavailable. Unlock the phone and try again."
        }.canonicalFile
        val marker = File(context.noBackupFilesDir, MARKER_FILE)

        if (marker.readTextOrNull() == manifest.version && manifest.files.all { entry ->
                val destination = safeDestination(root, entry.destination)
                destination.isFile && destination.length() == entry.size
            }
        ) {
            onProgress(OfflinePackProgress(manifest.files.size, manifest.files.size, "Offline packs ready"))
            return@synchronized
        }

        manifest.files.forEachIndexed { index, entry ->
            val destination = safeDestination(root, entry.destination)
            onProgress(OfflinePackProgress(index, manifest.files.size, destination.name))
            if (!isVerified(destination, entry)) {
                ensureSpace(root, entry.size)
                installVerifiedAsset(entry, destination)
            }
            onProgress(OfflinePackProgress(index + 1, manifest.files.size, destination.name))
        }

        val markerIncoming = File(marker.parentFile, "${marker.name}.incoming")
        markerIncoming.writeText(manifest.version, Charsets.UTF_8)
        replaceAtomically(markerIncoming, marker)
    }

    private fun readManifest(): EmbeddedManifest {
        val json = context.assets.open(MANIFEST_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        val root = JSONObject(json)
        val filesJson = root.getJSONArray("files")
        val files = buildList(filesJson.length()) {
            repeat(filesJson.length()) { index ->
                val item = filesJson.getJSONObject(index)
                add(
                    EmbeddedAsset(
                        asset = item.getString("asset"),
                        destination = item.getString("destination"),
                        size = item.getLong("size"),
                        sha256 = item.getString("sha256").lowercase(),
                    )
                )
            }
        }
        require(files.isNotEmpty()) { "The embedded offline-pack manifest is empty." }
        return EmbeddedManifest(root.getString("version"), files)
    }

    private fun safeDestination(root: File, relativePath: String): File {
        require(relativePath.isNotBlank() && !File(relativePath).isAbsolute) {
            "Invalid embedded model destination: $relativePath"
        }
        val destination = File(root, relativePath).canonicalFile
        require(destination.path.startsWith(root.path + File.separator)) {
            "Embedded model destination escapes app storage: $relativePath"
        }
        return destination
    }

    private fun isVerified(destination: File, entry: EmbeddedAsset): Boolean =
        destination.isFile &&
            destination.length() == entry.size &&
            sha256(destination) == entry.sha256

    private fun ensureSpace(root: File, fileSize: Long) {
        val required = fileSize + MINIMUM_FREE_SPACE_BYTES
        val available = StatFs(root.absolutePath).availableBytes
        require(available >= required) {
            "Not enough free storage to prepare the offline models. " +
                "Free at least ${required / MEBIBYTE + 1} MiB and retry."
        }
    }

    private fun installVerifiedAsset(entry: EmbeddedAsset, destination: File) {
        destination.parentFile?.mkdirs()
        val incoming = File(destination.parentFile, "${destination.name}.incoming")
        if (incoming.exists()) incoming.delete()
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            context.assets.open(entry.asset).use { input ->
                FileOutputStream(incoming).buffered(COPY_BUFFER_BYTES).use { output ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        written += count
                    }
                }
            }
            require(written == entry.size) {
                "Embedded model size mismatch for ${entry.destination}: expected ${entry.size}, copied $written."
            }
            val actualHash = digest.digest().toHex()
            require(actualHash == entry.sha256) {
                "Embedded model verification failed for ${entry.destination}."
            }
            replaceAtomically(incoming, destination)
        } finally {
            if (incoming.exists()) incoming.delete()
        }
    }

    private fun replaceAtomically(incoming: File, destination: File) {
        destination.parentFile?.mkdirs()
        runCatching {
            Files.move(
                incoming.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        }.getOrElse {
            Files.move(incoming.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).buffered(COPY_BUFFER_BYTES).use { input ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private fun File.readTextOrNull(): String? = runCatching {
        if (isFile) readText(Charsets.UTF_8).trim() else null
    }.getOrNull()

    private data class EmbeddedManifest(val version: String, val files: List<EmbeddedAsset>)
    private data class EmbeddedAsset(
        val asset: String,
        val destination: String,
        val size: Long,
        val sha256: String,
    )

    private companion object {
        const val MANIFEST_ASSET = "embedded-offline-packs.json"
        const val MARKER_FILE = "embedded-offline-packs.version"
        const val COPY_BUFFER_BYTES = 1024 * 1024
        const val MEBIBYTE = 1024L * 1024L
        const val MINIMUM_FREE_SPACE_BYTES = 128L * MEBIBYTE
        val INSTALL_LOCK = Any()
    }
}
