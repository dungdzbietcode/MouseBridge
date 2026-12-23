package com.dung.mousebridge

import kotlin.system.exitProcess

class MouseService : IMouseService.Stub() {
    private external fun grab(seconds: Int): String

    override fun destroy() {
        exitProcess(0)
    }

    override fun testGrab(seconds: Int): String = try {
        System.loadLibrary("mouse")
        Thread.sleep(2000)
        grab(seconds.coerceIn(1, 15))
    } catch (e: Throwable) {
        "LOI: $e"
    }
}
