package com.kai.stdtrig

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast

class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var bg: HandlerThread? = null
    private var prefs: SharedPreferences? = null
    private var engine: TriggerEngine? = null
    private var person: PersonDetector? = null
    private var wm: WindowManager? = null
    private var draw: DrawOverlay? = null
    private var panel: Panel? = null
    private val markers = ArrayList<TextView>()
    private var frameCount = 0
    private var fpsT = 0L
    private var fps = 0
    private var sw = 0
    private var sh = 0

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        when (i?.action) {
            "stop" -> { cleanup(); stopSelf(); return START_NOT_STICKY }
            "start" -> start(i)
        }
        return START_NOT_STICKY
    }

    private fun start(i: Intent) {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "нет разрешения оверлея", Toast.LENGTH_LONG).show()
            stopSelf(); return
        }
        startForegroundNotif()
        val code = i.getIntExtra("code", 0)
        @Suppress("DEPRECATION")
        val data = i.getParcelableExtra("data") as Intent? ?: run { stopSelf(); return }
        prefs = getSharedPreferences("stdtrig", Context.MODE_PRIVATE)
        engine = TriggerEngine(prefs!!)
        screenSize()
        try {
            person = PersonDetector(this)
        } catch (t: Throwable) {
            Toast.makeText(this, "детектор не загрузился: " + t.message, Toast.LENGTH_LONG).show()
            stopSelf(); return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projection = mpm.getMediaProjection(code, data)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { cleanup(); stopSelf() }
        }, Handler(mainLooper))
        addOverlays()
        bg = HandlerThread("cap").also { it.start() }
        reader = ImageReader.newInstance(PersonDetector.CapW, PersonDetector.CapH, PixelFormat.RGBA_8888, 2)
        vd = projection?.createVirtualDisplay(
            "cap", PersonDetector.CapW, PersonDetector.CapH, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader?.surface, null, null
        )
        reader?.setOnImageAvailableListener({ process() }, Handler(bg!!.looper))
        if (TriggerA11y.instance == null) Toast.makeText(this, "служба доступности выключена", Toast.LENGTH_LONG).show()
    }

    private fun screenSize(): Pair<Int, Int> {
        if (sw == 0) {
            val w = getSystemService(WindowManager::class.java)
            if (Build.VERSION.SDK_INT >= 30) {
                val b = w.currentWindowMetrics.bounds
                sw = b.width(); sh = b.height()
            } else {
                val d = DisplayMetrics()
                @Suppress("DEPRECATION")
                w.getDefaultDisplay().getRealMetrics(d)
                sw = d.widthPixels; sh = d.heightPixels
            }
        }
        return sw to sh
    }

    private fun addOverlays() {
        val e = engine!!
        val d = DrawOverlay(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        wm?.addView(d, lp)
        draw = d

        val p = Panel(this)
        p.state = { (engine?.enabled ?: false) to (engine?.mode ?: 0) }
        p.gainText = { engine?.gainLabel() ?: "x1" }
        p.onToggle = { engine?.let { it.enabled = !it.enabled; it.save() }; p.refresh() }
        p.onMode = { engine?.let { it.mode = (it.mode + 1) % 3; it.save() }; p.refresh() }
        p.onGain = { engine?.let { it.gainIdx = (it.gainIdx + 1) % it.gains.size; it.save() }; p.refresh() }
        val plp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 24; y = 360 }
        p.attach(wm!!, plp)
        wm?.addView(p, plp)
        panel = p
        p.refresh()

        markers.clear()
        markers.add(addMarker(0xFFFF4444.toInt(), e.fireX, e.fireY, sw * 0.87f, sh * 0.90f) { x, y ->
            e.fireX = x; e.fireY = y; e.save()
        })
        markers.add(addMarker(0xFF44FF66.toInt(), e.aimX, e.aimY, sw / 2f, sh / 2f) { x, y ->
            e.aimX = x; e.aimY = y; e.save()
        })
    }

    private fun addMarker(color: Int, sx0: Float, sy0: Float, defX: Float, defY: Float, drop: (Float, Float) -> Unit): TextView {
        val m = TextView(this)
        val size = (64 * resources.displayMetrics.density).toInt()
        m.text = "●"
        m.textSize = 26f
        m.gravity = Gravity.CENTER
        m.setTextColor(color)
        m.setBackgroundColor(0x22000000)
        val lp = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        lp.x = ((if (sx0 >= 0f) sx0 else defX) - size / 2f).toInt()
        lp.y = ((if (sy0 >= 0f) sy0 else defY) - size / 2f).toInt()
        var offX = 0f
        var offY = 0f
        m.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { offX = ev.rawX - lp.x; offY = ev.rawY - lp.y; true }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (ev.rawX - offX).toInt(); lp.y = (ev.rawY - offY).toInt()
                    wm?.updateViewLayout(m, lp); true
                }
                MotionEvent.ACTION_UP -> { drop(lp.x + size / 2f, lp.y + size / 2f); true }
                else -> false
            }
        }
        wm?.addView(m, lp)
        return m
    }

    private fun process() {
        val img = reader?.acquireLatestImage() ?: return
        try {
            val pl = img.planes[0]
            val pd = person ?: return
            val e = engine ?: return
            val full = pd.bitmapOf(pl, PersonDetector.CapH)
            val fw = full.width
            val fh = full.height
            val aimSx = if (e.aimX >= 0f) e.aimX else sw / 2f
            val aimSy = if (e.aimY >= 0f) e.aimY else sh / 2f
            val roiW = (fw * 0.42f).toInt()
            val roiH = (fh * 0.62f).toInt()
            val ccx = (aimSx / sw * fw).toInt().coerceIn(roiW / 2, fw - roiW / 2)
            val ccy = (aimSy / sh * fh).toInt().coerceIn(roiH / 2, fh - roiH / 2)
            val x0 = ccx - roiW / 2
            val y0 = ccy - roiH / 2
            val roi = pd.crop(full, x0, y0, roiW, roiH)
            val raw = pd.detect(roi)
            val kx = sw / fw.toFloat()
            val ky = sh / fh.toFloat()
            val tg = ArrayList<TriggerEngine.Target>(raw.size)
            for (r in raw) {
                if (pd.isTeammate(pl.buffer, pl.rowStride, r, x0, y0, roiW, roiH)) continue
                tg.add(
                    TriggerEngine.Target(
                        (x0 + r.left * roiW) * kx,
                        (y0 + r.top * roiH) * ky,
                        (x0 + r.right * roiW) * kx,
                        (y0 + r.bottom * roiH) * ky
                    )
                )
            }
            val st = e.tick(tg, sw, sh)
            if (st.fire) TriggerA11y.instance?.tap(e.fireX, e.fireY)
            if (st.aimDx != 0f || st.aimDy != 0f) {
                TriggerA11y.instance?.swipe(e.aimX, e.aimY, e.aimX + st.aimDx, e.aimY + st.aimDy, 60)
            }
            frameCount++
            val now = SystemClock.uptimeMillis()
            if (now - fpsT >= 1000) { fps = frameCount; frameCount = 0; fpsT = now }
            val rl = x0 * kx
            val rt = y0 * ky
            val rr = (x0 + roiW) * kx
            val rb = (y0 + roiH) * ky
            draw?.let { d ->
                d.post {
                    d.targets = tg
                    d.mode = e.mode
                    d.armed = e.enabled
                    d.a11y = TriggerA11y.instance != null
                    d.fps = fps
                    d.roiL = rl; d.roiT = rt; d.roiR = rr; d.roiB = rb
                    d.aimX = if (e.aimX >= 0f) e.aimX else sw / 2f
                    d.aimY = if (e.aimY >= 0f) e.aimY else sh / 2f
                    d.invalidate()
                }
            }
        } finally {
            img.close()
        }
    }

    private fun startForegroundNotif() {
        val ch = "s2t"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(ch, "stdtrig", NotificationManager.IMPORTANCE_LOW))
        val n: Notification = Notification.Builder(this, ch)
            .setContentTitle("stdtrig")
            .setContentText("armed")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)
    }

    private fun cleanup() {
        try { draw?.let { wm?.removeView(it) } } catch (_: Throwable) {}
        try { panel?.let { wm?.removeView(it) } } catch (_: Throwable) {}
        for (m in markers) try { wm?.removeView(m) } catch (_: Throwable) {}
        markers.clear()
        draw = null; panel = null
        person = null
        try { vd?.release() } catch (_: Throwable) {}
        vd = null
        try { reader?.close() } catch (_: Throwable) {}
        reader = null
        try { projection?.stop() } catch (_: Throwable) {}
        projection = null
        bg?.quitSafely(); bg = null
        stopForeground(true)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }
}
