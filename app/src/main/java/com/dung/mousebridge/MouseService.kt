package com.dung.mousebridge

import kotlin.concurrent.thread
import kotlin.system.exitProcess

private object Native {
    init { System.loadLibrary("mouse") }
    external fun start(): String
    external fun stop()
    external fun setRotation(rotation: Int)
}

private fun rotation(): Int = try {
    val type = Class.forName("android.hardware.display.DisplayManagerGlobal")
    val manager = type.getMethod("getInstance").invoke(null)
    val info = type.getMethod("getDisplayInfo", Int::class.javaPrimitiveType).invoke(manager, 0)!!
    info.javaClass.getField("rotation").getInt(info)
} catch (e: Throwable) {
    1
}

class MouseService : IMouseService.Stub() {
    init {
        thread(isDaemon = true) {
            while (true) {
                try { Native.setRotation(rotation()) } catch (e: Throwable) { }
                Thread.sleep(500)
            }
        }
    }

    override fun start(): String = try { Native.start() } catch (e: Throwable) { "LOI: $e" }

    override fun stop() {
        Native.stop()
    }

    override fun destroy() {
        try { Native.stop() } finally { exitProcess(0) }
    }
}
