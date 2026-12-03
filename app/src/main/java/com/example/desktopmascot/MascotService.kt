package com.example.desktopmascot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

class MascotService : Service() {

    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())

    private val actors = HashMap<Int, MascotActor>()
    private var enableWalk = true
    private var homeOnly = true
    private var sleepTimeoutMs = 180_000L
    private var isHiddenByApp = false
    private var isScreenOn = true
    private var launcherPackages = setOf<String>()
    private var lastBumpTime = 0L
    private var isLoopsRunning = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenOn = false
                    updateActiveLoops()
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenOn = true
                    updateActiveLoops()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!MascotStorage.isAnyCharActive(this)) {
            stopSelf()
            return
        }
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        isScreenOn = pm?.isInteractive ?: true

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        registerReceiver(screenReceiver, filter)

        startForegroundNotif()
        cacheLaunchers()
        reloadGlobalConfig()
        syncSlots()
        updateActiveLoops()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!MascotStorage.isAnyCharActive(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            "ACTION_SYNC_SLOTS" -> {
                syncSlots()
                updateActiveLoops()
            }
            "ACTION_UPDATE_SIZE" -> actors.values.forEach { it.updateSize() }
            "ACTION_RELOAD_IMAGES" -> actors.values.forEach { it.reloadImages() }
            "ACTION_RELOAD_CONFIG" -> {
                reloadGlobalConfig()
                actors.values.forEach { it.reloadConfig() }
                updateActiveLoops()
            }
        }
        return START_STICKY
    }

    private fun reloadGlobalConfig() {
        val p = MascotStorage.prefs(this)
        enableWalk = p.getBoolean("enable_walk", true)
        homeOnly = p.getBoolean("home_only_mode", true)
        val sec = MascotStorage.getSleepTimeoutSec(this)
        sleepTimeoutMs = if (sec <= 0) Long.MAX_VALUE else sec * 1000L
    }

    private fun syncSlots() {
        val p = MascotStorage.prefs(this)
        for (id in 1..2) {
            val active = p.getBoolean("c${id}_active", false)
            if (active && !actors.containsKey(id)) {
                actors[id] = MascotActor(
                    context = this,
                    wm = wm,
                    handler = handler,
                    charId = id,
                    onDragMove = { checkCollision() },
                    isHiddenCheck = { isHiddenByApp || !isScreenOn }
                )
            } else if (!active && actors.containsKey(id)) {
                actors.remove(id)?.destroy()
            }
        }
        if (actors.isEmpty()) stopSelf()
    }

    private fun updateActiveLoops() {
        handler.removeCallbacks(homeCheckLoop)
        if (!isScreenOn || actors.isEmpty()) {
            pauseAnimationLoops()
            return
        }

        if (homeOnly) {
            handler.post(homeCheckLoop)
        } else if (isHiddenByApp) {
            isHiddenByApp = false
            actors.values.forEach { it.imageView.visibility = View.VISIBLE }
        }

        if (isHiddenByApp) {
            pauseAnimationLoops()
        } else {
            resumeAnimationLoops()
        }
    }

    private fun resumeAnimationLoops() {
        if (isLoopsRunning) return
        isLoopsRuif (ev.eventType == 1) lastPkg = ev.packageName
}
if (lastPkg == null || lastPkg == "com.android.systemui") return !isHiddenByApp
return lastPkg == packageName || launcherPackages.contains(lastPkg)
}
private fun startForegroundNotif() {
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
getSystemService(NotificationManager::class.java).createNotificationChannel(
NotificationChannel("MascotCh", "HAKONIWA", NotificationManager.IMPORTANCE_LOW)
)
}
val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, "MascotCh") else @Suppress("DEPRECATION") Notification.Builder(this)
val n = b.setContentTitle("HAKONIWA").setContentText("箱庭でお散歩中です").setSmallIcon(R.drawable.applicationicon).setContentIntent(pi).build()
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
} else {
startForeground(1, n)
}
}
private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
override fun onDestroy() {
super.onDestroy()
try {
unregisterReceiver(screenReceiver)
} catch (_: Exception) {
}
pauseAnimationLoops()
handler.removeCallbacksAndMessages(null)
actors.values.forEach { it.destroy() }
actors.clear()
}
}
