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

// Duoc goi tu luong native: action 0 = giu chuot phai, 1 = nha, 2 = re
// Bom su kien CHUOT (khong phai cham) de game khong doi sang che do cam ung
class Injector {
    private var x = 0f
    private var y = 0f
    private var w = 0f
    private var h = 0f
    private var downTime = 0L

    fun touch(action: Int, dx: Int, dy: Int) {
        when (action) {
            0 -> press()
            1 -> release()
            else -> {
                if (x + dx < w * 0.05f || x + dx > w * 0.95f || y + dy < h * 0.05f || y + dy > h * 0.95f) {
                    release()
                    press()
                }
                x += dx
                y += dy
                send(MotionEvent.ACTION_MOVE, RIGHT, dx = dx, dy = dy)
            }
        }
    }

    private fun press() {
        val type = Class.forName("android.hardware.display.DisplayManagerGlobal")
        val manager = type.getMethod("getInstance").invoke(null)
        val info = type.getMethod("getDisplayInfo", Int::class.javaPrimitiveType).invoke(manager, 0)!!
        w = info.javaClass.getField("logicalWidth").getInt(info).toFloat()
        h = info.javaClass.getField("logicalHeight").getInt(info).toFloat()
        x = w * 0.5f
        y = h * 0.5f
        downTime = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_HOVER_MOVE, 0)
        send(MotionEvent.ACTION_DOWN, RIGHT)
        send(MotionEvent.ACTION_BUTTON_PRESS, RIGHT, button = RIGHT)
    }

    private fun release() {
        send(MotionEvent.ACTION_BUTTON_RELEASE, 0, button = RIGHT)
        send(MotionEvent.ACTION_UP, 0)
    }

    private fun send(action: Int, state: Int, button: Int = 0, dx: Int = 0, dy: Int = 0) {
        val props = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
        val coords = MotionEvent.PointerCoords().also {
            it.x = x
            it.y = y
            it.pressure = if (state != 0) 1f else 0f
            it.size = 1f
            it.setAxisValue(MotionEvent.AXIS_RELATIVE_X, dx.toFloat())
            it.setAxisValue(MotionEvent.AXIS_RELATIVE_Y, dy.toFloat())
        }
        val event = MotionEvent.obtain(
            downTime, SystemClock.uptimeMillis(), action, 1, arrayOf(props), arrayOf(coords),
            0, state, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0
        )
        if (button != 0) {
            MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType)
                .invoke(event, button)
        }
        val type = Class.forName("android.hardware.input.InputManager")
        val manager = type.getMethod("getInstance").invoke(null)
        type.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            .invoke(manager, event, 0)
        event.recycle()
    }

    private companion object {
        const val RIGHT = MotionEvent.BUTTON_SECONDARY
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
