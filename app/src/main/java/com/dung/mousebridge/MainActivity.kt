package com.dung.mousebridge

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var log: TextView
    private var service: IMouseService? = null
    private lateinit var sensText: TextView
    private var sens = 100
    private val prefs by lazy { getSharedPreferences("mb", MODE_PRIVATE) }

    private var hud: TextView? = null
    private var rec: TextView? = null
    private var recording = false
    private val ui = Handler(Looper.getMainLooper())
    private val windows by lazy { applicationContext.getSystemService(WINDOW_SERVICE) as WindowManager }

    private val tick = object : Runnable {
        override fun run() {
            val view = hud ?: return
            view.text = try { service?.status() ?: "bam BAT truoc" } catch (e: Exception) { "mat ket noi" }
            ui.postDelayed(this, 100)
        }
    }

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(packageName, MouseService::class.java.name))
            .daemon(false)
            .processNameSuffix("mouse")
            .version(15)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = IMouseService.Stub.asInterface(binder)
            turnOn()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
        }
    }

    private val onPermission = Shizuku.OnRequestPermissionResultListener { _, result ->
        log.text = if (result == PackageManager.PERMISSION_GRANTED) "Da cap quyen, bam lai" else "Bi tu choi"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        log = TextView(this).apply { textSize = 18f; text = "San sang (v1.5)" }
        val button = Button(this).apply {
            text = "BAT"
            setOnClickListener { start() }
        }
        val off = Button(this).apply {
            text = "TAT"
            setOnClickListener { turnOff() }
        }
        val copy = Button(this).apply {
            text = "COPY LOG"
            setOnClickListener { copyLog() }
        }
        val overlay = Button(this).apply {
            text = "HUD + GHI MAN"
            setOnClickListener { toggleHud() }
        }
        sens = prefs.getInt("sens", 100)
        sensText = TextView(this).apply { textSize = 18f }
        val slower = Button(this).apply {
            text = "NHAY -"
            setOnClickListener { changeSens(-10) }
        }
        val faster = Button(this).apply {
            text = "NHAY +"
            setOnClickListener { changeSens(10) }
        }
        changeSens(0)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            addView(button)
            addView(off)
            addView(copy)
            addView(overlay)
            addView(slower)
            addView(faster)
            addView(sensText)
            addView(log)
        })
        Shizuku.addRequestPermissionResultListener(onPermission)
    }

    private fun start() {
        if (!Shizuku.pingBinder()) {
            log.text = "Shizuku chua chay"
        } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1)
        } else if (service != null) {
            turnOn()
        } else {
            log.text = "Dang ket noi..."
            Shizuku.bindUserService(args, connection)
        }
    }

    private fun copyLog() {
        val s = service ?: run { log.text = "Bam BAT truoc"; return }
        thread {
            val result = try { s.log() } catch (e: Exception) { "LOI: $e" }
            runOnUiThread {
                val board = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                board.setPrimaryClip(ClipData.newPlainText("log", "MouseBridge v1.5\n$result"))
                log.text = "Da copy, dan vao chat\n" + result.lines().takeLast(8).joinToString("\n")
            }
        }
    }

    // Bang noi tren game (giong bong bong Google dich man hinh)
    private fun toggleHud() {
        if (hud != null) return hideHud()
        if (!Settings.canDrawOverlays(this)) {
            log.text = "Bat quyen hien thi tren ung dung khac, roi quay lai bam HUD"
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        hud = floating(-90, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply {
            typeface = Typeface.MONOSPACE
            minWidth = (200 * resources.displayMetrics.density).toInt()  // khoi co gian lien tuc
        }
        rec = floating(90, 0).apply {
            textSize = 18f
            text = if (recording) "■ DUNG" else "● GHI"
            setOnClickListener { toggleRecord() }
        }
        tick.run()
    }

    private fun floating(offsetY: Int, extra: Int): TextView {
        val view = TextView(applicationContext).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.BLACK)
            textSize = 11f
            setPadding(12, 8, 12, 8)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or extra, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            y = offsetY
            alpha = 0.7f  // Android 12 chan bam xuyen qua neu dam hon 0.8
        }
        windows.addView(view, params)
        return view
    }

    private fun hideHud() {
        ui.removeCallbacks(tick)
        hud?.let { windows.removeView(it) }
        rec?.let { windows.removeView(it) }
        hud = null
        rec = null
    }

    private fun toggleRecord() {
        val s = service ?: return
        val button = rec ?: return
        val start = !recording
        button.isEnabled = false  // dang xu ly, khoi bam 2 lan
        thread {
            val result = try { s.capture(start) } catch (e: Exception) { "LOI: $e" }
            runOnUiThread {
                button.isEnabled = true
                recording = start && result == "REC"
                rec?.text = if (recording) "■ DUNG" else "● GHI"
                if (!recording) Toast.makeText(applicationContext, result, Toast.LENGTH_LONG).show()
                log.text = result
            }
        }
    }

    private fun changeSens(step: Int) {
        sens = (sens + step).coerceIn(30, 300)
        prefs.edit().putInt("sens", sens).apply()
        sensText.text = "Do nhay chuot phai: $sens%"
        val s = service ?: return
        thread { try { s.setSens(sens) } catch (e: Exception) {} }
    }

    private fun turnOn() {
        val s = service ?: return
        log.text = "Dang bat..."
        thread {
            val result = try { s.setSens(sens); s.start() } catch (e: Exception) { "LOI: $e" }
            runOnUiThread { log.text = result }
        }
    }

    private fun turnOff() {
        val s = service ?: return
        thread {
            val result = try { s.stop(); "DA TAT" } catch (e: Exception) { "LOI: $e" }
            runOnUiThread { log.text = result }
        }
    }

    override fun onDestroy() {
        hideHud()
        Shizuku.removeRequestPermissionResultListener(onPermission)
        if (service != null) Shizuku.unbindUserService(args, connection, true)
        super.onDestroy()
    }
}
