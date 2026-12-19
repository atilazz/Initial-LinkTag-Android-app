package com.linktag.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class FloatingOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var isMenuOpen = false

    companion object {
        const val ACTION_START = "com.linktag.app.OVERLAY_START"
        const val ACTION_STOP = "com.linktag.app.OVERLAY_STOP"
        private const val CHANNEL_ID = "linktag_overlay_channel"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (overlayView == null) {
            showOverlay()
        }
        isRunning = true
        return START_STICKY
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    private fun showOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_floating_bubble, null)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 320
        }

        val store = LinkTagStore(this)
        val bubble = view.findViewById<View>(R.id.overlayBubbleButton)
        val menu = view.findViewById<View>(R.id.overlayMenuContainer)
        val btnSmartCopy = view.findViewById<android.widget.TextView>(R.id.btnOverlaySmartCopy)
        val btnAutoToggle = view.findViewById<android.widget.TextView>(R.id.btnOverlayAutoToggle)
        val btnClipboard = view.findViewById<View>(R.id.btnOverlayClipboard)
        val btnClose = view.findViewById<View>(R.id.btnOverlayClose)

        fun refreshMenuLabels() {
            val autoOn = store.isAutoSaveEnabled()
            val autoCode = store.getAutoCode()
            btnSmartCopy.text = if (autoOn) "اتو ($autoCode)" else "کپی هوشمند"
            btnAutoToggle.text = if (autoOn) "دستی؟" else "اتو؟"
        }
        refreshMenuLabels()

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        bubble.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 12 || abs(dy) > 12) {
                        moved = true
                        lp.x = startX + dx
                        lp.y = (startY + dy).coerceAtLeast(80)
                        windowManager?.updateViewLayout(view, lp)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        isMenuOpen = !isMenuOpen
                        if (isMenuOpen) refreshMenuLabels()
                        menu.visibility = if (isMenuOpen) View.VISIBLE else View.GONE
                    } else {
                        val screenWidth = resources.displayMetrics.widthPixels
                        lp.x = if (lp.x + view.width / 2 < screenWidth / 2) 16 else screenWidth - bubble.width - 16
                        windowManager?.updateViewLayout(view, lp)
                    }
                    true
                }

                else -> false
            }
        }

        btnSmartCopy.setOnClickListener {
            isMenuOpen = false
            menu.visibility = View.GONE
            val service = LinkAccessibilityService.instance
            if (service != null) {
                service.triggerSmartCapture()
            } else {
                Toast.makeText(
                    this,
                    "سرویس دسترسی خاموش است؛ از کلیپ‌بورد باز شد.",
                    Toast.LENGTH_SHORT
                ).show()
                openClipboardQuickTag(store.isAutoSaveEnabled())
            }
        }

        btnAutoToggle.setOnClickListener {
            val next = !store.isAutoSaveEnabled()
            store.setAutoSaveEnabled(next)
            refreshMenuLabels()
            Toast.makeText(
                this,
                if (next) "حالت ذخیره خودکار فعال شد (کد ${store.getAutoCode()})"
                else "حالت دستی فعال شد",
                Toast.LENGTH_SHORT
            ).show()
        }

        btnClipboard.setOnClickListener {
            isMenuOpen = false
            menu.visibility = View.GONE
            openClipboardQuickTag(store.isAutoSaveEnabled())
        }

        btnClose.setOnClickListener {
            stopSelf()
        }

        params = lp
        overlayView = view
        windowManager?.addView(view, lp)
    }

    private fun openClipboardQuickTag(autoSave: Boolean) {
        val intent = Intent(this, QuickTagActivity::class.java).apply {
            action = QuickTagActivity.ACTION_QUICK_TAG
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TASK or
                Intent.FLAG_ACTIVITY_NO_ANIMATION
            putExtra(QuickTagActivity.EXTRA_READ_CLIPBOARD, true)
            putExtra(QuickTagActivity.EXTRA_AUTO_SAVE, autoSave)
        }
        startActivity(intent)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "دکمه شناور LinkTag",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "اعلان پایدار برای فعال نگه داشتن دکمه شناور کپی لینک"
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_link_bubble)
            .setContentTitle("دکمه شناور LinkTag فعال است")
            .setContentText("برای کپی و کدگذاری لینک روی دکمه شناور بزنید")
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(R.drawable.ic_close, "بستن", stopIntent)
            .build()
    }

    override fun onDestroy() {
        overlayView?.let {
            try {
                windowManager?.removeView(it)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        params = null
        isRunning = false
        super.onDestroy()
    }
}
