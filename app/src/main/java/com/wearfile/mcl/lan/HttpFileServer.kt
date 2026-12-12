package com.wearfile.mcl.lan

import com.wearfile.mcl.filemgr.FileApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

class HttpFileServer(
    root: File,
    private val port: Int,
    private val pin: String,
    private val allowWrite: Boolean,
    private val indexHtml: () -> ByteArray,
    private val onTraffic: () -> Unit = {}
) {
    private val root: File = root.canonicalFile
    private val token: String = ByteArray(16).also { SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(it) }

    @Volatile private var server: ServerSocket? = null
    private val workerId = AtomicInteger()
    private val pool = Executors.newFixedThreadPool(MAX_WORKERS, ThreadFactory { r ->
        Thread(r, "wf-http-${workerId.incrementAndGet()}").apply { isDaemon = true }
    })
    private val fails = ConcurrentHashMap<String, Fail>()

    private class Fail(var count: Int = 0, var lockedUntil: Long = 0)

    fun start() {
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(port))
        server = s
        Thread({
            while (!s.isClosed) {
                val c = try { s.accept() } catch (_: IOException) { break }
                try {
                    pool.execute { handle(c) }
                } catch (_: Exception) {
                    runCatching { c.close() }
                }
            }
        }, "wf-http-accept").apply { isDaemon = true }.start()
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        pool.shutdownNow()
    }

    private class Request(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val body: InputStream,
        val contentLength: Long
    )

    private class HttpError(val status: Int, message: String) : Exception(message)

    private fun handle(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 30_000
            sock.tcpNoDelay = true
            val ip = sock.inetAddress?.hostAddress.orEmpty()
            val input = BufferedInputStream(sock.getInputStream(), 16 * 1024)
            val out = sock.getOutputStream()
            try {
                val req = readRequest(input)
                onTraffic()
                route(req, ip, out)
            } catch (e: HttpError) {
                runCatching { json(out, e.status, JSONObject().put("error", e.message ?: "error")) }
            } catch (_: IOException) {
            } catch (e: Exception) {
                runCatching { json(out, 500, JSONObject().put("error", e.message ?: "error")) }
            }
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > MAX_LINE) throw HttpError(431, "Header too large")
        }
    }

    private fun readRequest(input: InputStream): Request {
        val line = readLine(input) ?: throw IOException("empty")
        val parts = line.split(' ')
        if (parts.size < 2) throw HttpError(400, "Bad request")
        val headers = HashMap<String, String>()
        while (true) {
            val h = readLine(input) ?: break
            if (h.isEmpty()) break
            val i = h.indexOf(':')
            if (i > 0) headers[h.substring(0, i).trim().lowercase()] = h.substring(i + 1).trim()
            if (headers.size > 64) throw HttpError(431, "Too many headers")
        }
        val target = parts[1]
        val q = target.indexOf('?')
        val path = if (q >= 0) target.substring(0, q) else target
        val query = HashMap<String, String>()
        if (q >= 0) {
            target.substring(q + 1).split('&').forEach { kv ->
                if (kv.isEmpty()) return@forEach
                val e = kv.indexOf('=')
                val k = decode(if (e >= 0) kv.substring(0, e) else kv)
                query[k] = if (e >= 0) decode(kv.substring(e + 1)) else ""
            }
        }
        if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
            throw HttpError(411, "Chunked bodies are not supported")
        }
        val rawLen = headers["content-length"]
        val len = if (rawLen == null) {
            0L
        } else {
            val parsed = rawLen.trim().toLongOrNull()
            if (parsed == null || parsed < 0L) throw HttpError(400, "Invalid Content-Length")
            parsed
        }
        return Request(parts[0].uppercase(), path, query, headers, input, len)
    }

    private fun decode(s: String) = URLDecoder.decode(s, "UTF-8")

    private fun route(req: Request, ip: String, out: OutputStream) {
        if (req.method == "GET" && (req.path == "/" || req.path == "/index.html")) {
            val html = indexHtml()
            respond(out, 200, "text/html; charset=utf-8", html, mapOf("Cache-Control" to "no-store"))
            return
        }
        if (req.method == "POST" && req.path == "/login") return login(req, ip, out)

        if (!req.path.startsWith("/api/")) throw HttpError(404, "Not found")
        if (!authorized(req)) throw HttpError(401, "Login required")

        when (req.path) {
            "/api/ls" -> list(req, out)
            "/api/dl" -> download(req, out)
            "/api/up" -> upload(req, out)
            "/api/mkdir" -> mkdir(req, out)
            "/api/rename" -> rename(req, out)
            "/api/rm" -> remove(req, out)
            else -> throw HttpError(404, "Not found")
        }
    }

    private fun authorized(req: Request): Boolean {
        val cookie = req.headers["cookie"] ?: return false
        val v = cookie.split(';').map { it.trim() }.firstOrNull { it.startsWith("wf=") }?.substring(3)
            ?: return false
        return MessageDigest.isEqual(v.toByteArray(), token.toByteArray())
    }

    private fun login(req: Request, ip: String, out: OutputStream) {
        val f = fails.getOrPut(ip) { Fail() }
        val now = System.currentTimeMillis()
        synchronized(f) {
            if (f.lockedUntil > now) throw HttpError(429, "Too many attempts, try later")
        }
        if (req.contentLength > 64) throw HttpError(413, "Too large")
        val given = String(readBody(req, 64), Charsets.UTF_8).trim()
        if (MessageDigest.isEqual(given.toByteArray(), pin.toByteArray())) {
            synchronized(f) { f.count = 0 }
            respond(
                out, 200, "application/json", """{"ok":true,"write":$allowWrite}""".toByteArray(),
                mapOf("Set-Cookie" to "wf=$token; Path=/; HttpOnly; SameSite=Strict")
            )
        } else {
            synchronized(f) {
                f.count++
                if (f.count >= MAX_FAILS) { f.lockedUntil = now + LOCK_MS; f.count = 0 }
            }
            Thread.sleep(400)
            throw HttpError(403, "Wrong PIN")
        }
    }

    private fun readBody(req: Request, max: Int): ByteArray {
        val n = req.contentLength.toInt().coerceIn(0, max)
        val buf = ByteArray(n)
        var read = 0
        while (read < n) {
            val r = req.body.read(buf, read, n - read)
            if (r < 0) break
            read += r
        }
        return buf.copyOf(read)
    }

    private fun resolve(rel: String?): File {
        val f = File(root, (rel ?: "").trimStart('/')).canonicalFile
        if (f != root && !f.path.startsWith(root.path + File.separator)) throw HttpError(403, "Forbidden")
        return f
    }

    private fun relOf(f: File): String =
        if (f == root) "" else f.path.removePrefix(root.path).trimStart(File.separatorChar).replace(File.separatorChar, '/')

    private fun requireWrite() {
        if (!allowWrite) throw HttpError(403, "Read-only mode")
    }

    private fun list(req: Request, out: OutputStream) {
        val dir = resolve(req.query["p"])
        if (!dir.isDirectory) throw HttpError(404, "Not a folder")
        val items = JSONArray()
        (dir.listFiles() ?: throw HttpError(403, "Cannot read folder"))
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            .forEach {
                items.put(
                    JSONObject().put("n", it.name).put("d", it.isDirectory)
                        .put("s", if (it.isDirectory) 0L else it.length()).put("m", it.lastModified())
                )
            }
        json(out, 200, JSONObject().put("path", relOf(dir)).put("write", allowWrite).put("items", items))
    }

    private fun download(req: Request, out: OutputStream) {
        val f = resolve(req.query["p"])
        if (!f.isFile) throw HttpError(404, "Not a file")
        val total = f.length()
        var start = 0L
        var end = total - 1
        var partial = false
        req.headers["range"]?.let { r ->
            val m = Regex("bytes=(\\d*)-(\\d*)").matchEntire(r.trim())
            if (m != null && (m.groupValues[1].isNotEmpty() || m.groupValues[2].isNotEmpty())) {
                if (m.groupValues[1].isEmpty()) {
                    start = (total - m.groupValues[2].toLong()).coerceAtLeast(0)
                } else {
                    start = m.groupValues[1].toLong()
                    if (m.groupValues[2].isNotEmpty()) end = minOf(end, m.groupValues[2].toLong())
                }
                if (start > end || start >= total) throw HttpError(416, "Bad range")
                partial = true
            }
        }
        val len = end - start + 1
        val name = URLEncoder.encode(f.name, "UTF-8").replace("+", "%20")
        val head = StringBuilder()
            .append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            .append("Content-Type: application/octet-stream\r\n")
            .append("Content-Length: $len\r\n")
            .append("Accept-Ranges: bytes\r\n")
            .append("Content-Disposition: attachment; filename*=UTF-8''$name\r\n")
        if (partial) head.append("Content-Range: bytes $start-$end/$total\r\n")
        head.append("Connection: close\r\n\r\n")
        out.write(head.toString().toByteArray())
        RandomAccessFile(f, "r").use { raf ->
            raf.seek(start)
            val buf = ByteArray(64 * 1024)
            var left = len
            while (left > 0) {
                val r = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (r < 0) break
                out.write(buf, 0, r)
                left -= r
                onTraffic()
            }
        }
        out.flush()
    }

    private fun upload(req: Request, out: OutputStream) {
        requireWrite()
        val dir = resolve(req.query["p"])
        if (!dir.isDirectory) throw HttpError(404, "Not a folder")
        val name = safeName(req.query["n"])
        if (req.headers["content-length"] == null) throw HttpError(411, "Content-Length required")
        val suffix = java.util.UUID.randomUUID().toString().replace("-", "").take(8)
        val part = File(dir, ".$name.$suffix.wf-part")
        try {
            java.io.BufferedOutputStream(part.outputStream(), 256 * 1024).use { os ->
                val buf = ByteArray(64 * 1024)
                var left = req.contentLength
                var lastTick = 0L
                while (left > 0) {
                    val r = req.body.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (r < 0) throw IOException("Upload interrupted")
                    os.write(buf, 0, r)
                    left -= r
                    val now = System.currentTimeMillis()
                    if (now - lastTick >= 1000L) {
                        lastTick = now
                        onTraffic()
                    }
                }
            }
            val target = FileApi.uniqueTarget(dir, name)
            if (!part.renameTo(target)) throw IOException("Cannot save file")
            json(out, 200, JSONObject().put("ok", true).put("name", target.name))
        } finally {
            if (part.exists()) part.delete()
        }
    }

    private fun mkdir(req: Request, out: OutputStream) {
        requireWrite()
        val dir = resolve(req.query["p"])
        if (!dir.isDirectory) throw HttpError(404, "Not a folder")
        try {
            FileApi.createFolder(dir, safeName(req.query["n"]))
        } catch (e: IOException) {
            throw HttpError(409, e.message ?: "Cannot create folder")
        }
        json(out, 200, JSONObject().put("ok", true))
    }

    private fun rename(req: Request, out: OutputStream) {
        requireWrite()
        val f = resolve(req.query["p"])
        if (f == root || !f.exists()) throw HttpError(404, "Not found")
        try {
            FileApi.rename(f, safeName(req.query["n"]))
        } catch (e: IOException) {
            throw HttpError(409, e.message ?: "Cannot rename")
        }
        json(out, 200, JSONObject().put("ok", true))
    }

    private fun remove(req: Request, out: OutputStream) {
        requireWrite()
        val f = resolve(req.query["p"])
        if (f == root) throw HttpError(403, "Cannot delete the root")
        if (!f.exists()) throw HttpError(404, "Not found")
        if (!FileApi.deleteRecursively(f)) throw HttpError(500, "Delete failed")
        json(out, 200, JSONObject().put("ok", true))
    }

    private fun safeName(name: String?): String =
        try { FileApi.validateName(name ?: "") } catch (_: IOException) { throw HttpError(400, "Invalid name") }

    private fun json(out: OutputStream, status: Int, body: JSONObject) =
        respond(out, status, "application/json; charset=utf-8", body.toString().toByteArray())

    private fun respond(
        out: OutputStream, status: Int, type: String, body: ByteArray,
        extra: Map<String, String> = emptyMap()
    ) {
        val sb = StringBuilder("HTTP/1.1 $status ${reason(status)}\r\n")
            .append("Content-Type: $type\r\n")
            .append("Content-Length: ${body.size}\r\n")
            .append("X-Content-Type-Options: nosniff\r\n")
            .append("Connection: close\r\n")
        extra.forEach { (k, v) -> sb.append("$k: $v\r\n") }
        sb.append("\r\n")
        out.write(sb.toString().toByteArray())
        out.write(body)
        out.flush()
    }

    private fun reason(status: Int) = when (status) {
        200 -> "OK"; 206 -> "Partial Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"
        403 -> "Forbidden"; 404 -> "Not Found"; 409 -> "Conflict"; 411 -> "Length Required"
        413 -> "Payload Too Large"; 416 -> "Range Not Satisfiable"; 429 -> "Too Many Requests"
        431 -> "Request Header Fields Too Large"; else -> "Error"
    }

    companion object {
        private const val MAX_WORKERS = 8
        private const val MAX_LINE = 8192
        private const val MAX_FAILS = 8
        private const val LOCK_MS = 60_000L
    }
}
