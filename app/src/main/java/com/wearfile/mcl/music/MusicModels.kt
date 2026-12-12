package com.wearfile.mcl.music

data class TimedWord(
    val text: String,
    val startTimeMs: Long,
    val endTimeMs: Long
) {
    val startTime: Long get() = startTimeMs
    val endTime: Long get() = endTimeMs
}

data class LyricLine(
    val startTimeMs: Long,
    val endTimeMs: Long = startTimeMs,
    val text: String,
    val translation: String? = null,
    val timedWords: List<TimedWord>? = null
) {
    val timeMs: Long get() = startTimeMs
}

enum class PlayMode(val label: String) {
    SEQUENTIAL("顺序播放"),
    LIST_LOOP("列表循环"),
    SINGLE_LOOP("单曲循环"),
    SHUFFLE("随机播放")
}

enum class SleepTimerMode(val label: String, val minutes: Int) {
    OFF("关闭", 0),
    MIN_15("15分钟", 15),
    MIN_30("30分钟", 30),
    MIN_45("45分钟", 45),
    MIN_60("60分钟", 60),
    FINISH_SONG("播完本曲", -1)
}

enum class MusicPlatform(val title: String) {
    NETEASE("网易云"),
    BILIBILI("哔哩哔哩")
}

data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 180000L,
    var coverUrl: String? = null,
    var audioUrl: String? = null,
    val platform: String = "netease"
)

data class MusicSourceItem(
    val id: String,
    val name: String,
    val url: String,
    val type: String = "lx",
    val isEnabled: Boolean = true,
    val isBuiltIn: Boolean = true
)

val DEFAULT_MUSIC_SOURCES = listOf(
    MusicSourceItem("huibq", "Huibq (LX 在线云源)", "https://lxmusicapi.onrender.com", type = "lx", isEnabled = true, isBuiltIn = true),
    MusicSourceItem("meting", "Meting (开源解析通道)", "https://api.injahow.cn/meting/", type = "meting", isEnabled = true, isBuiltIn = true),
    MusicSourceItem("gdstudio", "GD Studio (高品质多线)", "https://music-api.gdstudio.xyz/api.php", type = "gdstudio", isEnabled = true, isBuiltIn = true),
    MusicSourceItem("suyin", "溯音 (网易云多线源)", "https://oiapi.net/api/Music_163", type = "suyin", isEnabled = true, isBuiltIn = true),
    MusicSourceItem("migu", "咪咕 (全网版权备用)", "https://api.injahow.net/meting/", type = "migu", isEnabled = true, isBuiltIn = true),
    MusicSourceItem("official", "网易云官方 (直连通道)", "https://music.163.com/", type = "official", isEnabled = true, isBuiltIn = true)
)

