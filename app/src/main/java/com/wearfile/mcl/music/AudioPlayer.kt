package com.wearfile.mcl.music

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.graphics.Color
import com.wearfile.mcl.player.IjkPlayerWrapper
import com.wearfile.mcl.player.OrbitPlayer
import com.wearfile.mcl.player.SystemMediaPlayer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

class AudioPlayer(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())

    private var player: OrbitPlayer? = null
    private var queue: List<String> = emptyList()
    private var index = 0
    private var loadJob: Job? = null
    private var lyricJob: Job? = null
    private var coverJob: Job? = null

    private val _currentSong = MutableStateFlow<Song?>(null)
    val currentSong: StateFlow<Song?> = _currentSong.asStateFlow()
    private val _coverBitmap = MutableStateFlow<Bitmap?>(null)
    val coverBitmap: StateFlow<Bitmap?> = _coverBitmap.asStateFlow()
    private val _palette = MutableStateFlow(CoverPalette.Default)
    val palette: StateFlow<CoverPalette> = _palette.asStateFlow()
    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()
    private val _isBuffering = MutableStateFlow(true)
    val isBuffering: StateFlow<Boolean> = _isBuffering.asStateFlow()
    private val _currentPositionMs = MutableStateFlow(0L)
    val currentPositionMs: StateFlow<Long> = _currentPositionMs.asStateFlow()
    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()
    private val modePrefs = context.getSharedPreferences("music_player", Context.MODE_PRIVATE)
    private val _playMode = MutableStateFlow(
        runCatching { PlayMode.valueOf(modePrefs.getString("play_mode", null) ?: "") }.getOrDefault(PlayMode.LIST_LOOP)
    )
    val playMode: StateFlow<PlayMode> = _playMode.asStateFlow()
    private val _lyrics = MutableStateFlow<List<LyricLine>>(emptyList())
    val lyrics: StateFlow<List<LyricLine>> = _lyrics.asStateFlow()
    private val _currentLyricIndex = MutableStateFlow(0)
    val currentLyricIndex: StateFlow<Int> = _currentLyricIndex.asStateFlow()
    data class QueueItem(val path: String, val name: String)
    private val _queueItems = MutableStateFlow<List<QueueItem>>(emptyList())
    val queueItems: StateFlow<List<QueueItem>> = _queueItems.asStateFlow()
    private val _queueIndex = MutableStateFlow(0)
    val queueIndex: StateFlow<Int> = _queueIndex.asStateFlow()
    private val _failed = MutableStateFlow(false)
    val failed: StateFlow<Boolean> = _failed.asStateFlow()

    @Volatile private var prepared = false

    private val progressTicker = object : Runnable {
        override fun run() {
            val p = player
            if (p != null && _isPlaying.value) {
                val pos = runCatching { p.currentPosition }.getOrDefault(0L)
                _currentPositionMs.value = pos
                updateLyricIndex(pos)
                handler.postDelayed(this, 120)
            }
        }
    }

    private fun startTicker() {
        handler.removeCallbacks(progressTicker)
        handler.post(progressTicker)
    }

    private fun stopTicker() {
        handler.removeCallbacks(progressTicker)
    }

    fun open(paths: List<String>, startPath: String) {
        queue = paths.ifEmpty { listOf(startPath) }
        index = queue.indexOf(startPath).coerceAtLeast(0)
        _queueItems.value = queue.map { QueueItem(it, File(it).nameWithoutExtension) }
        playCurrent()
    }

    private fun buildSong(path: String): Song {
        val file = File(path)
        var title = ""
        var artist = ""
        var album = ""
        var duration = 0L
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(path)
            title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty().trim()
            artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().trim()
            album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty().trim()
            duration = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Throwable) {
        } finally {
            runCatching { mmr.release() }
        }
        val base = file.nameWithoutExtension
        if (title.isBlank()) {
            val parts = base.split(" - ", limit = 2)
            if (parts.size == 2) {
                if (artist.isBlank()) artist = parts[0].trim()
                title = parts[1].trim()
            } else title = base
        }
        return Song(
            id = "local_" + Integer.toHexString(path.hashCode()),
            title = title, artist = artist.ifBlank { "" }, album = album,
            durationMs = duration, audioUrl = path, platform = "local"
        )
    }

    fun playAt(i: Int) {
        if (i !in queue.indices) return
        index = i
        playCurrent()
    }

    private fun playCurrent() {
        val path = queue.getOrNull(index) ?: return
        _queueIndex.value = index
        releasePlayer()
        loadJob?.cancel(); lyricJob?.cancel(); coverJob?.cancel()
        _isPlaying.value = false
        _isBuffering.value = true
        _failed.value = false
        _currentPositionMs.value = 0L
        _durationMs.value = 0L
        _lyrics.value = emptyList()
        _currentLyricIndex.value = 0
        _coverBitmap.value = null
        _palette.value = CoverPalette.Default
        loadJob = scope.launch {
            val song = withContext(Dispatchers.IO) { buildSong(path) }
            _currentSong.value = song
            if (song.durationMs > 0) _durationMs.value = song.durationMs
            startEngine(path)
            loadLyrics(song)
            loadCover(song)
        }
    }

    private fun startEngine(path: String) {
        val p: OrbitPlayer = try {
            IjkPlayerWrapper()
        } catch (_: Throwable) {
            try { SystemMediaPlayer() } catch (_: Throwable) {
                _failed.value = true; _isBuffering.value = false; return
            }
        }
        p.setOption(OrbitPlayer.OPT_CATEGORY_PLAYER, "enable-accurate-seek", 1)
        p.setOption(OrbitPlayer.OPT_CATEGORY_PLAYER, "vn", 1)
        p.setOption(OrbitPlayer.OPT_CATEGORY_FORMAT, "allowed_extensions", "ALL")
        p.setOnPreparedListener {
            if (player !== it) return@setOnPreparedListener
            prepared = true
            _durationMs.value = it.duration
            _isBuffering.value = false
            runCatching { it.start() }.onSuccess {
                _isPlaying.value = true
                startTicker()
            }.onFailure {
                _failed.value = true
                _isPlaying.value = false
                stopTicker()
            }
        }
        p.setOnCompletionListener {
            _isPlaying.value = false
            stopTicker()
            when (_playMode.value) {
                PlayMode.SINGLE_LOOP -> playCurrent()
                PlayMode.SEQUENTIAL -> if (index >= queue.lastIndex) {
                    _currentPositionMs.value = 0L
                    runCatching { player?.seekTo(0) }
                    _isPlaying.value = false
                } else skipNext()
                else -> skipNext()
            }
        }
        p.setOnErrorListener { _, _, _ ->
            prepared = false
            _failed.value = true
            _isBuffering.value = false
            _isPlaying.value = false
            stopTicker()
            true
        }
        p.setOnInfoListener { _, what, _ ->
            when (what) {
                OrbitPlayer.MEDIA_INFO_BUFFERING_START -> _isBuffering.value = true
                OrbitPlayer.MEDIA_INFO_BUFFERING_END -> _isBuffering.value = false
            }
            true
        }
        prepared = false
        player = p
        runCatching { p.dataSource = path; p.prepareAsync() }.onFailure {
            if (player === p) player = null
            runCatching { p.release() }
            _failed.value = true
            _isBuffering.value = false
            stopTicker()
        }
    }

    private fun releasePlayer() {
        stopTicker()
        prepared = false
        val p = player ?: return
        player = null
        runCatching {
            p.setOnPreparedListener(null); p.setOnCompletionListener(null)
            p.setOnErrorListener(null); p.setOnInfoListener(null)
        }
        Thread { runCatching { p.release() } }.start()
    }

    fun togglePlayPause() {
        val p = player ?: return
        if (!prepared || _failed.value) return
        if (_isPlaying.value) {
            runCatching { p.pause() }
            _isPlaying.value = false
            stopTicker()
        } else {
            runCatching { p.start() }.onSuccess {
                _isPlaying.value = true
                startTicker()
            }
        }
    }

    fun seekTo(ms: Long) {
        val p = player ?: return
        if (!prepared || _failed.value) return
        val target = ms.coerceAtLeast(0L)
        runCatching { p.seekTo(target) }
        _currentPositionMs.value = target
        updateLyricIndex(target)
    }

    fun skipNext() {
        if (queue.isEmpty()) return
        index = when (_playMode.value) {
            PlayMode.SHUFFLE -> if (queue.size > 1) (queue.indices - index).random() else 0
            else -> (index + 1) % queue.size
        }
        playCurrent()
    }

    fun skipPrevious() {
        if (queue.isEmpty()) return
        if (_currentPositionMs.value > 4000) { seekTo(0); return }
        index = (index - 1 + queue.size) % queue.size
        playCurrent()
    }

    fun togglePlayMode() {
        val all = PlayMode.values()
        setPlayMode(all[(_playMode.value.ordinal + 1) % all.size])
    }

    fun setPlayMode(mode: PlayMode) {
        _playMode.value = mode
        modePrefs.edit().putString("play_mode", mode.name).apply()
    }

    private fun loadLyrics(song: Song) {
        lyricJob = scope.launch(Dispatchers.IO) {
            fun publish(list: List<LyricLine>) {
                scope.launch {
                    if (_currentSong.value?.id == song.id) { _lyrics.value = list; _currentLyricIndex.value = 0 }
                }
            }
            val cached = LyricCacheManager.loadLyric(context, song)
            if (!cached.isNullOrEmpty()) {
                publish(cached)
                if (LyricCacheManager.hasTtmlWords(cached)) return@launch
            }
            if (cached.isNullOrEmpty()) sidecarLyrics(song)?.let { publish(it); return@launch }
            val match = findOnline(song) ?: return@launch
            val list = TtmlLyricApi.fetchLyric(match.id)
            if (list.isNotEmpty() && (cached.isNullOrEmpty() || LyricCacheManager.hasTtmlWords(list))) {
                LyricCacheManager.saveLyric(context, song, list)
                publish(list)
            }
        }
    }

    private fun sidecarLyrics(song: Song): List<LyricLine>? {
        val audio = File(song.audioUrl ?: return null)
        val dir = audio.parentFile ?: return null
        for (ext in listOf("ttml", "xml", "lrc")) {
            val f = File(dir, audio.nameWithoutExtension + "." + ext)
            if (!f.isFile || f.length() > 2L * 1024 * 1024) continue
            val text = runCatching { f.readText() }.getOrNull() ?: continue
            val list = if (text.contains("<tt", ignoreCase = true)) TtmlLyricApi.parseTtml(text) else TtmlLyricApi.parseLrc(text)
            if (list.isNotEmpty()) return list
        }
        return null
    }

    private var matchCache: Pair<String, Song?>? = null

    private suspend fun findOnline(song: Song): Song? {
        matchCache?.let { if (it.first == song.id) return it.second }
        val clean = LyricCacheManager.cleanTitle(song.title)
        val query = listOf(song.artist.takeIf { it.isNotBlank() }, clean.ifBlank { song.title })
            .filterNotNull().joinToString(" ")
        val results = MusicApi.search(query, MusicPlatform.NETEASE, page = 1, limit = 10).getOrNull().orEmpty()
            .ifEmpty { MusicApi.search(clean.ifBlank { song.title }, MusicPlatform.NETEASE, page = 1, limit = 10).getOrNull().orEmpty() }
        fun norm(s: String) = s.lowercase().replace(Regex("[\\s\\p{Punct}（）【】《》·、，。]"), "")
        val t = norm(clean.ifBlank { song.title })
        val best = results.maxByOrNull { r ->
            val rt = norm(r.title)
            var score = 0
            if (rt == t) score += 10 else if (rt.contains(t) || t.contains(rt)) score += 5
            if (song.artist.isNotBlank() && norm(r.artist).contains(norm(song.artist).take(6))) score += 4
            if (song.durationMs > 0 && kotlin.math.abs(r.durationMs - song.durationMs) < 5000) score += 4
            score
        }
        matchCache = song.id to best
        return best
    }

    private fun loadCover(song: Song) {
        coverJob = scope.launch(Dispatchers.IO) {
            var bmp = CoverCacheManager.loadCover(context, song, targetSizePx = 360)
            if (bmp == null) {
                findOnline(song)?.let { m ->
                    if (!m.coverUrl.isNullOrBlank()) {
                        song.coverUrl = m.coverUrl
                        bmp = CoverCacheManager.loadCover(context, song, targetSizePx = 360)
                    }
                }
            }
            val b = bmp
            val pal = CoverPalette.from(b)
            withContext(Dispatchers.Main) {
                if (_currentSong.value?.id == song.id) { _coverBitmap.value = b; _palette.value = pal }
            }
        }
    }

    fun applyCustomLyrics(song: Song, customLyrics: List<LyricLine>) {
        if (customLyrics.isEmpty()) return
        LyricCacheManager.saveLyric(context, song, customLyrics)
        _lyrics.value = customLyrics
        _currentLyricIndex.value = 0
    }

    private fun updateLyricIndex(currentMs: Long) {
        val list = _lyrics.value
        if (list.isEmpty()) return
        var idx = 0
        for (i in list.indices) { if (currentMs >= list[i].timeMs) idx = i else break }
        if (idx != _currentLyricIndex.value) _currentLyricIndex.value = idx
    }

    fun release() {
        handler.removeCallbacks(progressTicker)
        releasePlayer()
        scope.cancel()
    }
}
