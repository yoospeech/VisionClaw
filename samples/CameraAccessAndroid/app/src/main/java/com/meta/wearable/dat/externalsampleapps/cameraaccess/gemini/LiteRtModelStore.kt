package com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal object LiteRtModelStore {
    private const val MODEL_FILE = "local-model.litertlm"
    private const val SIZE = 2_588_147_712L
    private const val SHA256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"
    private const val URL =
        "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/" +
            "2e12bfd869b2962984f97a1f2a26807316d534cc/gemma-4-E2B-it.litertlm"
    private const val TTS_FILE = "qwen3_tts_int8_v2.litertlm"
    private const val TTS_SIZE = 2_444_070_912L
    private const val TTS_HASH = "467b160502ad945e7abe2b4ce012c393b143d0ee5bdc20f115d80b95e39ebca7"
    private const val TTS_URL =
        "https://huggingface.co/litert-community/Qwen3-TTS-12Hz-0.6B-Base/resolve/" +
            "3993383816e7108c6c57cf9329e6446e55fd3bde/$TTS_FILE"

    private val access = Mutex()
    private val client = OkHttpClient.Builder()
        .readTimeout(30, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()

    fun modelFile(context: Context): File = File(context.filesDir, MODEL_FILE)
    fun ttsModelFile(context: Context): File = File(context.filesDir, TTS_FILE)
    fun isTtsInstalled(context: Context): Boolean = ttsModelFile(context).length() == TTS_SIZE

    suspend fun ensureTtsModel(context: Context, onProgress: (Int) -> Unit): File =
        ensureDownload(ttsModelFile(context), TTS_SIZE, TTS_HASH, TTS_URL, "Qwen3-TTS", onProgress)

    suspend fun ensureModel(context: Context, onProgress: (Int) -> Unit): File =
        ensureDownload(modelFile(context), SIZE, SHA256, URL, "Gemma", onProgress)

    private suspend fun ensureDownload(
        target: File,
        size: Long,
        hash: String,
        url: String,
        label: String,
        onProgress: (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        access.withLock {
            if (target.isFile && if (target.name == TTS_FILE) target.length() == size else target.length() > 0) {
                return@withLock target
            }
            val directory = checkNotNull(target.parentFile)
            directory.listFiles { file ->
                file.isFile && file.name.startsWith("litert-model-") && file.name.endsWith(".download")
            }?.forEach { it.delete() }
            if (directory.usableSpace < size) {
                throw IOException("Free more space to download the $label model.")
            }
            val temporary = File.createTempFile("litert-model-", ".download", directory)
            try {
                onProgress(0)
                download(temporary, size, hash, url, onProgress)
                currentCoroutineContext().ensureActive()
                if (!temporary.renameTo(target)) throw IOException("Could not install the downloaded model.")
                target
            } finally {
                temporary.delete()
            }
        }
    }

    suspend fun importModel(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        access.withLock {
            val temporary = File.createTempFile("litert-model-", ".import", context.filesDir)
            try {
                val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Could not open the selected model.")
                input.use { source ->
                    temporary.outputStream().use { target ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = source.read(buffer)
                            if (count < 0) break
                            target.write(buffer, 0, count)
                        }
                    }
                }
                if (temporary.length() == 0L || !temporary.renameTo(modelFile(context))) {
                    throw IOException("Could not save the selected model.")
                }
            } finally {
                temporary.delete()
            }
        }
    }

    private suspend fun download(temporary: File, size: Long, sha256: String, url: String, onProgress: (Int) -> Unit): Unit =
        suspendCancellableCoroutine { continuation ->
            val request = Request.Builder().url(url).header("Accept-Encoding", "identity").build()
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching {
                        response.use {
                            if (!it.isSuccessful) throw IOException("Model download failed (HTTP ${it.code}).")
                            val body = it.body ?: throw IOException("The model download was empty.")
                            if (body.contentLength() >= 0 && body.contentLength() != size) {
                                throw IOException("The server returned an unexpected model size.")
                            }
                            val hash = MessageDigest.getInstance("SHA-256")
                            var total = 0L
                            var progress = 0
                            body.byteStream().use { source ->
                                temporary.outputStream().buffered().use { target ->
                                    val buffer = ByteArray(256 * 1024)
                                    while (continuation.isActive) {
                                        val count = source.read(buffer)
                                        if (count < 0) break
                                        total += count
                                        if (total > size) throw IOException("The server returned an unexpected model size.")
                                        target.write(buffer, 0, count)
                                        hash.update(buffer, 0, count)
                                        val nextProgress = (total * 100 / size).toInt().coerceAtMost(99)
                                        if (nextProgress != progress && continuation.isActive) {
                                            progress = nextProgress
                                            onProgress(progress)
                                        }
                                    }
                                }
                            }
                            if (total != size || !hash.digest().contentEquals(sha256.chunked(2).map { part -> part.toInt(16).toByte() }.toByteArray())) {
                                throw IOException("The model download could not be verified. Try again.")
                            }
                        }
                    })
                }
            })
        }
}
