package com.kai.stdtrig

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private val req = 1001

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(48, 96, 48, 48)
        }
        fun label(t: String) = TextView(this).apply { text = t; textSize = 15f; setPadding(0, 24, 0, 8) }
        fun button(t: String, c: () -> Unit) = Button(this).apply { text = t; setOnClickListener { c() } }

        box.addView(label("1. Разреши оверлей"))
        box.addView(button("Оверлей") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        box.addView(label("2. Включи службу доступности stdtrig"))
        box.addView(button("Доступность") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        box.addView(label("3. Запуск (игра уже открыта)"))
        box.addView(button("Старт") {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            startActivityForResult(mpm.createScreenCaptureIntent(), req)
        })
        box.addView(button("Стоп") {
            startService(Intent(this, CaptureService::class.java).setAction("stop"))
        })
        setContentView(box)

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 7)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(rq: Int, rs: Int, d: Intent?) {
        super.onActivityResult(rq, rs, d)
        if (rq == req && rs == RESULT_OK && d != null) {
            val i = Intent(this, CaptureService::class.java).setAction("start")
            i.putExtra("code", rs)
            i.putExtra("data", d)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        }
    }
}
