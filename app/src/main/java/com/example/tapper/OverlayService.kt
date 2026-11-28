package com.example.tapper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

class OverlayService : Service() {

    companion object {
        @Volatile
        var running = false
            private set

        private const val ACTION_STOP = "com.example.tapper.STOP"
        private const val CHANNEL_ID = "tapper"
        private const val NOTIF_ID = 1
        private const val BUTTON_COUNT = 5
        private const val BUTTON_DP = 56f
        private const val IDLE_COLOR = 0x80FF0000.toInt()   // translucent red
        private const val PREFS = "tap_positions"
    }

    private lateinit var wm: WindowManager
    private val prefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    private val density by lazy { resources.displayMetrics.density }
    private val views = mutableListOf<Pair<View, WindowManager.LayoutParams>>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startInForeground()
        for (i in 0 until BUTTON_COUNT) addButton(i)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        views.forEach { (view, _) -> runCatching { wm.removeView(view) } }
        views.clear()
        super.onDestroy()
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Tapper", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopPi = PendingIntent.getService(
            this, 0,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Tapper is running")
            .setContentText("Tap buttons are showing over other apps")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .addAction(0, "Stop", stopPi)
            .build()

        val type = if (Build.VERSION.SDK_INT >= 34) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else 0
        ServiceCompat.startForeground(this, NOTIF_ID, notification, type)
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun addButton(index: Int) {
        val size = (BUTTON_DP * density).toInt()
        val defaultX = (40 * density).toInt() + index * (size + (12 * density).toInt())
        val defaultY = (200 * density).toInt()

        val view = TextView(this).apply {
            text = "#${index + 1}"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 14f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(IDLE_COLOR)
            }
        }

        val lp = WindowManager.LayoutParams(
            size, size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("x$index", defaultX)
            y = prefs.getInt("y$index", defaultY)
        }

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!moved && (dx * dx + dy * dy) > slop * slop) moved = true
                    if (moved) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        wm.updateViewLayout(v, lp)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        savePosition(index, lp)
                    } else {
                        tapThrough(lp)
                    }
                    true
                }
                else -> false
            }
        }

        wm.addView(view, lp)
        views.add(view to lp)
    }

    /**
     * Makes the overlay pass touches through, dispatches a tap at the button's
     * center so it lands on the app underneath, then restores touchability.
     */
    private fun tapThrough(lp: WindowManager.LayoutParams) {
        val x = lp.x + lp.width / 2f
        val y = lp.y + lp.height / 2f

        setOverlaysTouchable(false)
        val service = ClickerAccessibilityService.instance
        val dispatched = service?.performTap(x, y) { setOverlaysTouchable(true) } ?: false
        if (!dispatched) {
            setOverlaysTouchable(true)
            Toast.makeText(this, "Enable the Tapper accessibility service first", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setOverlaysTouchable(touchable: Boolean) {
        for ((view, lp) in views) {
            lp.flags = if (touchable) {
                lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            } else {
                lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            runCatching { wm.updateViewLayout(view, lp) }
        }
    }

    private fun savePosition(index: Int, lp: WindowManager.LayoutParams) {
        prefs.edit().putInt("x$index", lp.x).putInt("y$index", lp.y).apply()
    }
}