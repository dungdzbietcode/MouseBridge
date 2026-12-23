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

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(packageName, MouseService::class.java.name))
            .daemon(false)
            .processNameSuffix("mouse")
            .version(6)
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
        log = TextView(this).apply { textSize = 18f; text = "San sang" }
        val button = Button(this).apply {
            text = "BAT"
            setOnClickListener { start() }
        }
        val off = Button(this).apply {
            text = "TAT"
            setOnClickListener { turnOff() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            addView(button)
            addView(off)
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

    private fun turnOn() {
        val s = service ?: return
        log.text = "Dang bat..."
        thread {
            val result = try { s.start() } catch (e: Exception) { "LOI: $e" }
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
