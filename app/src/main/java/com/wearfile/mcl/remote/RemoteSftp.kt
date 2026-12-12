package com.wearfile.mcl.remote

import android.content.Context
import com.wearfile.mcl.filemgr.FileApi
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.StreamCopier
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.RemoteResourceInfo
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.xfer.TransferListener
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Security
import java.util.concurrent.TimeUnit

data class RemoteFile(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val permissions: String = ""
)

class HostKeyMismatchException(host: String, port: Int) : IOException("Host key changed: $host:$port")

class RemoteSftp(private val context: Context) {
    private var ssh: SSHClient? = null
    private var sftp: SFTPClient? = null

    val isConnected: Boolean get() = ssh?.isConnected == true && sftp != null

    companion object {
        init {
            Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
            Security.addProvider(BouncyCastleProvider())
        }

        fun fingerprint(key: PublicKey): String =
            "SHA256:" + android.util.Base64.encodeToString(
                MessageDigest.getInstance("SHA-256").digest(key.encoded),
                android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
            )

        fun shQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"
    }

    fun connect(host: RemoteHost): Result<String> {
        disconnect()
        var client: SSHClient? = null
        return try {
            val c = SSHClient()
            client = c
            c.connectTimeout = 10_000
            c.timeout = 30_000
            c.addHostKeyVerifier(object : HostKeyVerifier {
                override fun verify(hostname: String, p: Int, key: PublicKey): Boolean {
                    val fp = fingerprint(key)
                    val known = HostStore.knownFingerprint(context, host.host, host.port)
                    if (known == null) {
                        HostStore.rememberHostKey(context, host.host, host.port, fp)
                        return true
                    }
                    if (known == fp) return true
                    throw HostKeyMismatchException(host.host, host.port)
                }
                override fun findExistingAlgorithms(hostname: String, port: Int): MutableList<String> = mutableListOf()
            })
            c.connect(host.host, host.port)
            try { c.connection.keepAlive.keepAliveInterval = 15 } catch (_: Exception) {}
            if (host.useKey) {
                if (host.secret.isBlank()) throw IllegalStateException("Private key is empty")
                val tmp = File.createTempFile("wf_key_", ".tmp", context.cacheDir)
                try {
                    tmp.writeText(host.secret)
                    val provider = if (host.passphrase.isBlank()) c.loadKeys(tmp.absolutePath)
                    else c.loadKeys(tmp.absolutePath, host.passphrase)
                    c.authPublickey(host.username, provider)
                } finally {
                    tmp.delete()
                }
            } else {
                c.authPassword(host.username, host.secret)
            }
            val s = c.newSFTPClient()
            ssh = c
            sftp = s
            Result.success(s.canonicalize("."))
        } catch (e: Exception) {
            if (ssh !== client) runCatching { client?.disconnect() }
            disconnect()
            Result.failure(e)
        }
    }

    private inline fun <T> op(block: (SFTPClient) -> T): Result<T> {
        val s = sftp ?: return Result.failure(IOException("Not connected"))
        return try { Result.success(block(s)) } catch (e: Exception) { Result.failure(e) }
    }

    fun listFiles(remotePath: String): Result<List<RemoteFile>> = op { s ->
        s.ls(remotePath)
            .filter { it.name != "." && it.name != ".." }
            .map { e ->
                val full = join(remotePath, e.name)
                RemoteFile(
                    name = e.name, path = full, isDirectory = isDir(s, e, full),
                    size = e.attributes.size, lastModified = e.attributes.mtime * 1000L,
                    permissions = formatPermissions(e)
                )
            }
    }

    private fun isDir(s: SFTPClient, e: RemoteResourceInfo, full: String): Boolean {
        if (e.attributes.type != FileMode.Type.SYMLINK) return e.isDirectory
        return try { s.stat(full).type == FileMode.Type.DIRECTORY } catch (_: Exception) { false }
    }

    fun stat(remotePath: String): Result<RemoteFile> = op { s ->
        val a = s.stat(remotePath)
        RemoteFile(remotePath.substringAfterLast('/'), remotePath, a.type == FileMode.Type.DIRECTORY, a.size, a.mtime * 1000L)
    }

    private fun listener(onProgress: ((Long, Long) -> Unit)?) = object : TransferListener {
        override fun directory(name: String): TransferListener = this
        override fun file(name: String, size: Long): StreamCopier.Listener =
            StreamCopier.Listener { done -> onProgress?.invoke(done, size) }
    }

    fun downloadFile(remotePath: String, localDir: File, onProgress: ((Long, Long) -> Unit)? = null): Result<File> = op { s ->
        val rootCanonical = localDir.apply { mkdirs() }.canonicalFile
        val name = FileApi.validateName(remotePath.substringAfterLast('/'))
        val part = File(rootCanonical, ".$name.${java.util.UUID.randomUUID().toString().take(8)}.wf-part")
        try {
            s.fileTransfer.transferListener = listener(onProgress)
            s.get(remotePath, part.absolutePath)
            val target = FileApi.uniqueTarget(rootCanonical, name).canonicalFile
            if (!target.path.startsWith(rootCanonical.path + File.separator)) {
                throw IOException("Blocked path traversal: $name")
            }
            if (!part.renameTo(target)) throw IOException("Cannot save file")
            target
        } finally {
            if (part.exists()) part.delete()
        }
    }

    fun downloadDirectory(
        remoteDir: String, localDir: File,
        onProgress: ((String, Long, Long) -> Unit)? = null
    ): Result<File> = op { s ->
        class Item(val remote: String, val local: File, val size: Long)
        val items = ArrayList<Item>()
        val root = FileApi.uniqueTarget(localDir, remoteDir.trimEnd('/').substringAfterLast('/').ifBlank { "root" })
        fun scan(remote: String, local: File, depth: Int) {
            if (depth > 40) return
            for (e in s.ls(remote)) {
                if (e.name == "." || e.name == "..") continue
                val r = join(remote, e.name)
                val l = File(local, FileApi.validateName(e.name))
                if (isDir(s, e, r)) scan(r, l, depth + 1) else items += Item(r, l, e.attributes.size)
            }
        }
        scan(remoteDir, root, 0)
        val total = items.sumOf { it.size }
        if (!root.mkdirs()) throw IOException("mkdir failed")
        try {
            var base = 0L
            for (it in items) {
                it.local.parentFile?.mkdirs()
                val name = it.local.name
                onProgress?.invoke(name, base, total)
                s.fileTransfer.transferListener = object : TransferListener {
                    override fun directory(name: String): TransferListener = this
                    override fun file(name: String, size: Long): StreamCopier.Listener =
                        StreamCopier.Listener { done -> onProgress?.invoke(it.local.name, base + done, total) }
                }
                s.get(it.remote, it.local.absolutePath)
                base += it.size
            }
            onProgress?.invoke("", total, total)
            root
        } catch (e: Exception) {
            FileApi.deleteRecursively(root)
            throw e
        }
    }

    fun uploadFile(local: File, remoteDir: String, onProgress: ((Long, Long) -> Unit)? = null): Result<String> = op { s ->
        val name = uniqueRemoteName(s, remoteDir, local.name)
        val target = join(remoteDir, name)
        s.fileTransfer.transferListener = listener(onProgress)
        s.put(local.absolutePath, target)
        name
    }

    fun uploadDirectory(local: File, remoteDir: String, onFile: ((String) -> Unit)? = null): Result<String> = op { s ->
        val name = uniqueRemoteName(s, remoteDir, local.name)
        val root = join(remoteDir, name)
        s.mkdir(root)
        fun walk(l: File, r: String, depth: Int) {
            if (depth > 40) return
            l.listFiles()?.sortedBy { it.name }?.forEach { f ->
                if (java.nio.file.Files.isSymbolicLink(f.toPath())) return@forEach
                val rp = join(r, f.name)
                if (f.isDirectory) { s.mkdir(rp); walk(f, rp, depth + 1) }
                else { onFile?.invoke(f.name); s.put(f.absolutePath, rp) }
            }
        }
        walk(local, root, 0)
        name
    }

    private fun uniqueRemoteName(s: SFTPClient, dir: String, name: String): String {
        fun exists(n: String) = try { s.stat(join(dir, n)); true } catch (_: Exception) { false }
        if (!exists(name)) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (exists("$base ($i)$ext")) i++
        return "$base ($i)$ext"
    }

    fun mkdir(remotePath: String): Result<Unit> = op { it.mkdir(remotePath) }

    fun rename(remotePath: String, newName: String): Result<String> = op { s ->
        val parent = remotePath.substringBeforeLast('/').ifEmpty { "/" }
        val to = join(parent, FileApi.validateName(newName))
        s.rename(remotePath, to)
        to
    }

    fun delete(remotePath: String, isDirectory: Boolean): Result<Unit> = op { s ->
        fun rec(path: String, dir: Boolean, depth: Int) {
            if (dir) {
                if (depth > 40) throw IOException("Too deep")
                for (e in s.ls(path)) {
                    if (e.name == "." || e.name == "..") continue
                    val child = join(path, e.name)
                    rec(child, e.attributes.type == FileMode.Type.DIRECTORY, depth + 1)
                }
                s.rmdir(path)
            } else s.rm(path)
        }
        rec(remotePath, isDirectory, 0)
    }

    fun remoteCopy(src: String, destDir: String): Result<Unit> =
        exec("cp -r -- ${shQuote(src)} ${shQuote(join(destDir, src.substringAfterLast('/')))}").map { }

    fun remoteMove(src: String, destDir: String): Result<Unit> =
        exec("mv -- ${shQuote(src)} ${shQuote(join(destDir, src.substringAfterLast('/')))}").map { }

    fun exec(command: String): Result<String> {
        val client = ssh ?: return Result.failure(IOException("Not connected"))
        return try {
            client.startSession().use { session ->
                val cmd = session.exec(command)
                val errRef = java.util.concurrent.atomic.AtomicReference("")
                val errThread = Thread {
                    errRef.set(runCatching { cmd.errorStream.bufferedReader().readText() }.getOrDefault(""))
                }.apply { isDaemon = true; start() }
                val out = runCatching { cmd.inputStream.bufferedReader().readText() }.getOrDefault("")
                cmd.join(30, TimeUnit.SECONDS)
                errThread.join(2_000)
                val err = errRef.get()
                if (cmd.exitStatus == 0) Result.success(out)
                else Result.failure(IOException("Exit ${cmd.exitStatus}: ${err.ifBlank { out }}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun downloadTo(remotePath: String, local: File, maxBytes: Long = Long.MAX_VALUE): Result<File> = op { s ->
        val size = s.stat(remotePath).size
        if (size > maxBytes) throw IOException("File too large")
        local.parentFile?.mkdirs()
        s.get(remotePath, local.absolutePath)
        local
    }

    fun uploadReplace(local: File, remotePath: String): Result<Unit> = op { s ->
        val tmp = remotePath.substringBeforeLast('/') + "/." + remotePath.substringAfterLast('/') + ".wf-tmp"
        s.put(local.absolutePath, tmp)
        try {
            s.rename(tmp, remotePath, setOf(net.schmizz.sshj.sftp.RenameFlags.OVERWRITE))
        } catch (_: Exception) {
            try { s.rm(remotePath) } catch (_: Exception) {}
            s.rename(tmp, remotePath)
        }
    }

    fun disconnect() {
        try { sftp?.close() } catch (_: Exception) {}
        try { ssh?.disconnect() } catch (_: Exception) {}
        sftp = null
        ssh = null
    }

    private fun join(dir: String, name: String) = if (dir.endsWith("/")) dir + name else "$dir/$name"

    private fun formatPermissions(e: RemoteResourceInfo): String = try {
        val names = e.attributes.permissions.map { it.toString() }.toSet()
        fun c(flag: String, ch: Char) = if (names.any { it.contains(flag) }) ch else '-'
        "" + c("USR_R", 'r') + c("USR_W", 'w') + c("USR_X", 'x') +
            c("GRP_R", 'r') + c("GRP_W", 'w') + c("GRP_X", 'x') +
            c("OTH_R", 'r') + c("OTH_W", 'w') + c("OTH_X", 'x')
    } catch (_: Exception) { "" }
}

class RemoteSession(val host: RemoteHost, val sftp: RemoteSftp, val home: String)

object RemoteSessions {
    @Volatile var active: RemoteSession? = null
        private set
    private val lock = Any()

    fun open(context: Context, host: RemoteHost): Result<RemoteSession> = synchronized(lock) {
        active?.takeIf { it.host.id == host.id && it.sftp.isConnected }?.let { return Result.success(it) }
        close()
        val sftp = RemoteSftp(context.applicationContext)
        sftp.connect(host).map { home -> RemoteSession(host, sftp, home).also { active = it } }
    }

    fun reconnect(context: Context): Result<RemoteSession> = synchronized(lock) {
        val host = active?.host ?: return Result.failure(IOException("No session"))
        close()
        open(context, host)
    }

    fun close() = synchronized(lock) {
        active?.sftp?.disconnect()
        active = null
    }
}
