package com.wearfile.mcl.music

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.wearfile.mcl.filemgr.isAudioFile
import com.wearfile.mcl.i18n.AppLanguage
import java.io.File

class MusicPlayerActivity : ComponentActivity() {
    private var player: AudioPlayer? = null

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.apply(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val path = intent.getStringExtra("path").orEmpty()
        if (path.isBlank()) { finish(); return }

        val settings = AppSettings(this)
        settings.initShapeIfNeeded(resources.configuration.isScreenRound)

        val queue = File(path).parentFile?.listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") && com.wearfile.mcl.filemgr.FileEntry.from(it).isAudioFile() }
            ?.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            ?.map { it.absolutePath }
            .orEmpty()
        val audio = AudioPlayer(applicationContext).also { player = it }
        audio.open(queue, path)

        setContent {
            com.wearfile.mcl.ui.theme.WearFileTheme {
                PlayerScreen(
                    audioPlayer = audio,
                    appSettings = settings,
                    onBack = { finish() },
                    onVibrate = {}
                )
            }
        }
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        fun open(context: Context, path: String) {
            context.startActivity(Intent(context, MusicPlayerActivity::class.java).apply {
                putExtra("path", path)
                if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }
}
