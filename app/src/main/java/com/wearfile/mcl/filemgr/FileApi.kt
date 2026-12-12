package com.wearfile.mcl.filemgr

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

object FileApi {

    fun defaultRoot(): File = Environment.getExternalStorageDirectory()

    fun isRoot(path: String): Boolean =
        File(path).absolutePath == Environment.getExternalStorageDirectory().absolutePath

    fun listDirectory(
        context: Context,
        dir: File,
        sortMode: SortMode,
        showHidden: Boolean,
        checkCancelled: () -> Unit = {}
    ): List<FileEntry> {
        val fromDisk = DirectoryListing.read(dir, showHidden, checkCancelled)
        val merged = if (fromDisk.any { !it.isDirectory }) fromDisk
        else mergeMedia(fromDisk, mediaChildren(context, dir, checkCancelled))
        return DirectoryListing.sort(merged, sortMode, checkCancelled)
    }

    private fun mergeMedia(fromDisk: List<FileEntry>, fromMedia: List<FileEntry>): List<FileEntry> {
        val byName = LinkedHashMap<String, FileEntry>()
        fromDisk.forEach { byName[it.name.lowercase()] = it }
        fromMedia.forEach { media -> byName.putIfAbsent(media.name.lowercase(), media) }
        return byName.values.toList()
    }

    private fun mediaChildren(context: Context, dir: File, checkCancelled: () -> Unit): List<FileEntry> {
        if (Build.VERSION.SDK_INT < 29) return emptyList()
        val root = Environment.getExternalStorageDirectory().absolutePath
        val path = dir.absolutePath
        if (path != root && !path.startsWith(root + File.separator)) return emptyList()
        val relative = path.removePrefix(root).trim('/')
        if (relative.isEmpty()) return emptyList()
        val withSlash = if (relative.endsWith("/")) relative else "$relative/"
        val selection =
            "(${MediaStore.Files.FileColumns.RELATIVE_PATH} = ? OR ${MediaStore.Files.FileColumns.RELATIVE_PATH} = ?)"
        val args = arrayOf(withSlash, withSlash.trimEnd('/'))
        val uris = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            MediaStore.Files.getContentUri("external")
        )
        val found = LinkedHashMap<String, FileEntry>()
        uris.forEach { uri ->
            checkCancelled()
            queryMedia(context, uri, selection, args, checkCancelled).forEach { found.putIfAbsent(it.name.lowercase(), it) }
        }
        return found.values.toList()
    }

    private fun queryMedia(
        context: Context,
        uri: Uri,
        selection: String,
        args: Array<String>,
        checkCancelled: () -> Unit
    ): List<FileEntry> {
        val idCol = MediaStore.Files.FileColumns._ID
        val nameCol = MediaStore.Files.FileColumns.DISPLAY_NAME
        val sizeCol = MediaStore.Files.FileColumns.SIZE
        val modifiedCol = MediaStore.Files.FileColumns.DATE_MODIFIED
        val cursor = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(idCol, nameCol, sizeCol, modifiedCol),
                selection,
                args,
                "$modifiedCol DESC"
            )
        }.getOrNull() ?: return emptyList()
        return cursor.use { rows ->
            val out = ArrayList<FileEntry>()
            val id = rows.getColumnIndex(idCol)
            val name = rows.getColumnIndex(nameCol)
            val size = rows.getColumnIndex(sizeCol)
            val modified = rows.getColumnIndex(modifiedCol)
            while (rows.moveToNext() && out.size < 400) {
                checkCancelled()
                val display = if (name >= 0) rows.getString(name).orEmpty() else ""
                if (display.isBlank() || id < 0) continue
                out += FileEntry(
                    name = display,
                    path = display,
                    isDirectory = false,
                    size = if (size >= 0) rows.getLong(size) else 0L,
                    lastModified = if (modified >= 0) rows.getLong(modified) * 1000L else 0L,
                    readable = true,
                    writable = false,
                    contentUri = Uri.withAppendedPath(uri, rows.getLong(id).toString()).toString()
                )
            }
            out
        }
    }

    fun childCount(dir: File): Int = dir.listFiles()?.size ?: -1

    private fun File.isSymlink(): Boolean = runCatching {
        java.nio.file.Files.isSymbolicLink(toPath())
    }.getOrDefault(false)

    fun dirSize(dir: File, isActive: () -> Boolean = { true }): Long {
        if (!isActive()) return 0L
        if (!dir.isDirectory || dir.isSymlink()) return dir.length()
        var total = 0L
        val children = dir.listFiles() ?: return 0L
        for (c in children) {
            if (!isActive()) return total
            total += if (c.isDirectory && !c.isSymlink()) dirSize(c, isActive) else c.length()
        }
        return total
    }

    fun validateName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == ".." ||
            trimmed.contains('/') || trimmed.contains('\u0000')
        ) throw IOException("Invalid name: $name")
        return trimmed
    }

    fun createFolder(parent: File, name: String): File {
        val target = File(parent, validateName(name))
        if (target.exists()) throw IOException("Already exists: $name")
        if (!target.mkdirs() && !target.isDirectory) throw IOException("mkdir failed: $name")
        return target
    }

    fun createFile(parent: File, name: String): File {
        val target = File(parent, validateName(name))
        if (target.exists()) throw IOException("Already exists: $name")
        if (!target.createNewFile()) throw IOException("create failed: $name")
        return target
    }

    fun rename(file: File, newName: String): File {
        val parent = file.parentFile ?: throw IOException("Missing parent")
        val target = File(parent, validateName(newName))
        if (target.absolutePath == file.absolutePath) return file
        if (target.exists()) {
            val sameIgnoreCase = runCatching { target.canonicalFile == file.canonicalFile }.getOrDefault(false)
            if (!sameIgnoreCase) throw IOException("Already exists: $newName")
            val tmp = uniqueTarget(parent, ".wf_ren_${System.nanoTime()}_${file.name}")
            if (!file.renameTo(tmp)) throw IOException("rename failed")
            if (!tmp.renameTo(target)) {
                tmp.renameTo(file)
                throw IOException("rename failed")
            }
            return target
        }
        if (!file.renameTo(target)) throw IOException("rename failed")
        return target
    }

    fun deleteRecursively(file: File): Boolean {
        var ok = true
        if (file.isDirectory && !file.isSymlink()) {
            file.listFiles()?.forEach { if (!deleteRecursively(it)) ok = false }
        }
        return file.delete() && ok
    }

    private fun isInside(src: File, dest: File): Boolean {
        val s = src.canonicalFile
        val d = dest.canonicalFile
        return d == s || d.path.startsWith(s.path + File.separator)
    }

    fun uniqueTarget(destDir: File, name: String): File {
        var target = File(destDir, name)
        if (!target.exists()) return target
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (target.exists()) {
            target = File(destDir, "$base ($i)$ext")
            i++
        }
        return target
    }

    fun copyRecursively(src: File, destDir: File): File {
        if (src.isDirectory && isInside(src, destDir)) {
            throw IOException("Cannot copy a folder into itself")
        }
        val target = uniqueTarget(destDir, src.name)
        try {
            copyInto(src, target)
        } catch (e: Exception) {
            deleteRecursively(target)
            throw e
        }
        return target
    }

    private fun copyInto(src: File, target: File) {
        if (src.isSymlink()) return
        if (src.isDirectory) {
            if (!target.mkdirs()) throw IOException("mkdir failed: ${target.name}")
            src.listFiles()?.forEach { copyInto(it, File(target, it.name)) }
        } else {
            src.copyTo(target, overwrite = false)
        }
    }

    fun move(src: File, destDir: File): File {
        if (src.parentFile?.canonicalFile == destDir.canonicalFile) return src
        if (src.isDirectory && isInside(src, destDir)) {
            throw IOException("Cannot move a folder into itself")
        }
        val target = uniqueTarget(destDir, src.name)
        if (src.renameTo(target)) return target
        try {
            copyInto(src, target)
        } catch (e: Exception) {
            deleteRecursively(target)
            throw e
        }
        if (!deleteRecursively(src)) throw IOException("Copied, but failed to remove source")
        return target
    }

    fun readText(file: File, maxBytes: Long = 2 * 1024 * 1024): String {
        val size = file.length()
        if (size > maxBytes) throw IOException("File too large: ${formatFileSize(size)}")
        return file.readText()
    }

    class TextContent(val text: String, val charset: java.nio.charset.Charset, val bom: Boolean) {
        val label: String? get() = when {
            charset == Charsets.UTF_8 -> null
            charset.name().startsWith("GB") -> "GBK"
            else -> charset.name()
        }
    }

    class BinaryFileException : IOException("Looks like a binary file")

    fun readTextAuto(file: File, maxBytes: Long = 2 * 1024 * 1024): TextContent {
        val size = file.length()
        if (size > maxBytes) throw IOException("File too large: ${formatFileSize(size)}")
        val bytes = file.readBytes()
        fun b(i: Int) = bytes[i].toInt() and 0xFF
        if (bytes.size >= 3 && b(0) == 0xEF && b(1) == 0xBB && b(2) == 0xBF) {
            return TextContent(String(bytes, 3, bytes.size - 3, Charsets.UTF_8), Charsets.UTF_8, true)
        }
        if (bytes.size >= 2 && b(0) == 0xFF && b(1) == 0xFE) {
            return TextContent(String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE), Charsets.UTF_16LE, true)
        }
        if (bytes.size >= 2 && b(0) == 0xFE && b(1) == 0xFF) {
            return TextContent(String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE), Charsets.UTF_16BE, true)
        }
        if ((0 until minOf(bytes.size, 8192)).any { bytes[it].toInt() == 0 }) throw BinaryFileException()
        val strict = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        return try {
            TextContent(strict.decode(java.nio.ByteBuffer.wrap(bytes)).toString(), Charsets.UTF_8, false)
        } catch (_: java.nio.charset.CharacterCodingException) {
            TextContent(String(bytes, java.nio.charset.Charset.forName("GB18030")), java.nio.charset.Charset.forName("GB18030"), false)
        }
    }

    fun writeTextAuto(file: File, content: String, charset: java.nio.charset.Charset, bom: Boolean) {
        val tmp = File(file.parentFile, "." + file.name + ".wf-tmp")
        try {
            tmp.outputStream().use { os ->
                if (bom) when (charset) {
                    Charsets.UTF_8 -> os.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                    Charsets.UTF_16LE -> os.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
                    Charsets.UTF_16BE -> os.write(byteArrayOf(0xFE.toByte(), 0xFF.toByte()))
                    else -> {}
                }
                os.write(content.toByteArray(charset))
            }
            if (!tmp.renameTo(file)) file.writeBytes(tmp.readBytes())
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    fun writeText(file: File, content: String) {
        val tmp = File(file.parentFile, "." + file.name + ".wf-tmp")
        try {
            tmp.writeText(content)
            if (!tmp.renameTo(file)) {
                file.writeText(content)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
