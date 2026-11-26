package io.github.qzrsa.dctranslate.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.qzrsa.dctranslate.core.Config
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 悬浮球：一个可拖动的小圆点，轻点切换"自动翻译"，长按打开设置。
 *
 * <p>它不常驻 Discord 进程，而是通过 libxposed service 写入 remote preferences 并触发热重载，
 * 因此 Discord 不需要重启。</p>
 */
class BubbleService : Service(), XposedServiceHelper.OnServiceListener {

    private lateinit var windowManager: WindowManager
    private var bubble: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private val main = Handler(Looper.getMainLooper())

    private var service: XposedService? = null
    private var prefs: SharedPreferences? = null
    private var enabled = true

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        FrameworkClient.add(this)
        startForeground(NOTIFICATION_ID, buildNotification())
        showBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        FrameworkClient.remove(this)
        bubble?.let { runCatching { windowManager.removeView(it) } }
        bubble = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onServiceBind(service: XposedService) {
        this.service = service
        prefs = runCatching { service.getRemotePreferences(Config.GROUP) }.getOrNull()
        enabled = prefs?.getBoolean(Config.KEY_ENABLED, true) ?: true
        main.post { updateBubble() }
    }

    override fun onServiceDied(service: XposedService) {
        if (this.service !== service) return
        this.service = null
        prefs = null
        main.post { updateBubble() }
    }

    private fun showBubble() {
        if (bubble != null) return
        val size = dp(54)
        val view = TextView(this).apply {
            text = "译"
            setTextColor(Color.WHITE)
            textSize = 17f
            gravity = Gravity.CENTER
            background = circleBackground(true)
            elevation = dp(6).toFloat()
        }
        val lp = WindowManager.LayoutParams(
            size,
            size,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = resources.displayMetrics.heightPixels / 2
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        var longPressed = false
        val longPress = Runnable {
            longPressed = true
            openSettings()
        }

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    longPressed = false
                    main.postDelayed(longPress, 500)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                        dragging = true
                        main.removeCallbacks(longPress)
                        lp.x = startX + dx.roundToInt()
                        lp.y = startY + dy.roundToInt()
                        runCatching { windowManager.updateViewLayout(v, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(longPress)
                    if (!dragging && !longPressed) toggle()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(longPress)
                    true
                }
                else -> false
            }
        }

        bubble = view
        params = lp
        runCatching { windowManager.addView(view, lp) }
            .onFailure {
                Toast.makeText(this, "悬浮球添加失败，请检查悬浮窗权限", Toast.LENGTH_SHORT).show()
                stopSelf()
            }
    }

    private fun toggle() {
        val p = prefs
        if (p == null) {
            Toast.makeText(this, "未连接 LSPosed，无法切换", Toast.LENGTH_SHORT).show()
            return
        }
        enabled = !enabled
        p.edit().putBoolean(Config.KEY_ENABLED, enabled).commit()
        updateBubble()
        hotReload()
        Toast.makeText(this, if (enabled) "自动翻译：开" else "自动翻译：关", Toast.LENGTH_SHORT).show()
    }

    private fun hotReload() {
        val s = service ?: return
        val targets = runCatching { s.runningTargets.orEmpty() }.getOrDefault(emptyList())
        for (target in targets) {
            val name = runCatching { target.processName }.getOrNull() ?: continue
            if (!name.startsWith("com.discord")) continue
            runCatching { s.hotReloadModule(target, android.os.Bundle()) { _, _ -> } }
        }
    }

    private fun updateBubble() {
        bubble?.let {
            it.background = circleBackground(enabled)
            it.alpha = if (enabled) 1f else 0.75f
            it.text = if (enabled) "译" else "关"
        }
    }

    private fun circleBackground(on: Boolean): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(if (on) 0xFF5865F2.toInt() else 0xFF6B7280.toInt())
        setStroke(dp(2), if (on) 0x66FFFFFF else 0x33FFFFFF)
    }

    private fun openSettings() {
        val intent = Intent(this, SettingsActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "翻译悬浮球",
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = "保持悬浮球可用"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
        val pending = PendingIntent.getActivity(
            this,
            0,
            Intent(this, SettingsActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Discord 翻译+")
            .setContentText("悬浮球运行中，轻点切换自动翻译")
            .setSmallIcon(android.R.drawable.ic_menu_sort_by_size)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    companion object {
        private const val CHANNEL_ID = "translate_bubble"
        private const val NOTIFICATION_ID = 1024
    }
}
