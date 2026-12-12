package com.wearfile.mcl.reader

import android.view.KeyEvent

object VolumeKeyPager {

    @Volatile
    var onPage: ((Float) -> Unit)? = null

    fun handle(event: KeyEvent): Boolean {
        val cb = onPage ?: return false
        val dir = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> -1f
            KeyEvent.KEYCODE_VOLUME_DOWN -> 1f
            else -> return false
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) cb(dir)
            }
            KeyEvent.ACTION_UP -> {
            }
            else -> return false
        }
        return true
    }
}
