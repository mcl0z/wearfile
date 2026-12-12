package com.wearfile.mcl.music

import android.content.Context
import android.content.SharedPreferences

import com.wearfile.mcl.music.DEFAULT_MUSIC_SOURCES
import com.wearfile.mcl.music.MusicSourceItem
import org.json.JSONArray
import org.json.JSONObject

class AppSettings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("emusic_lite_prefs", Context.MODE_PRIVATE)

    companion object {
        const val SHAPE_ROUND = "round"
        const val SHAPE_SQUARE = "square"
        const val HOME_VIEW_LIST = "list"
        const val HOME_VIEW_COVERFLOW = "coverflow"
    }

    fun initShapeIfNeeded(isRound: Boolean) {
        if (!prefs.contains("screen_shape")) screenShape = if (isRound) SHAPE_ROUND else SHAPE_SQUARE
    }

    var homeViewMode: String
        get() {
            val v = prefs.getString("home_view_mode", HOME_VIEW_COVERFLOW) ?: HOME_VIEW_COVERFLOW
            return if (v == "wheel") HOME_VIEW_COVERFLOW else v
        }
        set(value) = prefs.edit().putString("home_view_mode", value).apply()

    var screenShape: String
        get() = prefs.getString("screen_shape", SHAPE_ROUND) ?: SHAPE_ROUND
        set(value) = prefs.edit().putString("screen_shape", value).apply()

    var paddingTop: Int
        get() = prefs.getInt("padding_top", if (screenShape == SHAPE_ROUND) 24 else 10)
        set(value) = prefs.edit().putInt("padding_top", value).apply()

    var paddingBottom: Int
        get() = prefs.getInt("padding_bottom", if (screenShape == SHAPE_ROUND) 24 else 10)
        set(value) = prefs.edit().putInt("padding_bottom", value).apply()

    var paddingLeft: Int
        get() = prefs.getInt("padding_left", if (screenShape == SHAPE_ROUND) 20 else 12)
        set(value) = prefs.edit().putInt("padding_left", value).apply()

    var paddingRight: Int
        get() = prefs.getInt("padding_right", if (screenShape == SHAPE_ROUND) 20 else 12)
        set(value) = prefs.edit().putInt("padding_right", value).apply()

    var dpiScale: Float
        get() = prefs.getFloat("dpi_scale", 1.0f)
        set(value) = prefs.edit().putFloat("dpi_scale", value).apply()

    var isHapticEnabled: Boolean
        get() = prefs.getBoolean("is_haptic_enabled", true)
        set(value) = prefs.edit().putBoolean("is_haptic_enabled", value).apply()

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", false)
        set(value) = prefs.edit().putBoolean("keep_screen_on", value).apply()

    var lyricFontSize: Float
        get() = prefs.getFloat("lyric_font_size", 14f)
        set(value) = prefs.edit().putFloat("lyric_font_size", value).apply()

    var lyricLineSpacing: Float
        get() = prefs.getFloat("lyric_line_spacing", 54f)
        set(value) = prefs.edit().putFloat("lyric_line_spacing", value).apply()

    var ambientMotionIntensity: Float
        get() = prefs.getFloat("ambient_intensity", 0.45f)
        set(value) = prefs.edit().putFloat("ambient_intensity", value).apply()

    var audioQuality: String
        get() = prefs.getString("audio_quality", "320k") ?: "320k"
        set(value) = prefs.edit().putString("audio_quality", value).apply()

    var crossfadeDurationSec: Int
        get() = prefs.getInt("crossfade_duration_sec", 4)
        set(value) = prefs.edit().putInt("crossfade_duration_sec", value).apply()

    val isCrossfadeEnabled: Boolean
        get() = crossfadeDurationSec > 0

    var hasSelectedShape: Boolean
        get() = prefs.getBoolean("has_selected_shape", false)
        set(value) = prefs.edit().putBoolean("has_selected_shape", value).apply()

    var hasShownTrialWelcome: Boolean
        get() = prefs.getBoolean("has_shown_trial_welcome", false)
        set(value) = prefs.edit().putBoolean("has_shown_trial_welcome", value).apply()

    var lastSongId: String
        get() = prefs.getString("last_song_id", "") ?: ""
        set(value) = prefs.edit().putString("last_song_id", value).apply()

    var lastProgressMs: Long
        get() = prefs.getLong("last_progress_ms", 0L)
        set(value) = prefs.edit().putLong("last_progress_ms", value).apply()

    var lastSelectedPlaylistId: String
        get() = prefs.getString("last_selected_playlist_id", "") ?: ""
        set(value) = prefs.edit().putString("last_selected_playlist_id", value).apply()

    var lastCoverFlowIndex: Int
        get() = prefs.getInt("last_cover_flow_index", 0)
        set(value) = prefs.edit().putInt("last_cover_flow_index", value).apply()

    var biliCookie: String
        get() = prefs.getString("bili_cookie", "") ?: ""
        set(value) = prefs.edit().putString("bili_cookie", value).apply()

    var biliMid: String
        get() = prefs.getString("bili_mid", "") ?: ""
        set(value) = prefs.edit().putString("bili_mid", value).apply()

    var biliName: String
        get() = prefs.getString("bili_name", "") ?: ""
        set(value) = prefs.edit().putString("bili_name", value).apply()

    var biliFace: String
        get() = prefs.getString("bili_face", "") ?: ""
        set(value) = prefs.edit().putString("bili_face", value).apply()

    val isBiliLoggedIn: Boolean
        get() = biliCookie.isNotBlank() && biliCookie.contains("SESSDATA")

    var neteaseCookie: String
        get() = prefs.getString("netease_cookie", "") ?: ""
        set(value) = prefs.edit().putString("netease_cookie", value).apply()

    var neteaseUid: String
        get() = prefs.getString("netease_uid", "") ?: ""
        set(value) = prefs.edit().putString("netease_uid", value).apply()

    var neteaseNickname: String
        get() = prefs.getString("netease_nickname", "") ?: ""
        set(value) = prefs.edit().putString("netease_nickname", value).apply()

    var neteaseAvatar: String
        get() = prefs.getString("netease_avatar", "") ?: ""
        set(value) = prefs.edit().putString("netease_avatar", value).apply()

    val isNeteaseLoggedIn: Boolean
        get() = neteaseCookie.isNotBlank() && (neteaseCookie.contains("MUSIC_U") || neteaseCookie.contains("__csrf") || neteaseCookie.contains("MUSIC_A"))

    fun clearNeteaseLogin() {
        neteaseCookie = ""
        neteaseUid = ""
        neteaseNickname = ""
        neteaseAvatar = ""
    }

    var lxApiUrl: String
        get() = prefs.getString("lx_api_url", "") ?: ""
        set(value) = prefs.edit().putString("lx_api_url", value.trim()).apply()

    var activeSourceId: String
        get() = prefs.getString("active_source_id", "huibq") ?: "huibq"
        set(value) = prefs.edit().putString("active_source_id", value).apply()

    fun getMusicSources(): List<MusicSourceItem> {
        val jsonStr = prefs.getString("music_sources_json", "") ?: ""
        if (jsonStr.isBlank()) {
            return DEFAULT_MUSIC_SOURCES
        }
        return try {
            val jsonArr = JSONArray(jsonStr)
            val list = mutableListOf<MusicSourceItem>()
            for (i in 0 until jsonArr.length()) {
                val obj = jsonArr.optJSONObject(i) ?: continue
                list.add(
                    MusicSourceItem(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        url = obj.getString("url"),
                        type = obj.optString("type", "lx"),
                        isEnabled = obj.optBoolean("isEnabled", true),
                        isBuiltIn = obj.optBoolean("isBuiltIn", false)
                    )
                )
            }
            val existingIds = list.map { it.id }.toSet()
            val result = list.toMutableList()
            for (defaultSource in DEFAULT_MUSIC_SOURCES) {
                if (defaultSource.id !in existingIds) {
                    result.add(defaultSource)
                }
            }
            result
        } catch (_: Exception) {
            DEFAULT_MUSIC_SOURCES
        }
    }

    fun saveMusicSources(sources: List<MusicSourceItem>) {
        val jsonArr = JSONArray()
        for (s in sources) {
            val obj = JSONObject().apply {
                put("id", s.id)
                put("name", s.name)
                put("url", s.url)
                put("type", s.type)
                put("isEnabled", s.isEnabled)
                put("isBuiltIn", s.isBuiltIn)
            }
            jsonArr.put(obj)
        }
        prefs.edit().putString("music_sources_json", jsonArr.toString()).apply()
    }

    fun addCustomSource(name: String, url: String) {
        val current = getMusicSources().toMutableList()
        val newId = "custom_${System.currentTimeMillis()}"
        current.add(0, MusicSourceItem(id = newId, name = name, url = url, type = "lx", isEnabled = true, isBuiltIn = false))
        saveMusicSources(current)
    }

    fun removeCustomSource(id: String) {
        val current = getMusicSources().filterNot { it.id == id && !it.isBuiltIn }
        saveMusicSources(current)
    }

    fun toggleSourceEnabled(id: String) {
        val current = getMusicSources().map {
            if (it.id == id) it.copy(isEnabled = !it.isEnabled) else it
        }
        saveMusicSources(current)
    }

    var lastAckNoticeId: Int
        get() = prefs.getInt("last_ack_notice_id", 0)
        set(value) = prefs.edit().putInt("last_ack_notice_id", value).apply()

    var updateIgnoreUntil: Long
        get() = prefs.getLong("update_ignore_until", 0L)
        set(value) = prefs.edit().putLong("update_ignore_until", value).apply()

    var updateSkipVersionCode: Int
        get() = prefs.getInt("update_skip_version_code", 0)
        set(value) = prefs.edit().putInt("update_skip_version_code", value).apply()

    fun shouldShowNoticeOnLaunch(noticeId: Int): Boolean {
        return noticeId > lastAckNoticeId
    }

    fun acknowledgeNotice(noticeId: Int) {
        lastAckNoticeId = noticeId
    }

    fun shouldShowUpdateOnLaunch(latestVersionCode: Int, isForce: Boolean): Boolean {
        if (isForce) return true
        val now = System.currentTimeMillis()
        if (now < updateIgnoreUntil) return false
        if (latestVersionCode <= updateSkipVersionCode) return false
        return true
    }

    fun ignoreUpdateForOneDay() {
        updateIgnoreUntil = System.currentTimeMillis() + 24 * 60 * 60 * 1000L
    }

    fun skipCurrentVersion(versionCode: Int) {
        updateSkipVersionCode = versionCode
    }

    var hasCompletedSwipeMenuGuide: Boolean
        get() = prefs.getBoolean("has_completed_swipe_menu_guide", false)
        set(value) = prefs.edit().putBoolean("has_completed_swipe_menu_guide", value).apply()
}
