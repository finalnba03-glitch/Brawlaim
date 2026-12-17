package com.smith.brawlaim

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread

class CaptureService : Service() {

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val detector by lazy { EntityDetector(applicationContext) }
    private val tileDetector by lazy { TileDetector(applicationContext) }
    private var lastFire = 0L
    private var lastDrive = 0L
    private var lastTile = 0L
    private var lastMvx = 0f
    private var lastMvy = 0f
    private var lastFiredAt = 0L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotif()
        val resCode = intent?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>("data") ?: return START_NOT_STICKY
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mgr.getMediaProjection(resCode, data)
        try {
            startCapture()
        } catch (t: Throwable) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    private fun startCapture() {
        thread = HandlerThread("capture").also { it.start() }
        handler = Handler(thread!!.looper)

        val m = resources.displayMetrics
        val w = m.widthPixels
        val h = m.heightPixels

        // Android 14+ requires a registered callback before createVirtualDisplay.
        projection!!.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                display?.release()
                display = null
            }
        }, handler)

        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        display = projection!!.createVirtualDisplay(
            "brawlaim", w, h, m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader!!.surface, null, handler
        )

        reader!!.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                if (!Config.enabled) return@setOnImageAvailableListener
                val frame = toBitmap(img)
                var canvas: Canvas? = null
                var ps = 1f
                if (Config.previewOn) {
                    val pw = (frame.width / 4).coerceAtLeast(1)
                    val ph = (frame.height / 4).coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
                    val c = Canvas(bmp)
                    c.drawBitmap(frame, null, Rect(0, 0, pw, ph), null)
                    canvas = c
                    ps = pw.toFloat() / frame.width
                    Config.previewBmp = bmp
                }
                val now = System.currentTimeMillis()
                Brawlers.ensure(applicationContext)

                // entities every frame
                val entWorld = detector.scan(frame, now, canvas, ps)

                // terrain every ~250 ms on a downscaled copy
                if (now - lastTile >= 250L) {
                    lastTile = now
                    val tw = 640
                    val th = (640f * frame.height / frame.width).toInt().coerceAtLeast(1)
                    val small = Bitmap.createScaledBitmap(frame, tw, th, true)
                    val terr = tileDetector.scan(small)
                    small.recycle()
                    // terrain boxes are in the small bitmap's pixels -> rescale to full-res
                    val sxT = frame.width.toFloat() / tw
                    val syT = frame.height.toFloat() / th
                    fun up(list: List<EBox>) = list.map {
                        EBox(it.x1 * sxT, it.y1 * syT, it.x2 * sxT, it.y2 * syT, it.conf, it.cls)
                    }
                    Config.world = entWorld.copy(
                        walls = up(terr.walls),
                        bushes = up(terr.bushes),
                        water = up(terr.water),
                        gas = up(terr.gas)
                    )
                } else {
                    Config.world = entWorld.copy(
                        walls = Config.world.walls,
                        bushes = Config.world.bushes,
                        water = Config.world.water,
                        gas = Config.world.gas
                    )
                }

                // aim target for HUD/legacy pad
                val pcx = Config.world.player?.cx ?: (frame.width / 2f)
                val pcy = Config.world.player?.cy ?: (frame.height / 2f)
                val nearest = Config.world.enemies.minByOrNull {
                    kotlin.math.hypot((it.cx - pcx).toDouble(), (it.cy - pcy).toDouble())
                }
                if (nearest != null) {
                    Config.lastTx = nearest.cx
                    Config.lastTy = nearest.cy
                    Config.lastFound = true
                } else {
                    Config.lastFound = false
                }

                if (Config.enabled && Config.mode != Config.MODE_OFF) {
                    val act = Play.tick(frame, now)
                    Config.aimInfo = act.archetype
                    // ~55 ms cadence keeps the stick "pressed" continuously; firing needs a 150 ms window
                    val due = if (lastFiredAt > 0L && now - lastFiredAt < 150L) false
                              else (act.fire || now - lastDrive >= 55L)
                    if (due) {
                        lastDrive = now
                        if (act.fire) lastFiredAt = now
                        val svc = AimAccessibilityService.instance
                        if (svc != null) {
                            if (act.useHyper || act.useSuper) svc.tap(Config.superBtnX, Config.superBtnY)
                            if (act.useGadget) svc.tap(Config.gadgetBtnX, Config.gadgetBtnY)
                            svc.drive(act.mvx, act.mvy, act.fire, act.aimDx, act.aimDy)
                        }
                    }
                }
                frame.recycle()
            } catch (_: Exception) {
            } finally {
                img.close()
            }
        }, handler)
    }

    private fun toBitmap(img: android.media.Image): Bitmap {
        val plane = img.planes[0]
        val rowPadding = plane.rowStride - plane.pixelStride * img.width
        val paddedWidth = img.width + rowPadding / plane.pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, img.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, img.width, img.height)
        padded.recycle()
        return cropped
    }

    private fun startForegroundNotif() {
        val ch = "brawlaim"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(NotificationChannel(ch, "BrawlAim", NotificationManager.IMPORTANCE_LOW))
        }
        startForeground(1, Notification.Builder(this, ch)
            .setContentTitle("BrawlAim running")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build())
    }

    override fun onDestroy() {
        display?.release()
        reader?.close()
        thread?.quitSafely()
        projection?.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
