package com.wearfile.mcl.filemgr

import java.io.File

data class FileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val readable: Boolean,
    val writable: Boolean,
    val childCount: Int = -1,
    val contentUri: String? = null
) {
    val key: String get() = contentUri ?: path

    companion object {
        fun from(file: File): FileEntry = fromPath(file.toPath(), file)

        fun fromPath(path: java.nio.file.Path, fallbackFile: File? = null): FileEntry {
            val attrs = try {
                java.nio.file.Files.readAttributes(
                    path,
                    java.nio.file.attribute.BasicFileAttributes::class.java
                )
            } catch (_: java.io.IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
            val fileName = path.fileName?.toString() ?: fallbackFile?.name.orEmpty()
            val absPath = fallbackFile?.absolutePath ?: path.toAbsolutePath().toString()
            val directory = attrs?.isDirectory ?: (fallbackFile ?: path.toFile()).isDirectory
            return FileEntry(
                name = fileName,
                path = absPath,
                isDirectory = directory,
                size = if (directory) 0L else attrs?.size() ?: (fallbackFile ?: path.toFile()).length(),
                lastModified = attrs?.lastModifiedTime()?.toMillis()
                    ?: (fallbackFile ?: path.toFile()).lastModified(),
                readable = true,
                writable = true,
                childCount = -1
            )
        }
    }
}

enum class SortMode { NAME, SIZE, DATE }

enum class ClipboardOp { COPY, MOVE }

data class Clipboard(val op: ClipboardOp, val entries: List<FileEntry>)

val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp")

val TEXT_EXTENSIONS = setOf(
    "txt", "md", "json", "xml", "log", "conf", "cfg", "ini", "properties", "prop",
    "csv", "html", "htm", "css", "js", "ts", "kt", "kts", "java", "py", "sh", "bat",
    "yaml", "yml", "toml", "gradle", "gitignore", "sql", "c", "cpp", "h", "hpp", "rs", "go", "svg",
    "srt", "lrc", "vtt", "ass", "env", "plist", "tex", "cmd", "ps1", "diff", "patch", "lua", "dart", "vue",
    "jsx", "tsx", "pro", "nfo", "m3u", "m3u8", "vcf", "ics", "tsv", "rc", "bashrc", "zshrc", "editorconfig",
    "gitattributes", "kt", "cs", "swift", "rb", "php", "pl", "r", "scss", "less", "ini", "reg"
)

val TEXT_FILE_NAMES = setOf(
    "readme", "license", "licence", "changelog", "makefile", "dockerfile", "authors", "notice", "copying",
    "todo", "procfile", "gemfile", "build", "manifest", "version", "hosts"
)

val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mkv", "avi", "mov", "webm", "flv", "wmv", "3gp", "ts", "mpg", "mpeg")

val AUDIO_EXTENSIONS = setOf("mp3", "wav", "flac", "aac", "ogg", "m4a", "wma", "opus", "amr")

fun String.fileExtension(): String = substringAfterLast('.', "").lowercase()

fun FileEntry.isImageFile(): Boolean = !isDirectory && name.fileExtension() in IMAGE_EXTENSIONS

fun FileEntry.isVideoFile(): Boolean = !isDirectory && name.fileExtension() in VIDEO_EXTENSIONS

fun FileEntry.isAudioFile(): Boolean = !isDirectory && name.fileExtension() in AUDIO_EXTENSIONS

fun FileEntry.isTextFile(): Boolean = !isDirectory && (
    name.fileExtension() in TEXT_EXTENSIONS ||
    (!name.contains('.') && name.lowercase() in TEXT_FILE_NAMES) ||
    (name.startsWith('.') && name.count { it == '.' } == 1 && name.drop(1).lowercase() in TEXT_EXTENSIONS)
)

fun formatFileSize(bytes: Long): String = when {
    bytes < 1024 -> "${bytes}B"
    bytes < 1024 * 1024 -> "%.1fKB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1fMB".format(bytes / 1024.0 / 1024.0)
    else -> "%.2fGB".format(bytes / 1024.0 / 1024.0 / 1024.0)
}
