package com.dung.mousebridge

import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import kotlin.system.exitProcess

private object Native {
    init { System.loadLibrary("mouse") }
    external fun start(injector: Injector): String
    external fun stop()
}

// Duoc goi tu luong native: action 0 = dat ngon, 1 = nhac, 2 = vuot
class Injector {
    private var x = 0f
    private var y = 0f
    private var w = 0f
    private var h = 0f
    private var downTime = 0L

    fun touch(action: Int, dx: Int, dy: Int) {
        when (action) {
            0 -> press()
            1 -> send(MotionEvent.ACTION_UP)
            else -> {
                // Cham mep vung xoay thi nhac ngon va dat lai
                if (x + dx < w * 0.5f || x + dx > w * 0.95f || y + dy < h * 0.1f || y + dy > h * 0.9f) {
                    send(MotionEvent.ACTION_UP)
                    press()
                }
                x += dx
                y += dy
                send(MotionEvent.ACTION_MOVE)
            }
        }
    }

    private fun press() {
        val type = Class.forName("android.hardware.display.DisplayManagerGlobal")
        val manager = type.getMethod("getInstance").invoke(null)
        val info = type.getMethod("getDisplayInfo", Int::class.javaPrimitiveType).invoke(manager, 0)!!
        w = info.javaClass.getField("logicalWidth").getInt(info).toFloat()
        h = info.javaClass.getField("logicalHeight").getInt(info).toFloat()
        x = w * 0.72f
        y = h * 0.4f
        downTime = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_DOWN)
    }

    private fun send(action: Int) {
        val props = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val coords = MotionEvent.PointerCoords().also {
            it.x = x
            it.y = y
            it.pressure = 1f
            it.size = 1f
        }
        val event = MotionEvent.obtain(
            downTime, SystemClock.uptimeMillis(), action, 1, arrayOf(props), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        val type = Class.forName("android.hardware.input.InputManager")
        val manager = type.getMethod("getInstance").invoke(null)
        type.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            .invoke(manager, event, 0)
        event.recycle()
    }
}

class MouseService : IMouseService.Stub() {
    override fun start(): String = try { Native.start(Injector()) } catch (e: Throwable) { "LOI: $e" }

    override fun stop() {
        Native.stop()
    }

    override fun destroy() {
        try { Native.stop() } finally { exitProcess(0) }
    }
}
