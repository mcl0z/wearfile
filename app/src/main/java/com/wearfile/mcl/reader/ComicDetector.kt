package com.wearfile.mcl.reader

import net.lingala.zip4j.ZipFile
import java.io.File

object ComicDetector {
    private val metadata = setOf("xml", "txt", "nfo", "json")

    fun isComicZip(file: File, checkActive: () -> Unit = {}): Boolean {
        if (BookFileFormats.extension(file.name) != "zip") return false
        return try {
            ZipFile(file).use { zip ->
                if (!zip.isValidZipFile) return@use false
                val headers = zip.fileHeaders
                if (headers.size > 10000 || headers.any { it.isEncrypted }) return@use false
                var pages = 0
                for (header in headers) {
                    checkActive()
                    val name = header.fileName.replace('\\', '/')
                    val segments = name.split('/')
                    if (header.isDirectory || segments.any { it.startsWith('.') || it.equals("__MACOSX", true) }) continue
                    val ext = BookFileFormats.extension(name)
                    when {
                        ext in ComicArchiveReader.imageExtensions -> pages++
                        ext in metadata -> Unit
                        else -> return@use false
                    }
                }
                pages > 0
            }
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }
}
