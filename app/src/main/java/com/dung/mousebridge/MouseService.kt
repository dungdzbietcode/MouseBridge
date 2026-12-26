package com.dung.mousebridge

import android.os.SystemClock
import android.system.OsConstants
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.hypot
import kotlin.system.exitProcess

private object Native {
    init { System.loadLibrary("mouse") }
    external fun start(injector: Injector): String
    external fun stop()
}

@Volatile private var sens = 100

// Nhat ky de tim loi: COPY LOG trong app, va luu file khi dung ghi man
private object Diary {
    private val lines = ArrayDeque<String>()
    @Volatile private var start = SystemClock.uptimeMillis()

    fun time() = "%.2f".format(Locale.US, (SystemClock.uptimeMillis() - start) / 1000.0)

    @Synchronized fun add(text: String) {
        lines.addLast("${time()} $text")
        if (lines.size > 3000) lines.removeFirst()
    }

    @Synchronized fun reset() {
        lines.clear()
        start = SystemClock.uptimeMillis()
    }

    @Synchronized fun dump(last: Int = 3000) = lines.toList().takeLast(last).joinToString("\n")
}

// Trang thai hien tren HUD
private object Hud {
    @Volatile var held = false   // nut phai tren chuot that
    @Volatile var drag = false   // app dang xoay camera
    @Volatile var mouse = "0,0"  // chuot di trong 0.1s vua roi
    @Volatile var pos = "-"      // toa do con tro ao khi dang xoay
}

// Duoc goi tu luong native: action 0 = giu chuot phai, 1 = nha, 2 = re, 3 = lag, 4 = chuot nhay,
// 5 = chuot that bam/nha, >= 10 = mau moi 0.1s (10 + 1 neu dang de + 2 neu dang xoay)
// Bom su kien CHUOT (khong phai cham) de game khong doi sang che do cam ung
class Injector {
    private var x = 0f
    private var y = 0f
    private var w = 0f
    private var h = 0f
    private var downTime = 0L
    private var lastMove = 0L
    private var speed = 0f

    fun touch(action: Int, dx: Int, dy: Int) {
        when (action) {
            0 -> press()
            1 -> release()
            3 -> Diary.add("LAG: mat su kien chuot")
            4 -> Diary.add("CHUOT NHAY: nha ${dx}ms roi giu lai (bo qua)")
            5 -> {
                Hud.held = dx == 1
                Diary.add(if (dx == 1) "CHUOT XUONG (sau khi nha ${dy}ms)" else "CHUOT LEN (da de ${dy}ms)")
            }
            2 -> drag(dx.toFloat(), dy.toFloat())
            else -> sample(action - 10, dx, dy)
        }
    }

    private fun sample(flags: Int, dx: Int, dy: Int) {
        Hud.held = flags and 1 != 0
        Hud.drag = flags and 2 != 0
        Hud.mouse = "$dx,$dy"
        Hud.pos = if (Hud.drag) "${x.toInt()},${y.toInt()}" else "-"
        if (flags != 0 || dx != 0 || dy != 0) {
            Diary.add(". de=${flags and 1} xoay=${flags shr 1} re=$dx,$dy @${Hud.pos}")
        }
    }

    private fun press() {
        Diary.add("GIU phai")
        val type = Class.forName("android.hardware.display.DisplayManagerGlobal")
        val manager = type.getMethod("getInstance").invoke(null)
        val info = type.getMethod("getDisplayInfo", Int::class.javaPrimitiveType).invoke(manager, 0)!!
        w = info.javaClass.getField("logicalWidth").getInt(info).toFloat()
        h = info.javaClass.getField("logicalHeight").getInt(info).toFloat()
        grab()
    }

    private fun grab() {
        // Luon bam tu giua man hinh, khong de trung thanh dieu huong / ria man hinh
        x = w * 0.5f
        y = h * 0.5f
        downTime = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_HOVER_MOVE, 0)
        send(MotionEvent.ACTION_DOWN, RIGHT)
        send(MotionEvent.ACTION_BUTTON_PRESS, RIGHT, button = RIGHT)
    }

    // Tang toc giong Android lam voi chuot that / shiftlock (500..3000 px/s, toi da x3)
    private fun accel(dx: Float, dy: Float): Float {
        val now = SystemClock.uptimeMillis()
        val dt = now - lastMove
        lastMove = now
        if (dt > 100) { speed = 0f; return 1f }
        // Lay trung binh voi lan truoc: Bluetooth gui theo cum lam camera giat
        speed = (speed + hypot(dx, dy) * 1000f / maxOf(dt, 16L)) / 2f
        return 1f + ((speed - 500f) / 2500f).coerceIn(0f, 1f) * 2f
    }

    private fun drag(dx: Float, dy: Float) {
        val k = accel(dx, dy) * sens / 100f
        x += dx * k
        y += dy * k
        if (!move(dx * k, dy * k)) {
            // Android da huy cu keo (chuot/cam ung khac chen ngang): keo lai
            if (SystemClock.uptimeMillis() - downTime > 100) {
                Diary.add("Android HUY keo -> keo lai")
                grab()
                x += dx * k
                y += dy * k
                move(dx * k, dy * k)
            }
        }
    }

    private fun move(dx: Float, dy: Float) = send(MotionEvent.ACTION_MOVE, RIGHT, dx = dx, dy = dy)

    private fun release() {
        Diary.add("NHA phai (chuot gui)")
        // Keo xa thi con tro ao chay ra ngoai man hinh, Android KHONG giao lenh "nha nut"
        // cho game -> dinh chuot. Phai keo no vao trong TRUOC khi nha.
        x = x.coerceIn(w * 0.1f, w * 0.9f)
        y = y.coerceIn(h * 0.1f, h * 0.9f)
        // Cu keo bi huy thi game chua nhan lenh nha -> keo lai roi moi nha (het dinh chuot)
        if (!buttonUp()) {
            Diary.add("nha hut -> keo lai roi nha")
            grab()
            buttonUp()
        }
        send(MotionEvent.ACTION_UP, 0)
        // Chuot that: sau khi nha, Android gui them 1 HOVER khong giu nut
        send(MotionEvent.ACTION_HOVER_MOVE, 0)
    }

    private fun buttonUp() = send(MotionEvent.ACTION_BUTTON_RELEASE, 0, button = RIGHT)

    private fun send(action: Int, state: Int, button: Int = 0, dx: Float = 0f, dy: Float = 0f): Boolean {
        val props = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
        val coords = MotionEvent.PointerCoords().also {
            it.x = x
            it.y = y
            it.pressure = if (state != 0) 1f else 0f
            it.size = 1f
            it.setAxisValue(MotionEvent.AXIS_RELATIVE_X, dx)
            it.setAxisValue(MotionEvent.AXIS_RELATIVE_Y, dy)
        }
        val event = MotionEvent.obtain(
            downTime, SystemClock.uptimeMillis(), action, 1, arrayOf(props), arrayOf(coords),
            0, state, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0
        )
        if (button != 0) {
            MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType)
                .invoke(event, button)
        }
        // Mode 1 = cho ket qua, de biet Android co bo su kien khong
        val ok = try {
            inject.invoke(inputManager, event, 1) as Boolean
        } catch (e: Exception) {
            false
        }
        event.recycle()
        if (!ok && action != MotionEvent.ACTION_MOVE) {
            Diary.add("Android tu choi ${MotionEvent.actionToString(action)}")
        }
        return ok
    }

    private val inputType by lazy { Class.forName("android.hardware.input.InputManager") }
    private val inputManager by lazy { inputType.getMethod("getInstance").invoke(null) }
    private val inject by lazy {
        inputType.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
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

    override fun log(): String = Diary.dump(300)

    override fun status(): String =
        "${Diary.time()}s ${if (recorder?.isAlive == true) "REC" else ""}\n" +
            "chuot phai: ${if (Hud.held) "DE" else "nha"} | xoay: ${if (Hud.drag) "CO" else "khong"}\n" +
            "re: ${Hud.mouse}  @${Hud.pos}"

    @Volatile private var recorder: Process? = null
    private var recName = ""
    private var recPid = 0

    @Synchronized override fun capture(on: Boolean): String = try {
        if (on) startRecord() else stopRecord()
    } catch (e: Exception) {
        "LOI: $e"
    }

    private fun startRecord(): String {
        if (recorder?.isAlive == true) return "REC"
        recName = "/sdcard/Download/mb_" + SimpleDateFormat("HHmmss", Locale.US).format(Date())
        Diary.reset()  // gio tren HUD = gio trong nhat ky
        // sh in PID cua no roi bien thanh screenrecord -> sau nay chi dung dung cai minh bat
        val command = "echo \$\$; exec /system/bin/screenrecord --bit-rate 2000000 \"\$0\""
        val p = ProcessBuilder("/system/bin/sh", "-c", command, "$recName.mp4").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader()
        val first = out.readLine().orEmpty()
        recPid = first.toIntOrNull() ?: return "GHI LOI: $first".also { p.destroy() }
        if (p.waitFor(700, TimeUnit.MILLISECONDS)) return "GHI LOI: " + out.readText().take(200)
        recorder = p
        return "REC"
    }

    private fun stopRecord(): String {
        val p = recorder ?: return "Chua ghi"
        recorder = null
        if (p.isAlive) {
            // Gui SIGINT de screenrecord dong file video dang hoang (toi da 3 phut)
            android.os.Process.sendSignal(recPid, OsConstants.SIGINT)
            p.waitFor(5, TimeUnit.SECONDS)
        }
        File("$recName.txt").writeText("MouseBridge v1.5\n" + Diary.dump())
        return "Da luu trong Download: ${File(recName).name}.mp4 va .txt"
    }

    override fun setSens(percent: Int) {
        sens = percent
    }

    override fun destroy() {
        try {
            capture(false)
            Native.stop()
        } finally {
            exitProcess(0)
        }
    }
}
