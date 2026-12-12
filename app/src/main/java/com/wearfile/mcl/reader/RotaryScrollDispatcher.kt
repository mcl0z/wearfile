package com.wearfile.mcl.reader

import android.view.InputDevice
import android.view.MotionEvent

object RotaryScrollDispatcher {

    @Volatile
    var onRotaryScroll: ((Float) -> Boolean)? = null

    fun handle(event: MotionEvent): Boolean {
        val cb = onRotaryScroll ?: return false
        if (event.action == MotionEvent.ACTION_SCROLL) {
            val axisScroll = event.getAxisValue(MotionEvent.AXIS_SCROLL)
            if (axisScroll.isFinite() && axisScroll != 0f) {
                val delta = -axisScroll * 48f
                return cb(delta)
            }
            val vscroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (vscroll.isFinite() && vscroll != 0f) {
                val delta = -vscroll * 48f
                return cb(delta)
            }
        }
        return false
    }

    fun obtainStandardEvent(event: MotionEvent): MotionEvent? {
        val delta = RotaryEventPolicy.extractScrollDelta(
            event.actionMasked,
            event.getAxisValue(MotionEvent.AXIS_SCROLL),
            event.getAxisValue(MotionEvent.AXIS_VSCROLL)
        ) ?: return null
        val properties = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_UNKNOWN
        }
        val coords = MotionEvent.PointerCoords().apply {
            setAxisValue(MotionEvent.AXIS_SCROLL, delta)
        }
        return MotionEvent.obtain(
            event.downTime, event.eventTime, MotionEvent.ACTION_SCROLL, 1,
            arrayOf(properties), arrayOf(coords), event.metaState, event.buttonState,
            event.xPrecision, event.yPrecision, event.deviceId, event.edgeFlags,
            InputDevice.SOURCE_ROTARY_ENCODER, event.flags
        )
    }

    fun dispatchFallback(event: MotionEvent, dispatch: (MotionEvent) -> Boolean): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL &&
            event.source and InputDevice.SOURCE_ROTARY_ENCODER == InputDevice.SOURCE_ROTARY_ENCODER &&
            event.getAxisValue(MotionEvent.AXIS_SCROLL) != 0f
        ) return false

        val rotary = obtainStandardEvent(event) ?: return false
        return try { dispatch(rotary) } finally { rotary.recycle() }
    }
}

internal object RotaryEventPolicy {
    fun extractScrollDelta(action: Int, scroll: Float, vertical: Float): Float? {
        if (action != 8) return null
        val delta = if (scroll.isFinite() && scroll != 0f) scroll else vertical
        return delta.takeIf { it.isFinite() && it != 0f }
    }

    fun fallbackDelta(action: Int, source: Int, scroll: Float, vertical: Float): Float? {
        if (action != 8 || source and 0x00400000 == 0x00400000) return null
        return extractScrollDelta(action, scroll, vertical)
    }
}
