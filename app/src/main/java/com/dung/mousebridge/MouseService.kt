package com.dung.mousebridge

import kotlin.system.exitProcess

private object Native {
    init { System.loadLibrary("mouse") }
    external fun start(): String
    external fun stop()
}

class MouseService : IMouseService.Stub() {
    override fun start(): String = try { Native.start() } catch (e: Throwable) { "LOI: $e" }

    override fun stop() {
        Native.stop()
    }

    override fun destroy() {
        try { Native.stop() } finally { exitProcess(0) }
    }
}
