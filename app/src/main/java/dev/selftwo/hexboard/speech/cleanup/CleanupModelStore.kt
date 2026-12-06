package dev.selftwo.hexboard.speech.cleanup

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.net.ssl.HttpsURLConnection

/**
 * Downloads, verifies (exact size + SHA-256), and unpacks Hex's local neural cleanup tagger
 * (`HexCleanupTagger-3-onnx.zip`, 27 MB) into `noBackupFilesDir/cleanup-v3/`.
 */
internal object CleanupModelStore {
    const val TAG = "model-cleanup-tagger-3"
    const val URL_STR = "https://github.com/anomalyco/hex/releases/download/model-cleanup-tagger-3/HexCleanupTagger-3-onnx.zip"
    const val ZIP_BYTES = 26_975_342L
    const val ZIP_SHA256 = "e8e468e3e36b45a0c62f6aab136a49ecb0de451e43690f02bffe5303140c42ce"
    const val MEGABYTES = 27
    private const val FOLDER_NAME = "cleanup-v3"
    private const val PIN_FILE = ".pin"

    sealed interface State {
        data object Available : State
        data object Ready : State
        data class Loading(val percent: Int) : State
        data class Retry(val reason: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Available)
    val state = _state.asStateFlow()

    @Volatile private var running = false

    fun folder(context: Context): File = File(context.noBackupFilesDir, FOLDER_NAME)

    fun verifiedFolder(context: Context): File? {
        val dir = folder(context)
        val pin = File(dir, PIN_FILE)
        if (!OnnxCleanupTagger.isPresent(dir) || !pin.isFile) return null
        val ok = runCatching { pin.readText().trim() == ZIP_SHA256 }.getOrDefault(false)
        return if (ok) dir else null
    }

    @Synchronized fun refresh(context: Context) {
        if (verifiedFolder(context) != null) {
            _state.value = State.Ready
        } else if (!running && _state.value == State.Ready) {
            _state.value = State.Available
        }
    }

    @Synchronized fun delete(context: Context) {
        OnnxCleanupTagger.release()
        folder(context).deleteRecursively()
        File(context.noBackupFilesDir, "cleanup-v3.zip.part").delete()
        if (!running) _state.value = State.Available
    }

    @Synchronized fun download(context: Context) {
        val app = context.applicationContext
        if (verifiedFolder(app) != null) {
            _state.value = State.Ready
            return
        }
        if (running) return
        running = true
        _state.value = State.Loading(0)
        Thread({
            val result = try {
                install(app)
                State.Ready
            } catch (e: IOException) {
                State.Retry("Connection failed")
            } catch (e: Exception) {
                State.Retry(e.message ?: "Download failed")
            } finally {
                running = false
            }
            _state.value = result
        }, "Hexboard cleanup model").start()
    }

    private fun install(app: Context) {
        val base = app.noBackupFilesDir
        if (base.usableSpace < ZIP_BYTES + 48_000_000L) throw IOException("Not enough storage")
        val part = File(base, "cleanup-v3.zip.part")
        part.delete()
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val conn = openHttps(URL_STR)
        try {
            conn.inputStream.use { input ->
                FileOutputStream(part).use { output ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n == -1) break
                        total += n
                        if (total > ZIP_BYTES) throw IllegalStateException("Archive exceeds expected size")
                        digest.update(buf, 0, n)
                        output.write(buf, 0, n)
                        _state.value = State.Loading(((total * 100L) / ZIP_BYTES).toInt().coerceIn(0, 99))
                    }
                    output.fd.sync()
                }
            }
        } finally {
            conn.disconnect()
        }
        if (total != ZIP_BYTES) throw IOException("Incomplete download")
        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
        if (actualSha != ZIP_SHA256) {
            part.delete()
            throw IllegalStateException("Checksum mismatch")
        }

        val staging = File(base, "cleanup-v3.staging")
        staging.deleteRecursively()
        staging.mkdirs()
        try {
            ZipInputStream(part.inputStream().buffered()).use { zip ->
                var entries = 0
                val allowed = setOf(OnnxCleanupTagger.MODEL_FILE, OnnxCleanupTagger.TOKENIZER_FILE, OnnxCleanupTagger.RUNTIME_FILE)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries++
                    if (entries > 64) throw IllegalStateException("Too many archive entries")
                    if (entry.isDirectory) continue
                    val name = entry.name.substringAfterLast('/')
                    if (entry.name.contains("..") || name !in allowed) continue
                    val out = File(staging, name)
                    if (!out.canonicalPath.startsWith(staging.canonicalPath + File.separator)) {
                        throw SecurityException("Zip path traversal")
                    }
                    FileOutputStream(out).use { dst -> zip.copyTo(dst) }
                }
            }
            if (!OnnxCleanupTagger.isPresent(staging)) throw IllegalStateException("Missing files in cleanup archive")
            File(staging, PIN_FILE).writeText(ZIP_SHA256)
            val target = folder(app)
            target.deleteRecursively()
            Files.move(staging.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            part.delete()
            staging.deleteRecursively()
        }
    }

    private fun openHttps(startUrl: String): HttpsURLConnection {
        var target = URL(startUrl)
        repeat(8) {
            val host = target.host.lowercase(Locale.ROOT)
            val allowedHost = host == "github.com" ||
                host.endsWith(".github.com") ||
                host.endsWith(".githubusercontent.com")
            if (target.protocol != "https" || !allowedHost) {
                throw IllegalStateException("Unexpected host: $host")
            }
            val conn = target.openConnection() as HttpsURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15_000
                conn.readTimeout = 45_000
                conn.setRequestProperty("User-Agent", "HexboardModelDownloader/1")
                conn.setRequestProperty("Accept-Encoding", "identity")
                when (conn.responseCode) {
                    200 -> return conn
                    301, 302, 303, 307, 308 -> {
                        val next = conn.getHeaderField("Location") ?: throw IOException("Missing redirect")
                        conn.disconnect()
                        target = URL(target, next)
                    }
                    else -> throw IOException("HTTP ${conn.responseCode}")
                }
            } catch (e: Exception) {
                conn.disconnect()
                throw e
            }
        }
        throw IOException("Too many redirects")
    }
}
