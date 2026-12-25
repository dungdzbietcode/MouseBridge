package com.dung.mousebridge

import android.app.Activity
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var log: TextView
    private var service: IMouseService? = null
    private lateinit var sensText: TextView
    private var sens = 100
    private val prefs by lazy { getSharedPreferences("mb", MODE_PRIVATE) }

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(packageName, MouseService::class.java.name))
            .daemon(false)
            .processNameSuffix("mouse")
            .version(12)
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
        log = TextView(this).apply { textSize = 18f; text = "San sang (v1.2)" }
        val button = Button(this).apply {
            text = "BAT"
            setOnClickListener { start() }
        }
        val off = Button(this).apply {
            text = "TAT"
            setOnClickListener { turnOff() }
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
        Shizuku.removeRequestPermissionResultListener(onPermission)
        if (service != null) Shizuku.unbindUserService(args, connection, true)
        super.onDestroy()
    }
}
