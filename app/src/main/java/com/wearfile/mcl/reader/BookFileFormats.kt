package com.wearfile.mcl.reader

import java.util.Locale

object BookFileFormats {
    val comicExtensions = setOf("cbz", "zip", "cbr", "rar")
    val supportedExtensions = comicExtensions + setOf("txt", "epub")
    const val MAX_IMPORT_BYTES = 256L * 1024 * 1024
    const val DISPLAY = "TXT / EPUB / CBZ / CBR / ZIP / RAR"

    fun extension(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    fun isComic(name: String) = extension(name) in comicExtensions
    fun isSupported(name: String) = extension(name) in supportedExtensions
}
