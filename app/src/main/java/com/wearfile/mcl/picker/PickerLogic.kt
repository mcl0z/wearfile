package com.wearfile.mcl.picker

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.wearfile.mcl.filemgr.FileEntry
import com.wearfile.mcl.filemgr.fileExtension
import com.wearfile.mcl.filemgr.isAudioFile
import com.wearfile.mcl.filemgr.isImageFile
import com.wearfile.mcl.filemgr.isTextFile
import com.wearfile.mcl.filemgr.isVideoFile
import java.io.File

enum class PickerCategory { IMAGE, VIDEO, AUDIO, ANY }

data class PickerSpec(
    val mimePatterns: List<String>,
    val allowMultiple: Boolean,
    val category: PickerCategory
) {
    val hasTypeFilter: Boolean
        get() = mimePatterns.isNotEmpty() && mimePatterns.none { it == "*/*" || it == "*" }

    val preferGalleryView: Boolean
        get() = category == PickerCategory.IMAGE

    fun matches(entry: FileEntry): Boolean {
        if (entry.isDirectory) return true
        if (!hasTypeFilter) return true
        val ext = entry.name.fileExtension()
        val guessedMime = guessMimeType(entry.name)
        return mimePatterns.any { pattern -> matchesPattern(entry, ext, guessedMime, pattern) }
    }

    private fun matchesPattern(
        entry: FileEntry,
        ext: String,
        guessedMime: String?,
        pattern: String
    ): Boolean {
        val p = pattern.trim().lowercase()
        if (p.isEmpty() || p == "*/*" || p == "*") return true
        return when {
            p == "image/*" -> entry.isImageFile() || ext == "heic" || ext == "heif" || ext == "svg"
            p == "video/*" -> entry.isVideoFile()
            p == "audio/*" -> entry.isAudioFile()
            p == "text/*" -> entry.isTextFile() || (guessedMime?.startsWith("text/") == true)
            p.endsWith("/*") -> {
                val prefix = p.removeSuffix("*")
                guessedMime?.startsWith(prefix) == true
            }
            else -> {
                if (guessedMime != null && guessedMime.equals(p, ignoreCase = true)) return true
                when (p) {
                    "image/jpg" -> ext == "jpg" || ext == "jpeg"
                    "application/vnd.android.package-archive" -> ext == "apk"
                    "application/epub+zip" -> ext == "epub"
                    "application/x-cbz", "application/vnd.comicbook+zip" -> ext == "cbz"
                    "application/x-cbr", "application/vnd.comicbook-rar" -> ext == "cbr"
                    "application/zip", "application/x-zip-compressed" -> ext == "zip"
                    "application/x-rar-compressed", "application/vnd.rar" -> ext == "rar"
                    "application/x-7z-compressed" -> ext == "7z"
                    "application/pdf" -> ext == "pdf"
                    "application/json" -> ext == "json"
                    "application/octet-stream" -> true
                    else -> false
                }
            }
        }
    }

    companion object {
        private val KNOWN_MIMES = mapOf(
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "png" to "image/png",
            "gif" to "image/gif",
            "webp" to "image/webp",
            "bmp" to "image/bmp",
            "heic" to "image/heic",
            "heif" to "image/heif",
            "svg" to "image/svg+xml",
            "mp4" to "video/mp4",
            "m4v" to "video/mp4",
            "mkv" to "video/x-matroska",
            "avi" to "video/x-msvideo",
            "mov" to "video/quicktime",
            "webm" to "video/webm",
            "flv" to "video/x-flv",
            "3gp" to "video/3gpp",
            "mp3" to "audio/mpeg",
            "wav" to "audio/wav",
            "flac" to "audio/flac",
            "aac" to "audio/aac",
            "ogg" to "audio/ogg",
            "m4a" to "audio/mp4",
            "opus" to "audio/opus",
            "amr" to "audio/amr",
            "pdf" to "application/pdf",
            "txt" to "text/plain",
            "md" to "text/markdown",
            "json" to "application/json",
            "xml" to "application/xml",
            "html" to "text/html",
            "htm" to "text/html",
            "csv" to "text/csv",
            "zip" to "application/zip",
            "rar" to "application/vnd.rar",
            "7z" to "application/x-7z-compressed",
            "tar" to "application/x-tar",
            "gz" to "application/gzip",
            "apk" to "application/vnd.android.package-archive",
            "epub" to "application/epub+zip",
            "cbz" to "application/x-cbz",
            "cbr" to "application/x-cbr",
            "doc" to "application/msword",
            "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "xls" to "application/vnd.ms-excel",
            "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "ppt" to "application/vnd.ms-powerpoint",
            "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        )

        fun guessMimeType(fileName: String): String? {
            val ext = fileName.fileExtension()
            if (ext.isEmpty()) return null
            KNOWN_MIMES[ext]?.let { return it }
            return runCatching { MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) }.getOrNull()
        }

        fun fromIntent(intent: Intent?): PickerSpec {
            if (intent == null) {
                return PickerSpec(listOf("*/*"), allowMultiple = false, category = PickerCategory.ANY)
            }
            return parse(
                type = intent.type,
                dataUriString = intent.dataString,
                extraMimeTypes = intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES),
                allowMultiple = intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
            )
        }

        internal fun parse(
            type: String?,
            dataUriString: String?,
            extraMimeTypes: Array<String>?,
            allowMultiple: Boolean
        ): PickerSpec {
            val normalized = LinkedHashSet<String>()
            extraMimeTypes?.forEach { raw ->
                normalizeMime(raw)?.let { normalized += it }
            }
            if (normalized.isEmpty()) {
                normalizeMime(type)?.let { normalized += it }
            }
            if (normalized.isEmpty() && !dataUriString.isNullOrBlank()) {
                val lower = dataUriString.lowercase()
                when {
                    "images/media" in lower || "cursor.dir/image" in lower -> normalized += "image/*"
                    "video/media" in lower || "cursor.dir/video" in lower -> normalized += "video/*"
                    "audio/media" in lower || "cursor.dir/audio" in lower -> normalized += "audio/*"
                }
            }
            val patterns = if (normalized.isEmpty()) listOf("*/*") else normalized.toList()
            val category = when {
                patterns.all { it.startsWith("image/") } -> PickerCategory.IMAGE
                patterns.all { it.startsWith("video/") } -> PickerCategory.VIDEO
                patterns.all { it.startsWith("audio/") } -> PickerCategory.AUDIO
                else -> PickerCategory.ANY
            }
            return PickerSpec(
                mimePatterns = patterns,
                allowMultiple = allowMultiple,
                category = category
            )
        }

        private fun normalizeMime(raw: String?): String? {
            val t = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return when (t) {
                "vnd.android.cursor.dir/image", "vnd.android.cursor.item/image" -> "image/*"
                "vnd.android.cursor.dir/video", "vnd.android.cursor.item/video" -> "video/*"
                "vnd.android.cursor.dir/audio", "vnd.android.cursor.item/audio" -> "audio/*"
                "vnd.android.cursor.dir/media" -> "*/*"
                else -> t
            }
        }
    }
}

object PickerBridge {

    fun resolveEntryUri(context: Context, entry: FileEntry): Uri {
        val file = File(entry.path)
        if (file.isFile && file.canRead()) {
            return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }
        val mediaUri = entry.contentUri
        if (!mediaUri.isNullOrBlank()) {
            return Uri.parse(mediaUri)
        }
        throw IllegalStateException("File is not readable: ${entry.name}")
    }

    fun buildResultIntent(uris: List<Uri>, mimeType: String? = null): Intent {
        require(uris.isNotEmpty()) { "At least one URI is required" }
        val result = Intent()
        if (uris.size == 1) {
            result.data = uris.first()
        } else {
            val mimeTypes = arrayOf(mimeType?.takeIf { it.isNotBlank() } ?: "*/*")
            val clip = ClipData(
                android.content.ClipDescription("selected_files", mimeTypes),
                ClipData.Item(uris.first())
            )
            for (i in 1 until uris.size) {
                clip.addItem(ClipData.Item(uris[i]))
            }
            result.clipData = clip
            result.data = uris.first()
        }
        if (!mimeType.isNullOrBlank()) {
            result.putExtra("wearfile_mime_type", mimeType)
        }
        result.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return result
    }

    fun loadRecentImages(context: Context, maxCount: Int = 300): List<FileEntry> {
        val byKey = LinkedHashMap<String, FileEntry>()
        val root = Environment.getExternalStorageDirectory()

        val idCol = MediaStore.Images.Media._ID
        val nameCol = MediaStore.Images.Media.DISPLAY_NAME
        val sizeCol = MediaStore.Images.Media.SIZE
        val modCol = MediaStore.Images.Media.DATE_MODIFIED
        @Suppress("DEPRECATION")
        val dataCol = MediaStore.Images.Media.DATA
        val cursor = runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(idCol, nameCol, sizeCol, modCol, dataCol),
                null,
                null,
                "$modCol DESC"
            )
        }.getOrNull()
        var mediaCount = 0
        cursor?.use { rows ->
            val iId = rows.getColumnIndex(idCol)
            val iName = rows.getColumnIndex(nameCol)
            val iSize = rows.getColumnIndex(sizeCol)
            val iMod = rows.getColumnIndex(modCol)
            val iData = rows.getColumnIndex(dataCol)
            while (rows.moveToNext() && mediaCount < maxCount) {
                val id = if (iId >= 0) rows.getLong(iId) else -1L
                val name = if (iName >= 0) rows.getString(iName).orEmpty() else ""
                if (id < 0 || name.isBlank()) continue
                val dataPath = if (iData >= 0) rows.getString(iData).orEmpty() else ""
                val diskFile = dataPath.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.isFile && it.canRead() }
                val uriStr = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString()).toString()
                val dedupKey = diskFile?.absolutePath ?: uriStr
                if (dedupKey in byKey) continue
                val entry = if (diskFile != null) {
                    FileEntry.from(diskFile).copy(contentUri = uriStr)
                } else {
                    FileEntry(
                        name = name,
                        path = dataPath.ifBlank { name },
                        isDirectory = false,
                        size = if (iSize >= 0) rows.getLong(iSize) else 0L,
                        lastModified = if (iMod >= 0) rows.getLong(iMod) * 1000L else 0L,
                        readable = true,
                        writable = false,
                        contentUri = uriStr
                    )
                }
                byKey[dedupKey] = entry
                mediaCount++
            }
        }

        val scanLimit = maxOf(maxCount * 8, 2400)
        val scanDirs = listOf(
            File(root, "Pictures"),
            File(root, "DCIM"),
            File(root, "Download"),
            File(root, "WearFile")
        )
        for (dir in scanDirs) {
            if (!dir.isDirectory) continue
            collectImagesRecursive(dir, depth = 0, maxDepth = 3, out = byKey, limit = scanLimit)
        }

        return byKey.values
            .sortedByDescending { it.lastModified }
            .take(maxCount)
    }

    private fun collectImagesRecursive(
        dir: File,
        depth: Int,
        maxDepth: Int,
        out: MutableMap<String, FileEntry>,
        limit: Int
    ) {
        if (depth > maxDepth || out.size >= limit) return
        val isSymlink = runCatching { java.nio.file.Files.isSymbolicLink(dir.toPath()) }.getOrDefault(false)
        if (isSymlink) return
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (out.size >= limit) return
            if (child.name.startsWith('.')) continue
            if (child.isDirectory) {
                collectImagesRecursive(child, depth + 1, maxDepth, out, limit)
            } else if (child.isFile && child.canRead()) {
                val entry = FileEntry.from(child)
                if (entry.isImageFile()) {
                    out.putIfAbsent(entry.path, entry)
                }
            }
        }
    }
}
