package com.wearfile.mcl.player

import android.view.Surface
import android.view.SurfaceHolder

interface OrbitPlayer {

    fun reset()
    fun prepareAsync()
    fun start()
    fun pause()
    fun seekTo(ms: Long)
    fun release()

    var dataSource: String

    fun setSurface(surface: Surface?)
    fun setDisplay(holder: SurfaceHolder?)

    val currentPosition: Long
    val duration: Long
    val tcpSpeed: Long

    fun setSpeed(speed: Float)

    fun setOption(category: Int, name: String, value: Long)
    fun setOption(category: Int, name: String, value: String)

    fun setOnPreparedListener(listener: OnPreparedListener?)
    fun setOnCompletionListener(listener: OnCompletionListener?)
    fun setOnErrorListener(listener: OnErrorListener?)
    fun setOnInfoListener(listener: OnInfoListener?)
    fun setOnVideoSizeChangedListener(listener: OnVideoSizeChangedListener?)

    fun interface OnPreparedListener {
        fun onPrepared(player: OrbitPlayer)
    }

    fun interface OnCompletionListener {
        fun onCompletion(player: OrbitPlayer)
    }

    fun interface OnErrorListener {
        fun onError(player: OrbitPlayer, what: Int, extra: Int): Boolean
    }

    fun interface OnInfoListener {
        fun onInfo(player: OrbitPlayer, what: Int, extra: Int): Boolean
    }

    fun interface OnVideoSizeChangedListener {
        fun onVideoSizeChanged(player: OrbitPlayer, width: Int, height: Int, sarNum: Int, sarDen: Int)
    }

    companion object {
        const val MEDIA_INFO_BUFFERING_START = 701
        const val MEDIA_INFO_BUFFERING_END = 702

        const val OPT_CATEGORY_FORMAT = 1
        const val OPT_CATEGORY_CODEC = 2
        const val OPT_CATEGORY_SWS = 3
        const val OPT_CATEGORY_PLAYER = 4
    }
}
