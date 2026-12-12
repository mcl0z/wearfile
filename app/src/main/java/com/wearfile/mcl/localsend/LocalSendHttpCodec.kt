package com.wearfile.mcl.localsend

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder

internal object LocalSendHttpCodec {
    private const val MAX_LINE = 8192
    private const val MAX_HEADERS = 64

    class HttpError(val status: Int, message: String) : Exception(message)

    class Request(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val body: InputStream,
        val contentLength: Long,
        val chunked: Boolean
    )

    fun readRequest(input: InputStream): Request {
        val line = readLine(input) ?: throw IOException("empty request")
        val parts = line.split(' ')
        if (parts.size < 2) throw HttpError(400, "Bad request")
        val headers = HashMap<String, String>()
        while (true) {
            val h = readLine(input) ?: break
            if (h.isEmpty()) break
            val idx = h.indexOf(':')
            if (idx > 0) {
                headers[h.substring(0, idx).trim().lowercase()] = h.substring(idx + 1).trim()
            }
            if (headers.size > MAX_HEADERS) throw HttpError(431, "Too many headers")
        }
        val target = parts[1]
        val qIdx = target.indexOf('?')
        val path = if (qIdx >= 0) target.substring(0, qIdx) else target
        val query = HashMap<String, String>()
        if (qIdx >= 0) {
            target.substring(qIdx + 1).split('&').forEach { kv ->
                if (kv.isEmpty()) return@forEach
                val eq = kv.indexOf('=')
                val k = decode(if (eq >= 0) kv.substring(0, eq) else kv)
                query[k] = if (eq >= 0) decode(kv.substring(eq + 1)) else ""
            }
        }
        val chunked = headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true
        val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
        val bodyStream: InputStream = when {
            chunked -> ChunkedInputStream(input)
            contentLength >= 0L -> BoundedInputStream(input, contentLength)
            else -> BoundedInputStream(input, 0L)
        }
        return Request(parts[0].uppercase(), path, query, headers, bodyStream, contentLength, chunked)
    }

    fun readJsonBody(req: Request, maxBytes: Int = LocalSendProtocol.MAX_JSON_BYTES): JSONObject {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val r = req.body.read(buf)
            if (r < 0) break
            total += r
            if (total > maxBytes) throw HttpError(413, "Payload too large")
            out.write(buf, 0, r)
        }
        val text = out.toString(Charsets.UTF_8.name()).trim()
        if (text.isEmpty()) throw HttpError(400, "Empty JSON body")
        return try {
            JSONObject(text)
        } catch (_: Exception) {
            throw HttpError(400, "Invalid JSON")
        }
    }

    fun respondJson(out: OutputStream, status: Int, body: JSONObject) =
        respond(out, status, "application/json; charset=utf-8", body.toString().toByteArray(Charsets.UTF_8))

    fun respondEmpty(out: OutputStream, status: Int) {
        val head = StringBuilder("HTTP/1.1 $status ${reason(status)}\r\n")
            .append("Content-Length: 0\r\n")
            .append("Connection: close\r\n\r\n")
        out.write(head.toString().toByteArray(Charsets.US_ASCII))
        out.flush()
    }

    fun respond(out: OutputStream, status: Int, contentType: String, body: ByteArray) {
        val head = StringBuilder("HTTP/1.1 $status ${reason(status)}\r\n")
            .append("Content-Type: $contentType\r\n")
            .append("Content-Length: ${body.size}\r\n")
            .append("Connection: close\r\n\r\n")
        out.write(head.toString().toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    private fun decode(s: String): String =
        runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    internal fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > MAX_LINE) throw HttpError(431, "Line too long")
        }
    }

    private fun reason(status: Int): String = when (status) {
        200 -> "OK"
        204 -> "No Content"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        409 -> "Conflict"
        413 -> "Payload Too Large"
        422 -> "Unprocessable Entity"
        429 -> "Too Many Requests"
        431 -> "Request Header Fields Too Large"
        else -> "Internal Server Error"
    }

    private class BoundedInputStream(
        private val delegate: InputStream,
        private var remaining: Long
    ) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val b = delegate.read()
            if (b < 0) throw IOException("Unexpected EOF: $remaining bytes remaining")
            remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val n = delegate.read(b, off, toRead)
            if (n < 0) throw IOException("Unexpected EOF: $remaining bytes remaining")
            if (n > 0) remaining -= n
            return n
        }
    }

    private class ChunkedInputStream(private val delegate: InputStream) : InputStream() {
        private var chunkRemaining = 0
        private var eof = false

        override fun read(): Int {
            val one = ByteArray(1)
            val n = read(one, 0, 1)
            return if (n <= 0) -1 else (one[0].toInt() and 0xFF)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (eof || len == 0) return if (eof) -1 else 0
            if (chunkRemaining == 0) {
                if (!nextChunk()) return -1
            }
            val n = delegate.read(b, off, minOf(len, chunkRemaining))
            if (n < 0) throw IOException("Unexpected EOF in chunked body")
            chunkRemaining -= n
            if (chunkRemaining == 0) {
                readLine(delegate)
            }
            return n
        }

        private fun nextChunk(): Boolean {
            val sizeLine = readLine(delegate)?.substringBefore(';')?.trim()
                ?: throw IOException("Missing chunk size")
            val size = sizeLine.toIntOrNull(16)
                ?: throw HttpError(400, "Invalid chunk size")
            if (size < 0) throw HttpError(400, "Invalid chunk size")
            if (size == 0) {
                while (true) {
                    val trailer = readLine(delegate) ?: break
                    if (trailer.isEmpty()) break
                }
                eof = true
                return false
            }
            chunkRemaining = size
            return true
        }
    }
}
