package com.wearfile.mcl.reader

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.filemgr.FileEntry
import com.wearfile.mcl.i18n.AppLanguage
import com.wearfile.mcl.ui.theme.WearFileTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class BookReaderActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.apply(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        val comic = intent.getBooleanExtra(EXTRA_COMIC, false)
        if (path.isBlank()) { finish(); return }

        setContent {
            WearFileTheme {
                var message by remember { mutableStateOf("") }
                val result by produceState<Result<BookImporter.Imported>?>(null, path) {
                    value = try {
                        Result.success(withContext(Dispatchers.IO) {
                            BookImporter.import(applicationContext, File(path), comic) { message = it }
                        })
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
                val done = result
                when {
                    done == null -> Box(Modifier.fillMaxSize().background(AppPalette.Background), Alignment.Center) {
                        CircularProgressIndicator()
                        if (message.isNotBlank()) Text(message, fontSize = 10.sp, color = Color.White,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp))
                    }
                    done.isFailure -> Box(Modifier.fillMaxSize().background(AppPalette.Background), Alignment.Center) {
                        Text(ErrorUtils.friendly(done.exceptionOrNull() ?: Exception()), color = Color.White,
                            textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))
                    }
                    done.getOrThrow().comic -> MangaReaderScreen(
                        bookId = done.getOrThrow().bookId,
                        chapterId = "",
                        chapterTitle = "",
                        bookTitle = done.getOrThrow().title,
                        source = ComicArchiveReader.SOURCE,
                        isLocal = true,
                        onBack = { finish() },
                        onBookDetailClick = null
                    )
                    else -> ReaderScreen(
                        bookId = done.getOrThrow().bookId,
                        chapterId = "",
                        chapterTitle = "",
                        bookTitle = done.getOrThrow().title,
                        source = "epub_import",
                        isLocal = true,
                        onBack = { finish() }
                    )
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (VolumeKeyPager.handle(event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK) {
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean {
        if (SettingsManager.getXiaomiRotaryCompat(this)) {
            val standardRotary = RotaryScrollDispatcher.obtainStandardEvent(event)
            if (standardRotary != null) {
                return try {
                    super.dispatchGenericMotionEvent(standardRotary)
                } finally {
                    standardRotary.recycle()
                }
            }
        }
        if (super.dispatchGenericMotionEvent(event)) return true
        return RotaryScrollDispatcher.dispatchFallback(event) { rotary ->
            super.dispatchGenericMotionEvent(rotary)
        }
    }

    override fun onGenericMotionEvent(event: android.view.MotionEvent): Boolean {
        if (RotaryScrollDispatcher.handle(event)) return true
        return super.onGenericMotionEvent(event)
    }

    companion object {
        private const val EXTRA_PATH = "path"
        private const val EXTRA_COMIC = "comic"

        fun open(context: Context, entry: FileEntry, comic: Boolean = false) {
            context.startActivity(Intent(context, BookReaderActivity::class.java).apply {
                putExtra(EXTRA_PATH, entry.path)
                putExtra(EXTRA_COMIC, comic)
                if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }
}
