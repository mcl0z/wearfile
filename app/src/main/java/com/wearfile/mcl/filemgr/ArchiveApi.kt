package com.wearfile.mcl.filemgr

import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveException(val reason: Reason, cause: Throwable? = null) : IOException(reason.name, cause) {
    enum class Reason { ENCRYPTED, NO_SPACE, UNSUPPORTED, TOO_MANY_ENTRIES, CORRUPT }
}

object ArchiveApi {
    enum class Kind { ZIP, TAR, TAR_GZ, TAR_BZ2, TAR_XZ, GZ, BZ2, XZ, SEVEN_Z }

    private const val MAX_ENTRIES = 100_000
    private const val SPACE_RESERVE = 32L * 1024 * 1024

    private val SUFFIXES = listOf(
        ".tar.gz" to Kind.TAR_GZ, ".tgz" to Kind.TAR_GZ,
        ".tar.bz2" to Kind.TAR_BZ2, ".tbz2" to Kind.TAR_BZ2, ".tbz" to Kind.TAR_BZ2,
        ".tar.xz" to Kind.TAR_XZ, ".txz" to Kind.TAR_XZ,
        ".zip" to Kind.ZIP, ".tar" to Kind.TAR, ".7z" to Kind.SEVEN_Z,
        ".gz" to Kind.GZ, ".bz2" to Kind.BZ2, ".xz" to Kind.XZ
    )

    fun kindOf(name: String): Kind? {
        val n = name.lowercase()
        return SUFFIXES.firstOrNull { n.endsWith(it.first) && n.length > it.first.length }?.second
    }

    fun FileEntry.isArchive(): Boolean = !isDirectory && kindOf(name) != null

    private fun baseName(name: String): String {
        val n = name.lowercase()
        val suffix = SUFFIXES.firstOrNull { n.endsWith(it.first) }?.first ?: return name
        return name.dropLast(suffix.length)
    }

    fun extract(archive: File): File {
        val kind = kindOf(archive.name) ?: throw ArchiveException(ArchiveException.Reason.UNSUPPORTED)
        val parent = archive.absoluteFile.parentFile ?: throw IOException("no parent")
        if (kind == Kind.GZ || kind == Kind.BZ2 || kind == Kind.XZ) return extractSingle(archive, kind, parent)

        val dest = FileApi.uniqueTarget(parent, baseName(archive.name).ifBlank { "extracted" })
        if (!dest.mkdirs()) throw IOException("mkdir failed")
        val sink = Sink(dest.canonicalFile, parent)
        try {
            when (kind) {
                Kind.ZIP -> extractZip(archive, sink)
                Kind.SEVEN_Z -> extractSevenZ(archive, sink)
                else -> extractTar(archive, kind, sink)
            }
        } catch (e: Exception) {
            FileApi.deleteRecursively(dest)
            throw when (e) {
                is ArchiveException -> e
                is org.apache.commons.compress.archivers.zip.UnsupportedZipFeatureException -> ArchiveException(
                    if (e.feature.toString().contains("ENCRYPT", ignoreCase = true)) ArchiveException.Reason.ENCRYPTED
                    else ArchiveException.Reason.UNSUPPORTED, e
                )
                is org.apache.commons.compress.PasswordRequiredException -> ArchiveException(ArchiveException.Reason.ENCRYPTED, e)
                is IOException -> if (e.message?.contains("ENOSPC") == true) ArchiveException(ArchiveException.Reason.NO_SPACE, e) else e
                else -> ArchiveException(ArchiveException.Reason.CORRUPT, e)
            }
        }
        return dest
    }

    private class Sink(val root: File, val volume: File) {
        private var entries = 0
        private var sinceCheck = 0L

        fun target(name: String): File? {
            if (++entries > MAX_ENTRIES) throw ArchiveException(ArchiveException.Reason.TOO_MANY_ENTRIES)
            val clean = name.replace('\\', '/').trimStart('/')
            if (clean.isEmpty()) return null
            val f = File(root, clean).canonicalFile
            if (f != root && !f.path.startsWith(root.path + File.separator)) return null
            return f
        }

        fun dir(name: String) { target(name)?.mkdirs() }

        fun file(name: String, input: InputStream, modified: Long) {
            val f = target(name) ?: return
            if (f == root) return
            f.parentFile?.mkdirs()
            f.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    sinceCheck += n
                    if (sinceCheck >= 4L * 1024 * 1024) {
                        sinceCheck = 0
                        if (volume.usableSpace < SPACE_RESERVE) throw ArchiveException(ArchiveException.Reason.NO_SPACE)
                    }
                }
            }
            if (modified > 0) f.setLastModified(modified)
        }
    }

    private fun extractZip(archive: File, sink: Sink) {
        fun open(cs: Charset): ZipFile = ZipFile.builder().setFile(archive).setCharset(cs).get()
        val zip = open(Charsets.UTF_8).let { z ->
            val needGbk = try {
                z.entries.toList().any { !it.generalPurposeBit.usesUTF8ForNames() && !isValidUtf8(it.rawName) }
            } catch (e: Exception) {
                runCatching { z.close() }
                throw e
            }
            if (needGbk) {
                z.close()
                open(Charset.forName("GB18030"))
            } else z
        }
        zip.use { z ->
            for (e in z.entries) {
                if (e.isUnixSymlink) continue
                if (e.isDirectory) { sink.dir(e.name); continue }
                if (!z.canReadEntryData(e)) throw ArchiveException(
                    if (e.generalPurposeBit.usesEncryption()) ArchiveException.Reason.ENCRYPTED else ArchiveException.Reason.UNSUPPORTED
                )
                z.getInputStream(e).use { sink.file(e.name, it, e.time) }
            }
        }
    }

    private fun isValidUtf8(bytes: ByteArray): Boolean = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes))
        true
    } catch (_: java.nio.charset.CharacterCodingException) {
        false
    }

    private fun extractTar(archive: File, kind: Kind, sink: Sink) {
        BufferedInputStream(archive.inputStream(), 64 * 1024).use { raw ->
            val decompressed: InputStream = when (kind) {
                Kind.TAR_GZ -> GzipCompressorInputStream(raw)
                Kind.TAR_BZ2 -> BZip2CompressorInputStream(raw)
                Kind.TAR_XZ -> XZCompressorInputStream(raw)
                else -> raw
            }
            TarArchiveInputStream(decompressed).use { tar ->
                while (true) {
                    val e = tar.nextEntry ?: break
                    if (e.isSymbolicLink || e.isLink) continue
                    if (e.isDirectory) { sink.dir(e.name); continue }
                    if (!e.isFile) continue
                    sink.file(e.name, tar, e.lastModifiedDate?.time ?: 0L)
                }
            }
        }
    }

    private fun extractSevenZ(archive: File, sink: Sink) {
        SevenZFile.builder().setFile(archive).get().use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) { sink.dir(e.name); continue }
                if (e.isAntiItem) continue
                val stream = object : InputStream() {
                    override fun read(): Int = z.read()
                    override fun read(b: ByteArray, off: Int, len: Int): Int = z.read(b, off, len)
                }
                sink.file(e.name, stream, if (e.hasLastModifiedDate) e.lastModifiedDate.time else 0L)
            }
        }
    }

    private fun extractSingle(archive: File, kind: Kind, parent: File): File {
        val target = FileApi.uniqueTarget(parent, baseName(archive.name).ifBlank { "extracted" })
        try {
            BufferedInputStream(archive.inputStream(), 64 * 1024).use { raw ->
                val input: InputStream = when (kind) {
                    Kind.GZ -> GzipCompressorInputStream(raw)
                    Kind.BZ2 -> BZip2CompressorInputStream(raw)
                    else -> XZCompressorInputStream(raw)
                }
                input.use { ins ->
                    target.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var since = 0L
                        while (true) {
                            val n = ins.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            since += n
                            if (since >= 4L * 1024 * 1024) {
                                since = 0
                                if (parent.usableSpace < SPACE_RESERVE) throw ArchiveException(ArchiveException.Reason.NO_SPACE)
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            target.delete()
            throw if (e is ArchiveException) e else ArchiveException(ArchiveException.Reason.CORRUPT, e)
        }
        return target
    }

    fun zip(sources: List<File>, destDir: File): File {
        val name = if (sources.size == 1) sources[0].name.let { if (sources[0].isDirectory) it else it.substringBeforeLast('.', it) } else "Archive"
        val target = FileApi.uniqueTarget(destDir, "$name.zip")
        val skip = target.canonicalFile
        try {
            ZipOutputStream(target.outputStream().buffered(64 * 1024)).use { zos ->
                zos.setLevel(6)
                val buf = ByteArray(64 * 1024)
                fun add(f: File, rel: String) {
                    if (f.canonicalFile == skip) return
                    if (java.nio.file.Files.isSymbolicLink(f.toPath())) return
                    if (f.isDirectory) {
                        val entry = ZipEntry("$rel/").apply { time = f.lastModified() }
                        zos.putNextEntry(entry); zos.closeEntry()
                        f.listFiles()?.sortedBy { it.name }?.forEach { add(it, "$rel/${it.name}") }
                    } else if (f.isFile) {
                        zos.putNextEntry(ZipEntry(rel).apply { time = f.lastModified() })
                        f.inputStream().use { ins ->
                            while (true) {
                                val n = ins.read(buf)
                                if (n < 0) break
                                zos.write(buf, 0, n)
                            }
                        }
                        zos.closeEntry()
                        if (destDir.usableSpace < SPACE_RESERVE) throw ArchiveException(ArchiveException.Reason.NO_SPACE)
                    }
                }
                sources.forEach { add(it, it.name) }
            }
        } catch (e: Exception) {
            target.delete()
            throw if (e is IOException && e.message?.contains("ENOSPC") == true) ArchiveException(ArchiveException.Reason.NO_SPACE, e) else e
        }
        return target
    }
}
