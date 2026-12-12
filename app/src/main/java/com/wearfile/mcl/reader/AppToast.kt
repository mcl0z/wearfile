package com.wearfile.mcl.reader

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

object AppToast {
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    fun show(context: Context?, message: CharSequence?, duration: Int = Toast.LENGTH_SHORT) {
        if (context == null || message.isNullOrBlank()) return
        val appContext = context.applicationContext ?: context

        if (Looper.myLooper() == Looper.getMainLooper()) {
            try {
                Toast.makeText(appContext, message, duration).show()
            } catch (_: Throwable) {}
        } else {
            mainHandler.post {
                try {
                    Toast.makeText(appContext, message, duration).show()
                } catch (_: Throwable) {}
            }
        }
    }
}
