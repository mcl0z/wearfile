package com.wearfile.mcl.reader

import android.content.Context
import android.content.SharedPreferences

data class HomeItemConfig(
    val id: String,
    val title: String,
    val visible: Boolean = true
)

enum class FontSize(val sp: Int, val label: String) {
    SMALL(16, "小"),
    MEDIUM(20, "中"),
    LARGE(24, "大"),
    XLARGE(28, "特大");

    companion object {
        fun fromOrdinal(ordinal: Int) = entries.getOrElse(ordinal) { MEDIUM }
    }
}

enum class LineSpacing(val ratio: Float, val label: String) {
    COMPACT(1.6f, "紧凑"),
    NORMAL(2.0f, "标准"),
    COMFORTABLE(2.5f, "舒适");

    companion object {
        fun fromOrdinal(ordinal: Int) = entries.getOrElse(ordinal) { NORMAL }
    }
}

enum class ThemeMode(val label: String) {
    DARK("深色"),
    LIGHT("浅色"),
    SYSTEM("跟随系统");

    companion object {
        fun fromOrdinal(ordinal: Int) = entries.getOrElse(ordinal) { DARK }
    }
}

enum class AppThemeColor(
    val label: String,
    val accentColor: Long,
    val accentDimColor: Long,
    val previewColor: Long
) {
    GOLD("金色", 0xFFE2B86A, 0xFF4A3820, 0xFFE2B86A),
    EMERALD("绿色", 0xFF76B97A, 0xFF223E25, 0xFF76B97A),
    OCEAN("蓝色", 0xFF64B5F6, 0xFF1B354F, 0xFF64B5F6),
    CRIMSON("红色", 0xFFE57373, 0xFF4F2424, 0xFFE57373),
    SILVER("灰色", 0xFFD8DDE3, 0xFF353A42, 0xFFD8DDE3),
    VIOLET("紫色", 0xFFC084FC, 0xFF3B2354, 0xFFC084FC);

    companion object {
        fun fromOrdinal(ordinal: Int) = entries.getOrElse(ordinal) { OCEAN }
    }
}

enum class ReaderBgTheme(
    val label: String,
    val bgColor: Long,
    val textColor: Long,
    val separatorColor: Long
) {
    BLACK("纯黑", 0xFF000000, 0xFFE0E0E0, 0xFF222222),
    DARK("深色", 0xFF1C1B1F, 0xFFE6E1E5, 0xFF49454F),
    LIGHT("浅色", 0xFFFFFBFE, 0xFF1C1B1F, 0xFFCAC4D0),
    PARCHMENT("羊皮纸", 0xFFC8B896, 0xFF2E1E0E, 0xFF9E8E6E);

    companion object {
        fun fromOrdinal(ordinal: Int) = entries.getOrElse(ordinal) { BLACK }
    }
}

enum class ReaderFont(val label: String, val fontName: String) {
    DEFAULT("默认", ""),
    SERIF("宋体", "serif"),
    MONOSPACE("等宽", "monospace");

    companion object {
        fun fromOrdinal(ordinal: Int) = entries.getOrElse(ordinal) { DEFAULT }
    }
}

enum class ReaderFontColor(val label: String, val color: Long) {
    WHITE("白色", 0xFFFFFFFF),
    BLACK("黑色", 0xFF000000),
    CUSTOM("自定义", 0x0);

    companion object {
        fun fromOrdinal(ordinal: Int) = entries.getOrElse(ordinal) { WHITE }
    }
}

enum class TextReaderMode(val label: String, val subtitle: String) {
    SCROLL("滚动", "上下连续阅读"),
    PAGED("翻页", "左右轻点/滑动翻页");

    companion object {
        fun fromOrdinal(ordinal: Int) = entries.getOrElse(ordinal) { SCROLL }
    }
}

enum class ReaderRotaryMode(val label: String, val subtitle: String) {
    LINEAR("平滑滚动", "3.5x 经典逻辑，转多少走多少"),
    SYSTEM("系统滚轮", "使用主页同款逻辑");

    companion object {
        fun fromOrdinal(ordinal: Int) = entries.getOrElse(ordinal) { LINEAR }
    }
}

object SettingsManager {
    private const val PREF_NAME = "app_settings"
    private const val KEY_FONT_SIZE = "font_size"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_LINE_SPACING = "line_spacing"
    private const val KEY_AUTO_RESUME = "auto_resume"
    private const val KEY_AUTO_READ = "auto_read"
    private const val KEY_SHOW_BOOK_PROGRESS = "show_book_progress"
    private const val KEY_AUTO_READ_INTERVAL = "auto_read_interval"
    private const val KEY_AUTO_READ_SCROLL_DISTANCE = "auto_read_scroll_distance"
    private const val KEY_TEXT_READER_MODE = "text_reader_mode"
    private const val KEY_READER_ROTARY_MODE = "reader_rotary_mode"
    private const val KEY_READER_ROTARY_SENSITIVITY = "reader_rotary_sensitivity"
    private const val KEY_MANGA_PAN_SENSITIVITY = "manga_pan_sensitivity"
    private const val KEY_READER_BG_THEME = "reader_bg_theme"
    private const val KEY_READER_FONT = "reader_font"
    private const val KEY_READER_FONT_COLOR = "reader_font_color"
    private const val KEY_READER_CUSTOM_COLOR = "reader_custom_color"
    private const val KEY_READER_FONT_SIZE_SP = "reader_font_size_sp"
    private const val KEY_READER_LINE_SPACING_RATIO = "reader_line_spacing_ratio"
    private const val KEY_DISABLE_PAGE_ANIM = "disable_page_anim"
    private const val KEY_CONTINUOUS_SCROLL = "continuous_scroll"
    private const val KEY_TTS_RATE = "tts_rate"
    private const val KEY_TTS_PITCH = "tts_pitch"
    private const val KEY_USE_LOCAL_TTS = "use_local_tts"
    private const val KEY_TTS_ENGINE = "tts_engine"
    private const val KEY_SHERPA_MODEL_TYPE = "sherpa_model_type"
    private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
    private const val KEY_DOWNLOAD_KEEP_SCREEN_ON = "download_keep_screen_on"
    private const val KEY_READER_BRIGHTNESS = "reader_brightness"
    private const val KEY_READER_LETTER_SPACING = "reader_letter_spacing"
    private const val KEY_XIAOMI_ROTARY_COMPAT = "xiaomi_rotary_compat"
    private const val KEY_READER_ROTARY_HAPTIC = "reader_rotary_haptic"
    private const val KEY_SHOW_TIME = "show_time"
    private const val KEY_THEME_COLOR = "theme_color"
    private const val KEY_UI_SCALE = "ui_scale"
    private const val KEY_SCALE_SETUP_COMPLETED = "scale_setup_completed"
    private const val KEY_FISHEYE_EFFECT = "fisheye_effect"
    private const val KEY_HOME_CONTENT_SOURCE = "home_content_source"
    private const val KEY_HOME_STYLE = "home_style"
    private const val KEY_HOME_RESUME_READ = "home_resume_read_visible"
    private const val KEY_HOME_RESUME_LISTEN = "home_resume_listen_visible"
    private const val KEY_VOLUME_KEY_PAGE = "volume_key_page"
    private const val KEY_TAP_PAGE = "tap_page"
    private const val KEY_LIBRARY_IMMERSIVE_COVER = "library_immersive_cover"
    private const val KEY_FAKE_WATCHFACE_ENABLED = "fake_watchface_enabled"
    private const val KEY_QQREADER_ORG = "qqreader_org"
    private const val KEY_QQREADER_SESSION_ID = "qqreader_session_id"
    private const val DEFAULT_QQREADER_ORG = "zggjtsg"
    private const val DEFAULT_QQREADER_SESSION_ID = "F973A25A78197090B3B61ABB7EA941E1"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun getFontSize(context: Context) =
        FontSize.fromOrdinal(prefs(context).getInt(KEY_FONT_SIZE, FontSize.MEDIUM.ordinal))

    fun setFontSize(context: Context, size: FontSize) =
        prefs(context).edit().putInt(KEY_FONT_SIZE, size.ordinal).apply()

    fun getThemeMode(context: Context) =
        ThemeMode.fromOrdinal(prefs(context).getInt(KEY_THEME_MODE, ThemeMode.DARK.ordinal))

    fun setThemeMode(context: Context, mode: ThemeMode) =
        prefs(context).edit().putInt(KEY_THEME_MODE, mode.ordinal).apply()

    val themeColorState = androidx.compose.runtime.mutableStateOf(AppThemeColor.OCEAN)

    fun getThemeColor(context: Context): AppThemeColor {
        val p = prefs(context)
        if (!p.contains(KEY_THEME_COLOR)) {
            return AppThemeColor.OCEAN
        }
        return AppThemeColor.fromOrdinal(p.getInt(KEY_THEME_COLOR, AppThemeColor.OCEAN.ordinal))
    }

    fun setThemeColor(context: Context, color: AppThemeColor) {
        themeColorState.value = color
        prefs(context).edit().putInt(KEY_THEME_COLOR, color.ordinal).apply()
    }

    fun getLineSpacing(context: Context) =
        LineSpacing.fromOrdinal(prefs(context).getInt(KEY_LINE_SPACING, LineSpacing.NORMAL.ordinal))

    fun setLineSpacing(context: Context, spacing: LineSpacing) =
        prefs(context).edit().putInt(KEY_LINE_SPACING, spacing.ordinal).apply()

    fun getAutoResume(context: Context) =
        prefs(context).getBoolean(KEY_AUTO_RESUME, false)

    fun setAutoResume(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_AUTO_RESUME, enabled).apply()

    fun getAutoRead(context: Context) =
        prefs(context).getBoolean(KEY_AUTO_READ, false)

    fun setAutoRead(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_AUTO_READ, enabled).apply()

    fun getShowBookProgress(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_BOOK_PROGRESS, false)

    fun setShowBookProgress(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_SHOW_BOOK_PROGRESS, enabled).apply()

    fun getAutoReadInterval(context: Context): Int =
        prefs(context).getInt(KEY_AUTO_READ_INTERVAL, 4)

    fun setAutoReadInterval(context: Context, seconds: Int) =
        prefs(context).edit().putInt(KEY_AUTO_READ_INTERVAL, seconds).apply()

    fun getAutoReadScrollDistance(context: Context): Int =
        prefs(context).getInt(KEY_AUTO_READ_SCROLL_DISTANCE, 100)

    fun setAutoReadScrollDistance(context: Context, dp: Int) =
        prefs(context).edit().putInt(KEY_AUTO_READ_SCROLL_DISTANCE, dp).apply()

    fun getTextReaderMode(context: Context): TextReaderMode =
        TextReaderMode.fromOrdinal(prefs(context).getInt(KEY_TEXT_READER_MODE, TextReaderMode.SCROLL.ordinal))

    fun setTextReaderMode(context: Context, mode: TextReaderMode) =
        prefs(context).edit().putInt(KEY_TEXT_READER_MODE, mode.ordinal).apply()

    fun getReaderRotaryMode(context: Context): ReaderRotaryMode =
        ReaderRotaryMode.fromOrdinal(prefs(context).getInt(KEY_READER_ROTARY_MODE, ReaderRotaryMode.LINEAR.ordinal))

    fun setReaderRotaryMode(context: Context, mode: ReaderRotaryMode) {
        readerRotaryModeState.value = mode
        prefs(context).edit().putInt(KEY_READER_ROTARY_MODE, mode.ordinal).apply()
    }

    val rotarySensitivityState = androidx.compose.runtime.mutableIntStateOf(100)
    val readerRotaryModeState = androidx.compose.runtime.mutableStateOf(ReaderRotaryMode.LINEAR)

    val mangaPanSensitivityState = androidx.compose.runtime.mutableIntStateOf(100)

    fun getMangaPanSensitivity(context: Context): Int =
        prefs(context).getInt(KEY_MANGA_PAN_SENSITIVITY, 100).coerceIn(40, 300)

    fun setMangaPanSensitivity(context: Context, percent: Int) {
        val clamped = percent.coerceIn(40, 300)
        mangaPanSensitivityState.intValue = clamped
        prefs(context).edit().putInt(KEY_MANGA_PAN_SENSITIVITY, clamped).apply()
    }

    fun getReaderRotarySensitivity(context: Context): Int =
        prefs(context).getInt(KEY_READER_ROTARY_SENSITIVITY, 100).coerceIn(10, 400)

    fun setReaderRotarySensitivity(context: Context, percent: Int) {
        val clamped = percent.coerceIn(10, 400)
        rotarySensitivityState.intValue = clamped
        prefs(context).edit().putInt(KEY_READER_ROTARY_SENSITIVITY, clamped).apply()
    }

    fun getXiaomiRotaryCompat(context: Context): Boolean =
        prefs(context).getBoolean(KEY_XIAOMI_ROTARY_COMPAT, false)

    fun setXiaomiRotaryCompat(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_XIAOMI_ROTARY_COMPAT, enabled).apply()

    fun getReaderRotaryHaptic(context: Context): Boolean =
        prefs(context).getBoolean(KEY_READER_ROTARY_HAPTIC, true)

    fun setReaderRotaryHaptic(context: Context, enabled: Boolean) {
        rotaryHapticState.value = enabled
        prefs(context).edit().putBoolean(KEY_READER_ROTARY_HAPTIC, enabled).apply()
    }

    val showTimeState = androidx.compose.runtime.mutableStateOf(true)
    val uiScaleState = androidx.compose.runtime.mutableFloatStateOf(1.0f)
    val downloadKeepScreenOnState = androidx.compose.runtime.mutableStateOf(true)
    val fisheyeEffectState = androidx.compose.runtime.mutableStateOf(true)
    val homeResumeReadVisibleState = androidx.compose.runtime.mutableStateOf(true)
    val homeResumeListenVisibleState = androidx.compose.runtime.mutableStateOf(true)
    val volumeKeyPageState = androidx.compose.runtime.mutableStateOf(false)
    val rotaryHapticState = androidx.compose.runtime.mutableStateOf(true)
    val tapPageState = androidx.compose.runtime.mutableStateOf(true)
    val libraryImmersiveCoverState = androidx.compose.runtime.mutableStateOf(false)
    val fakeWatchfaceState = androidx.compose.runtime.mutableStateOf(true)

    val DEFAULT_HOME_ITEMS = listOf(
        HomeItemConfig("resume_listen", "继续听书", true),
        HomeItemConfig("resume_read", "继续阅读", true),
        HomeItemConfig("library", "我的书架", true),
        HomeItemConfig("square", "书荒广场", true),
        HomeItemConfig("search", "搜索小说", true),
        HomeItemConfig("history", "阅读历史", true),
        HomeItemConfig("download", "下载管理", true),
        HomeItemConfig("account", "账号", true),
        HomeItemConfig("settings", "系统设置", true)
    )
    val homeItemsState = androidx.compose.runtime.mutableStateOf(DEFAULT_HOME_ITEMS)

    const val HOME_CONTENT_RECENT = "recent"
    const val HOME_CONTENT_SHELF = "shelf"
    const val HOME_CONTENT_HISTORY = "history"
    val homeContentSourceState = androidx.compose.runtime.mutableStateOf(HOME_CONTENT_RECENT)

    const val HOME_STYLE_IMMERSIVE = "immersive"
    const val HOME_STYLE_CLASSIC = "classic"
    const val HOME_STYLE_M3 = "m3"
    private const val KEY_HOME_STYLE_M3_DONE = "home_style_m3_migrated"
    val homeStyleState = androidx.compose.runtime.mutableStateOf(HOME_STYLE_M3)

    fun init(context: Context) {
        showTimeState.value = getShowTime(context)
        uiScaleState.floatValue = getUiScale(context)
        themeColorState.value = getThemeColor(context)
        downloadKeepScreenOnState.value = getDownloadKeepScreenOn(context)
        fisheyeEffectState.value = getFisheyeEffect(context)
        homeResumeReadVisibleState.value = getHomeResumeReadVisible(context)
        homeResumeListenVisibleState.value = getHomeResumeListenVisible(context)
        volumeKeyPageState.value = getVolumeKeyPage(context)
        rotaryHapticState.value = getReaderRotaryHaptic(context)
        readerRotaryModeState.value = getReaderRotaryMode(context)
        rotarySensitivityState.intValue = getReaderRotarySensitivity(context)
        mangaPanSensitivityState.intValue = getMangaPanSensitivity(context)
        tapPageState.value = getTapPage(context)
        libraryImmersiveCoverState.value = getLibraryImmersiveCover(context)
        fakeWatchfaceState.value = getFakeWatchfaceEnabled(context)
        homeItemsState.value = getHomeItems(context)
        homeContentSourceState.value = getHomeContentSource(context)
        homeStyleState.value = getHomeStyle(context)
    }

    fun getHomeStyle(context: Context): String {
        val p = prefs(context)
        if (!p.getBoolean(KEY_HOME_STYLE_M3_DONE, false)) {
            p.edit().putString(KEY_HOME_STYLE, HOME_STYLE_M3).putBoolean(KEY_HOME_STYLE_M3_DONE, true).apply()
            return HOME_STYLE_M3
        }
        val saved = p.getString(KEY_HOME_STYLE, null)
        if (saved == null || saved == HOME_STYLE_CLASSIC) {
            p.edit().putString(KEY_HOME_STYLE, HOME_STYLE_M3).apply()
            return HOME_STYLE_M3
        }
        return saved
    }

    private fun looksLikeExistingUser(context: Context): Boolean = try {
        LocalLibrary.getBooks(context).isNotEmpty() ||
            prefs(context).getString("reading_progress_books", null)?.isNotBlank() == true
    } catch (_: Throwable) {
        false
    }

    fun setHomeStyle(context: Context, value: String) {
        homeStyleState.value = value
        prefs(context).edit().putString(KEY_HOME_STYLE, value).apply()
    }

    fun getHomeContentSource(context: Context): String =
        prefs(context).getString(KEY_HOME_CONTENT_SOURCE, HOME_CONTENT_RECENT) ?: HOME_CONTENT_RECENT

    fun setHomeContentSource(context: Context, value: String) {
        homeContentSourceState.value = value
        prefs(context).edit().putString(KEY_HOME_CONTENT_SOURCE, value).apply()
    }

    fun getLibraryImmersiveCover(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LIBRARY_IMMERSIVE_COVER, false)

    fun setLibraryImmersiveCover(context: Context, enabled: Boolean) {
        libraryImmersiveCoverState.value = enabled
        prefs(context).edit().putBoolean(KEY_LIBRARY_IMMERSIVE_COVER, enabled).apply()
    }

    fun getTapPage(context: Context): Boolean =
        prefs(context).getBoolean(KEY_TAP_PAGE, true)

    fun setTapPage(context: Context, enabled: Boolean) {
        tapPageState.value = enabled
        prefs(context).edit().putBoolean(KEY_TAP_PAGE, enabled).apply()
    }

    fun getVolumeKeyPage(context: Context): Boolean =
        prefs(context).getBoolean(KEY_VOLUME_KEY_PAGE, false)

    fun setVolumeKeyPage(context: Context, enabled: Boolean) {
        volumeKeyPageState.value = enabled
        prefs(context).edit().putBoolean(KEY_VOLUME_KEY_PAGE, enabled).apply()
    }

    fun getHomeResumeReadVisible(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HOME_RESUME_READ, true)

    fun setHomeResumeReadVisible(context: Context, enabled: Boolean) {
        homeResumeReadVisibleState.value = enabled
        prefs(context).edit().putBoolean(KEY_HOME_RESUME_READ, enabled).apply()
    }

    fun getHomeResumeListenVisible(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HOME_RESUME_LISTEN, true)

    fun setHomeResumeListenVisible(context: Context, enabled: Boolean) {
        homeResumeListenVisibleState.value = enabled
        prefs(context).edit().putBoolean(KEY_HOME_RESUME_LISTEN, enabled).apply()
    }

    private const val KEY_HOME_ITEMS_CONFIG = "home_items_config_json"

    fun getHomeItems(context: Context): List<HomeItemConfig> {
        val raw = prefs(context).getString(KEY_HOME_ITEMS_CONFIG, null)
        if (raw.isNullOrBlank()) return DEFAULT_HOME_ITEMS
        return try {
            val arr = org.json.JSONArray(raw)
            val loaded = mutableListOf<HomeItemConfig>()
            val seenIds = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = obj.optString("id")
                val visible = obj.optBoolean("visible", true)
                val defaultItem = DEFAULT_HOME_ITEMS.find { it.id == id }
                if (defaultItem != null && seenIds.add(id)) {
                    loaded.add(HomeItemConfig(id, defaultItem.title, visible))
                }
            }
            for (def in DEFAULT_HOME_ITEMS) {
                if (seenIds.add(def.id)) {
                    loaded.add(def)
                }
            }
            loaded
        } catch (_: Exception) {
            DEFAULT_HOME_ITEMS
        }
    }

    fun setHomeItems(context: Context, items: List<HomeItemConfig>) {
        homeItemsState.value = items
        val arr = org.json.JSONArray()
        for (item in items) {
            val obj = org.json.JSONObject().apply {
                put("id", item.id)
                put("visible", item.visible)
            }
            arr.put(obj)
        }
        prefs(context).edit().putString(KEY_HOME_ITEMS_CONFIG, arr.toString()).apply()
        items.find { it.id == "resume_read" }?.let {
            homeResumeReadVisibleState.value = it.visible
            prefs(context).edit().putBoolean(KEY_HOME_RESUME_READ, it.visible).apply()
        }
        items.find { it.id == "resume_listen" }?.let {
            homeResumeListenVisibleState.value = it.visible
            prefs(context).edit().putBoolean(KEY_HOME_RESUME_LISTEN, it.visible).apply()
        }
    }

    fun resetHomeItems(context: Context) {
        setHomeItems(context, DEFAULT_HOME_ITEMS)
    }

    fun getFisheyeEffect(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FISHEYE_EFFECT, true)

    fun setFisheyeEffect(context: Context, enabled: Boolean) {
        fisheyeEffectState.value = enabled
        prefs(context).edit().putBoolean(KEY_FISHEYE_EFFECT, enabled).apply()
    }

    fun getUiScale(context: Context): Float =
        prefs(context).getFloat(KEY_UI_SCALE, 1.0f).coerceIn(0.70f, 1.40f)

    fun setUiScale(context: Context, scale: Float) {
        val clamped = (scale.coerceIn(0.70f, 1.40f) * 100).toInt() / 100f
        uiScaleState.floatValue = clamped
        prefs(context).edit().putFloat(KEY_UI_SCALE, clamped).apply()
    }

    fun isScaleSetupCompleted(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SCALE_SETUP_COMPLETED, false)

    fun setScaleSetupCompleted(context: Context, completed: Boolean) =
        prefs(context).edit().putBoolean(KEY_SCALE_SETUP_COMPLETED, completed).apply()

    fun getShowTime(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_TIME, true)

    fun setShowTime(context: Context, enabled: Boolean) {
        showTimeState.value = enabled
        prefs(context).edit().putBoolean(KEY_SHOW_TIME, enabled).apply()
    }

    fun getDisablePageAnim(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DISABLE_PAGE_ANIM, false)

    fun setDisablePageAnim(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_DISABLE_PAGE_ANIM, enabled).apply()

    fun getReaderBgTheme(context: Context) =
        ReaderBgTheme.fromOrdinal(prefs(context).getInt(KEY_READER_BG_THEME, ReaderBgTheme.BLACK.ordinal))

    fun setReaderBgTheme(context: Context, theme: ReaderBgTheme) =
        prefs(context).edit().putInt(KEY_READER_BG_THEME, theme.ordinal).apply()

    fun getReaderFont(context: Context) =
        ReaderFont.fromOrdinal(prefs(context).getInt(KEY_READER_FONT, ReaderFont.DEFAULT.ordinal))

    fun setReaderFont(context: Context, font: ReaderFont) =
        prefs(context).edit().putInt(KEY_READER_FONT, font.ordinal).apply()

    fun getReaderFontColor(context: Context) =
        ReaderFontColor.fromOrdinal(prefs(context).getInt(KEY_READER_FONT_COLOR, ReaderFontColor.WHITE.ordinal))

    fun setReaderFontColor(context: Context, color: ReaderFontColor) =
        prefs(context).edit().putInt(KEY_READER_FONT_COLOR, color.ordinal).apply()

    fun getReaderCustomColor(context: Context): Long =
        prefs(context).getLong(KEY_READER_CUSTOM_COLOR, 0xFFCCCCCC)

    fun setReaderCustomColor(context: Context, color: Long) =
        prefs(context).edit().putLong(KEY_READER_CUSTOM_COLOR, color).apply()

    fun getReaderFontSizeSp(context: Context): Int =
        prefs(context).getInt(KEY_READER_FONT_SIZE_SP, getFontSize(context).sp)

    fun setReaderFontSizeSp(context: Context, sp: Int) =
        prefs(context).edit().putInt(KEY_READER_FONT_SIZE_SP, sp.coerceIn(14, 32)).apply()

    fun getReaderLineSpacingRatio(context: Context): Float =
        prefs(context).getFloat(KEY_READER_LINE_SPACING_RATIO, getLineSpacing(context).ratio)

    fun setReaderLineSpacingRatio(context: Context, ratio: Float) =
        prefs(context).edit().putFloat(KEY_READER_LINE_SPACING_RATIO, ratio.coerceIn(1.3f, 3.0f)).apply()

    fun getContinuousScroll(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CONTINUOUS_SCROLL, false)

    fun setContinuousScroll(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_CONTINUOUS_SCROLL, enabled).apply()

    fun getTtsRate(context: Context): Float =
        prefs(context).getFloat(KEY_TTS_RATE, 1.0f)

    fun setTtsRate(context: Context, rate: Float) =
        prefs(context).edit().putFloat(KEY_TTS_RATE, rate).apply()
    fun getTtsPitch(context: Context): Float =
        prefs(context).getFloat(KEY_TTS_PITCH, 1.0f)

    fun setTtsPitch(context: Context, pitch: Float) =
        prefs(context).edit().putFloat(KEY_TTS_PITCH, pitch).apply()

    fun getUseLocalTts(context: Context): Boolean =
        prefs(context).getBoolean(KEY_USE_LOCAL_TTS, false)

    fun setUseLocalTts(context: Context, use: Boolean) =
        prefs(context).edit().putBoolean(KEY_USE_LOCAL_TTS, use).apply()

    fun getTtsEngine(context: Context): Int {
        return prefs(context).getInt(KEY_TTS_ENGINE, 2)
    }

    fun setTtsEngine(context: Context, engine: Int) =
        prefs(context).edit().putInt(KEY_TTS_ENGINE, engine).apply()

    fun getSherpaModelType(context: Context): String =
        prefs(context).getString(KEY_SHERPA_MODEL_TYPE, "") ?: ""

    fun setSherpaModelType(context: Context, type: String) =
        prefs(context).edit().putString(KEY_SHERPA_MODEL_TYPE, type).apply()

    fun getNetworkVoiceId(context: Context): String =
        prefs(context).getString("net_tts_voice_id", "冰糖") ?: "冰糖"

    fun setNetworkVoiceId(context: Context, voiceId: String) =
        prefs(context).edit().putString("net_tts_voice_id", voiceId).apply()

    fun getFanqieToneId(context: Context): Int =
        prefs(context).getInt("fanqie_tone_id", 74)

    fun setFanqieToneId(context: Context, toneId: Int) =
        prefs(context).edit().putInt("fanqie_tone_id", toneId).apply()

    fun getQwenApiKey(context: Context): String =
        prefs(context).getString("qwen_token_plan_key", "") ?: ""

    fun setQwenApiKey(context: Context, key: String) =
        prefs(context).edit().putString("qwen_token_plan_key", key).apply()

    fun getKeepScreenOn(context: Context): Boolean =
        prefs(context).getBoolean(KEY_KEEP_SCREEN_ON, true)

    fun setKeepScreenOn(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean(KEY_KEEP_SCREEN_ON, on).apply()

    fun getDownloadKeepScreenOn(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DOWNLOAD_KEEP_SCREEN_ON, true)

    fun setDownloadKeepScreenOn(context: Context, on: Boolean) {
        downloadKeepScreenOnState.value = on
        prefs(context).edit().putBoolean(KEY_DOWNLOAD_KEEP_SCREEN_ON, on).apply()
    }

    fun getReaderBrightness(context: Context): Int =
        prefs(context).getInt(KEY_READER_BRIGHTNESS, 0)

    fun setReaderBrightness(context: Context, brightness: Int) =
        prefs(context).edit().putInt(KEY_READER_BRIGHTNESS, brightness.coerceIn(0, 100)).apply()

    fun getReaderLetterSpacing(context: Context): Float =
        prefs(context).getFloat(KEY_READER_LETTER_SPACING, 0f)

    fun setReaderLetterSpacing(context: Context, spacing: Float) =
        prefs(context).edit().putFloat(KEY_READER_LETTER_SPACING, spacing.coerceIn(0f, 4f)).apply()

    fun getQqReaderOrg(context: Context): String =
        (prefs(context).getString(KEY_QQREADER_ORG, "") ?: "").ifBlank { DEFAULT_QQREADER_ORG }

    fun setQqReaderOrg(context: Context, org: String) =
        prefs(context).edit().putString(KEY_QQREADER_ORG, org.trim()).apply()

    fun getQqReaderSessionId(context: Context): String =
        (prefs(context).getString(KEY_QQREADER_SESSION_ID, "") ?: "").ifBlank { DEFAULT_QQREADER_SESSION_ID }

    fun setQqReaderSessionId(context: Context, sessionId: String) =
        prefs(context).edit().putString(KEY_QQREADER_SESSION_ID, sessionId.trim()).apply()

    private const val KEY_BACKGROUND_AUDIO = "background_audio_enabled"

    fun getBackgroundAudioEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BACKGROUND_AUDIO, false)

    fun setBackgroundAudioEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_BACKGROUND_AUDIO, enabled).apply()

    private const val KEY_MANGA_SEAMLESS = "manga_seamless"

    fun getMangaSeamless(context: Context): Boolean =
        prefs(context).getBoolean(KEY_MANGA_SEAMLESS, true)

    fun setMangaSeamless(context: Context, seamless: Boolean) =
        prefs(context).edit().putBoolean(KEY_MANGA_SEAMLESS, seamless).apply()

    fun getFakeWatchfaceEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FAKE_WATCHFACE_ENABLED, false)

    fun setFakeWatchfaceEnabled(context: Context, enabled: Boolean) {
        fakeWatchfaceState.value = enabled
        prefs(context).edit().putBoolean(KEY_FAKE_WATCHFACE_ENABLED, enabled).apply()
    }

    private const val KEY_TTS_SKIP_TOC = "tts_skip_toc"

    fun getTtsSkipToc(context: Context): Boolean =
        prefs(context).getBoolean(KEY_TTS_SKIP_TOC, true)

    fun setTtsSkipToc(context: Context, skip: Boolean) =
        prefs(context).edit().putBoolean(KEY_TTS_SKIP_TOC, skip).apply()
}
