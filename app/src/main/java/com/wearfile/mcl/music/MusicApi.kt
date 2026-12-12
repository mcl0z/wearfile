package com.wearfile.mcl.music

import android.net.Uri
import com.wearfile.mcl.music.MusicPlatform
import com.wearfile.mcl.music.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object MusicApi {

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private const val NCM_SEARCH_URL = "https://music.163.com/api/cloudsearch/pc"
    private const val NCM_PLAYLIST_URL = "https://music.163.com/api/playlist/detail"
    private const val GD_URL = "https://music-api.gdstudio.xyz/api.php"
    private const val SUYIN_URL = "https://oiapi.net/api/Music_163"
    private const val MIGU_URL = "https://api.injahow.net/meting/"
    private const val METING_CN_URL = "https://api.injahow.cn/meting/"
    private const val KUWO_URL = "https://api.xingzhige.com/API/Kugou_mSearch/"

    val CHARTS = listOf(
        Pair("热歌榜", "3778678"),
        Pair("飙升榜", "19723756"),
        Pair("新歌榜", "3779629"),
        Pair("原创榜", "2884035"),
        Pair("古风榜", "505963270"),
        Pair("说唱榜", "991319590"),
        Pair("ACG二次元", "300189"),
        Pair("电音榜", "1978921795")
    )

    fun getDefaultRecommendQueue(): List<Song> {
        return listOf(
            Song(
                id = "1859008733",
                title = "海阔天空",
                artist = "Beyond",
                album = "Words & Music Final Live",
                durationMs = 324000L,
                coverUrl = "https://p2.music.126.net/v7dK_D9iN71o2K_5f45Z1g==/109951166118671407.jpg?param=300y300",
                platform = "netease"
            ),
            Song(
                id = "186016",
                title = "晴天",
                artist = "周杰伦",
                album = "叶惠美",
                durationMs = 269000L,
                coverUrl = "https://p1.music.126.net/14-H_wI5N4_G_lKxWkMbgw==/109951165647004069.jpg?param=300y300",
                platform = "netease"
            ),
            Song(
                id = "BV1GJ411x7h7",
                title = "【B站热门】勾指起誓",
                artist = "洛天依 / 哔哩哔哩",
                album = "Bilibili Music",
                durationMs = 215000L,
                coverUrl = "https://i0.hdslb.com/bfs/archive/478a0d922bc964344d9f8d9faebc8ecae9309831.jpg",
                platform = "bilibili"
            ),
            Song(
                id = "202369",
                title = "富士山下",
                artist = "陈奕迅",
                album = "What's Going On...?",
                durationMs = 258000L,
                coverUrl = "https://p1.music.126.net/6y-UleORITEDbvrOLap0Jw==/2082474776100570.jpg?param=300y300",
                platform = "netease"
            ),
            Song(
                id = "139774",
                title = "七里香",
                artist = "周杰伦",
                album = "七里香",
                durationMs = 299000L,
                coverUrl = "https://p2.music.126.net/fc8_M7g_2f1_5c37iP-34g==/109951165646995647.jpg?param=300y300",
                platform = "netease"
            )
        )
    }

    private val chartCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Song>>>()
    private const val CHART_CACHE_EXPIRY_MS = 10 * 60 * 1000L

    suspend fun fetchTopChart(playlistId: String = "3778678", limit: Int = 30, forceRefresh: Boolean = false): Result<List<Song>> = withContext(Dispatchers.IO) {
        val cacheKey = "$playlistId-$limit"
        val cached = chartCache[cacheKey]
        if (!forceRefresh && cached != null && (System.currentTimeMillis() - cached.first) < CHART_CACHE_EXPIRY_MS) {
            return@withContext Result.success(cached.second)
        }
        try {
            val url = "$NCM_PLAYLIST_URL?id=$playlistId"
            val request = Request.Builder()
                .url(url)
                .addHeader("Referer", "https://music.163.com/")
                .addHeader("User-Agent", "Mozilla/5.0 (Linux; Android 10)")
                .get()
                .build()

            val json = client.newCall(request).execute().use { response ->
                JSONObject(response.body?.string() ?: "{}")
            }
            val resultObj = json.optJSONObject("result") ?: run {
                if (cached != null) return@withContext Result.success(cached.second)
                return@withContext Result.success(emptyList())
            }
            val tracksArr = resultObj.optJSONArray("tracks") ?: run {
                if (cached != null) return@withContext Result.success(cached.second)
                return@withContext Result.success(emptyList())
            }

            val list = mutableListOf<Song>()
            val maxCount = minOf(limit, tracksArr.length())
            for (i in 0 until maxCount) {
                val item = tracksArr.optJSONObject(i) ?: continue
                val songId = item.optLong("id").toString()
                val title = item.optString("name")

                val artistsArr = item.optJSONArray("artists")
                val artistBuilder = StringBuilder()
                if (artistsArr != null) {
                    for (j in 0 until artistsArr.length()) {
                        val art = artistsArr.optJSONObject(j) ?: continue
                        if (artistBuilder.isNotEmpty()) artistBuilder.append(" / ")
                        artistBuilder.append(art.optString("name"))
                    }
                }

                val album = item.optJSONObject("al") ?: item.optJSONObject("album")
                var coverUrl = album?.optString("picUrl").orEmpty()
                if (coverUrl.isBlank()) coverUrl = album?.optString("blurPicUrl").orEmpty()
                if (coverUrl.startsWith("http://")) {
                    coverUrl = coverUrl.replace("http://", "https://")
                }
                val durationMs = item.optLong("dt", item.optLong("duration", 180000L))

                list.add(
                    Song(
                        id = songId,
                        title = title,
                        artist = artistBuilder.toString().ifBlank { "未知歌手" },
                        durationMs = durationMs,
                        coverUrl = coverUrl.takeIf { it.isNotBlank() },
                        platform = "netease"
                    )
                )
            }
            if (list.isNotEmpty()) {
                chartCache[cacheKey] = Pair(System.currentTimeMillis(), list)
            }
            Result.success(list)
        } catch (e: Exception) {
            if (cached != null) {
                Result.success(cached.second)
            } else {
                Result.failure(e)
            }
        }
    }

    suspend fun search(
        keyword: String,
        platform: MusicPlatform = MusicPlatform.NETEASE,
        page: Int = 1,
        limit: Int = 20
    ): Result<List<Song>> = withContext(Dispatchers.IO) {
        val cleanKeyword = keyword.trim()
        if (cleanKeyword.isEmpty()) return@withContext Result.success(emptyList())

        try {
            val offset = (maxOf(1, page) - 1) * limit
            val formBody = okhttp3.FormBody.Builder()
                .add("s", cleanKeyword)
                .add("type", "1")
                .add("limit", limit.toString())
                .add("offset", offset.toString())
                .build()

            val request = Request.Builder()
                .url(NCM_SEARCH_URL)
                .addHeader("Referer", "https://music.163.com/")
                .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .post(formBody)
                .build()

            val json = client.newCall(request).execute().use { response ->
                JSONObject(response.body?.string() ?: "{}")
            }
            val resultObj = json.optJSONObject("result")
            val songsArr = resultObj?.optJSONArray("songs")

            val list = mutableListOf<Song>()
            if (songsArr != null) {
                for (i in 0 until songsArr.length()) {
                    val item = songsArr.optJSONObject(i) ?: continue
                    val songId = item.optLong("id").toString()
                    val title = item.optString("name")

                    var artistsArr = item.optJSONArray("ar")
                    if (artistsArr == null || artistsArr.length() == 0) {
                        artistsArr = item.optJSONArray("artists")
                    }
                    val artistBuilder = StringBuilder()
                    if (artistsArr != null) {
                        for (j in 0 until artistsArr.length()) {
                            val art = artistsArr.optJSONObject(j) ?: continue
                            if (artistBuilder.isNotEmpty()) artistBuilder.append(" / ")
                            artistBuilder.append(art.optString("name"))
                        }
                    }

                    val album = item.optJSONObject("al") ?: item.optJSONObject("album")
                    var coverUrl = album?.optString("picUrl").orEmpty()
                    if (coverUrl.isBlank()) coverUrl = album?.optString("blurPicUrl").orEmpty()
                    if (coverUrl.startsWith("http://")) {
                        coverUrl = coverUrl.replace("http://", "https://")
                    }
                    val durationMs = item.optLong("dt", item.optLong("duration", 180000L))

                    list.add(
                        Song(
                            id = songId,
                            title = title,
                            artist = artistBuilder.toString().ifBlank { "未知歌手" },
                            durationMs = durationMs,
                            coverUrl = coverUrl.takeIf { it.isNotBlank() },
                            platform = "netease"
                        )
                    )
                }
            }
            Result.success(list)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun fetchNeteaseSongDetail(songId: String): String? {
        return try {
            val req = Request.Builder()
                .url("https://music.163.com/api/song/detail/?id=$songId&ids=%5B$songId%5D")
                .addHeader("Referer", "https://music.163.com/")
                .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .get()
                .build()
            val json = client.newCall(req).execute().use { resp ->
                JSONObject(resp.body?.string() ?: "{}")
            }
            val songs = json.optJSONArray("songs")
            if (songs != null && songs.length() > 0) {
                val s = songs.optJSONObject(0)
                val al = s?.optJSONObject("al") ?: s?.optJSONObject("album")
                var picUrl = al?.optString("picUrl").orEmpty()
                if (picUrl.isBlank()) picUrl = al?.optString("blurPicUrl").orEmpty()
                if (picUrl.startsWith("http://")) {
                    picUrl = picUrl.replace("http://", "https://")
                }
                picUrl.takeIf { it.isNotBlank() }
            } else null
        } catch (_: Exception) {
            null
        }
    }

}
