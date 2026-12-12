package com.wearfile.mcl.player

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.view.Surface
import android.view.SurfaceHolder

class SystemMediaPlayer : OrbitPlayer {
    private val mp = MediaPlayer().apply {
        setAudioAttributes(
            AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).setUsage(AudioAttributes.USAGE_MEDIA).build()
        )
    }
    private var prepared = false
    private var source = ""

    override fun reset() { prepared = false; mp.reset() }
    override fun prepareAsync() { mp.prepareAsync() }
    override fun start() { if (prepared) mp.start() }
    override fun pause() { if (prepared) mp.pause() }
    override fun seekTo(ms: Long) { if (prepared) mp.seekTo(ms.toInt()) }
    override fun release() { prepared = false; mp.release() }

    override var dataSource: String
        get() = source
        set(value) { source = value; mp.setDataSource(value) }

    override fun setSurface(surface: Surface?) { runCatching { mp.setSurface(surface) } }
    override fun setDisplay(holder: SurfaceHolder?) { runCatching { mp.setDisplay(holder) } }

    override val currentPosition: Long get() = if (prepared) mp.currentPosition.toLong() else 0L
    override val duration: Long get() = if (prepared) mp.duration.toLong() else 0L
    override val tcpSpeed: Long get() = 0L

    override fun setSpeed(speed: Float) {
        runCatching { mp.playbackParams = mp.playbackParams.setSpeed(speed) }
    }
    override fun setOption(category: Int, name: String, value: Long) {}
    override fun setOption(category: Int, name: String, value: String) {}

    override fun setOnPreparedListener(listener: OrbitPlayer.OnPreparedListener?) {
        mp.setOnPreparedListener(if (listener == null) null else MediaPlayer.OnPreparedListener { prepared = true; listener.onPrepared(this) })
    }
    override fun setOnCompletionListener(listener: OrbitPlayer.OnCompletionListener?) {
        mp.setOnCompletionListener(if (listener == null) null else MediaPlayer.OnCompletionListener { listener.onCompletion(this) })
    }
    override fun setOnErrorListener(listener: OrbitPlayer.OnErrorListener?) {
        mp.setOnErrorListener(if (listener == null) null else MediaPlayer.OnErrorListener { _, w, e -> listener.onError(this, w, e) })
    }
    override fun setOnInfoListener(listener: OrbitPlayer.OnInfoListener?) {
        mp.setOnInfoListener(if (listener == null) null else MediaPlayer.OnInfoListener { _, w, e -> listener.onInfo(this, w, e) })
    }
    override fun setOnVideoSizeChangedListener(listener: OrbitPlayer.OnVideoSizeChangedListener?) {
        mp.setOnVideoSizeChangedListener(
            if (listener == null) null else MediaPlayer.OnVideoSizeChangedListener { _, w, h -> listener.onVideoSizeChanged(this, w, h, 1, 1) }
        )
    }
}
