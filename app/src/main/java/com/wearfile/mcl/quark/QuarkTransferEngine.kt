package com.wearfile.mcl.quark

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.util.concurrent.TimeUnit

internal class QuarkTransferEngine(client: OkHttpClient) {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(0, TimeUnit.SECONDS).build()

    suspend fun save(file: QuarkFile, initialUrl: String, cookies: QuarkCookies, directory: File,
        availableBytes: () -> Long, activeCall: (Call?) -> Unit, progress: (Float) -> Unit): File {
        val name = QuarkProtocol.safeName(file.name)
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Storage unavailable")
        if (file.size > availableBytes() - 1024 * 1024) throw IOException("Not enough space")
        currentCoroutineContext().ensureActive()
        val temporary = File.createTempFile(".quark-", ".wf-part", directory)
        var call: Call? = null
        try {
            var url = QuarkProtocol.trustedDownload(initialUrl)
            var response: Response? = null
            for (hop in 0..5) {
                currentCoroutineContext().ensureActive()
                val request = Request.Builder().url(url).header("User-Agent", QuarkProtocol.UA)
                    .header("Referer", QuarkProtocol.REFERER).header("Accept-Encoding", "identity")
                val header = cookies.header(url.toHttpUrl())
                if (header.isNotEmpty()) request.header("Cookie", header)
                call = http.newCall(request.build())
                activeCall(call)
                currentCoroutineContext().ensureActive()
                val candidate = call.execute()
                if (candidate.code in listOf(301, 302, 303, 307, 308)) {
                    candidate.use {
                        val next = it.header("Location") ?: throw IOException("Missing redirect")
                        url = QuarkProtocol.trustedDownload(url.toHttpUrl().resolve(next)?.toString() ?: throw IOException("Invalid redirect"))
                    }
                } else { response = candidate; break }
            }
            val bodyResponse = response ?: throw IOException("Too many redirects")
            bodyResponse.use { result ->
                if (result.code != 200) throw IOException("Download rejected")
                val body = result.body ?: throw IOException("Empty download")
                val total = body.contentLength()
                if (total > 0 && total > availableBytes() - 1024 * 1024) throw IOException("Not enough space")
                var done = 0L
                var lastUpdate = 0L
                body.byteStream().use { input -> temporary.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count == -1) break
                        output.write(buffer, 0, count); done += count
                        if (System.currentTimeMillis() - lastUpdate >= 700) {
                            progress(if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f)
                            lastUpdate = System.currentTimeMillis()
                        }
                    }
                    output.fd.sync()
                } }
                if (total >= 0 && done != total || file.size > 0 && done != file.size) throw IOException("Incomplete download")
            }
            var index = 0
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            while (true) {
                currentCoroutineContext().ensureActive()
                val target = File(directory, if (index == 0) name else name.substring(0, dot) + " ($index)" + name.substring(dot))
                try { Files.move(temporary.toPath(), target.toPath()); return target }
                catch (_: FileAlreadyExistsException) { index++ }
            }
        } finally {
            call?.cancel(); activeCall(null)
            if (temporary.exists()) temporary.delete()
        }
    }
}
