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
    private var talkIntervalMs = 25_000L
    private var talkChancePercent = 70
    private var isHiddenByApp = false
    private var isScreenOn = true
    private var launcherPackages = setOf<String>()
    private var lastBumpTime = 0L
    private var isLoopsRunning = false
    private var isReceiverRegistered = false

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
            forceShutdownService()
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
        isReceiverRegistered = true

        startForegroundNotif()
        cacheLaunchers()
        reloadGlobalConfig()
        syncSlots()
        updateActiveLoops()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "ACTION_FORCE_STOP" || !MascotStorage.isAnyCharActive(this)) {
            forceShutdownService()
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
                if (isLoopsRunning) {
                    handler.removeCallbacks(idleTalkLoop)
                    handler.postDelayed(idleTalkLoop, talkIntervalMs)
                }
                updateActiveLoops()
            }
        }
        return START_NOT_STICKY
    }

    private fun forceShutdownService() {
        pauseAnimationLoops()
        handler.removeCallbacksAndMessages(null)
        actors.values.forEach { it.destroy() }
        actors.clear()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun reloadGlobalConfig() {
        val p = MascotStorage.prefs(this)
        enableWalk = p.getBoolean("enable_walk", true)
        homeOnly = p.getBoolean("home_only_mode", true)
        val sec = MascotStorage.getSleepTimeoutSec(this)
        sleepTimeoutMs = if (sec <= 0) Long.MAX_VALUE else sec * 1000L

        // おしゃべり頻度（0: よく喋る, 1: ふつう, 2: 控えめ）
        when (p.getInt("talk_freq_mode", 1)) {
            0 -> {
                talkIntervalMs = 12_000L
                talkChancePercent = 80
            }
            2 -> {
                talkIntervalMs = 60_000L
                talkChancePercent = 50
            }
            else -> {
                talkIntervalMs = 25_000L
                talkChancePercent = 70
            }
        }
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
        if (actors.isEmpty()) {
            forceShutdownService()
        }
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
        isLoopsRunning = true
        handler.post(breathLoop)
        handler.post(frameLoop)
        handler.post(aiLoop)
        handler.postDelayed(idleTalkLoop, talkIntervalMs)
    }

    private fun pauseAnimationLoops() {
        if (!isLoopsRunning) return
        isLoopsRunning = false
        handler.removeCallbacks(breathLoop)
        handler.removeCallbacks(frameLoop)
        handler.removeCallbacks(aiLoop)
        handler.removeCallbacks(idleTalkLoop)
    }

    // Google Pixel含む全機種で確実に動く30fps省エネぷよぷよ呼吸ループ
    private val breathLoop = object : Runnable {
        override fun run() {
            if (!isScreenOn || isHiddenByApp || actors.isEmpty()) return
            val t = SystemClock.uptimeMillis() / 1300.0 * Math.PI * 2.0
            val v = ((sin(t) + 1.0) * 0.5).toFloat()
            actors.values.forEach { a ->
                if (a.state == MascotState.DRAG || a.state == MascotState.BUMP) return@forEach
                val amp = if (a.state == MascotState.SLEEP) 0.025f else 0.045f
                a.imageView.scaleY = 1f + (v * amp * 1.8f)
                a.imageView.scaleX = 1f + (amp * 0.6f) - (v * amp * 1.1f)
            }
            val allSleeping = actors.values.all { it.state == MascotState.SLEEP }
            handler.postDelayed(this, if (allSleeping) 66L else 33L)
        }
    }

    private val frameLoop = object : Runnable {
        override fun run() {
            if (!isScreenOn || isHiddenByApp || actors.isEmpty()) return
            actors.values.forEach { a ->
                a.frameIdx++
                if (a.state == MascotState.TAP_REACT && a.frameIdx >= a.activeTapFrames.size) {
                    a.state = MascotState.IDLE
                    a.frameIdx = 0
                }
                a.applyFrame()
            }
            val allSleeping = actors.values.all { it.state == MascotState.SLEEP }
            handler.postDelayed(this, if (allSleeping) 650L else 260L)
        }
    }

    private val aiLoop = object : Runnable {
        override fun run() {
            if (!isScreenOn || isHiddenByApp || actors.isEmpty()) return
            val now = System.currentTimeMillis()
            val sw = resources.displayMetrics.widthPixels
            val sh = resources.displayMetrics.heightPixels

            actors.values.forEach { a ->
                if (a.state == MascotState.DRAG || a.state == MascotState.TAP_REACT) return@forEach
                if (a.state == MascotState.BUMP) {
                    if (now > a.bumpEnd) {
                        a.state = MascotState.IDLE
                    } else {
                        val nx = (a.mParams.x + (a.dirX * dp(3)).toInt()).coerceIn(0, (sw - a.mParams.width).coerceAtLeast(0))
                        val ny = (a.mParams.y + (a.dirY * dp(3)).toInt()).coerceIn(dp(24), (sh - a.mParams.height - dp(24)).coerceAtLeast(dp(24)))
                        a.mParams.x = nx
                        a.mParams.y = ny
                        if (a.imageView.isAttachedToWindow) {
                            wm.updateViewLayout(a.imageView, a.mParams)
                            a.updateBubblePos()
                        }
                    }
                    return@forEach
                }

                if (sleepTimeoutMs != Long.MAX_VALUE && now - a.lastInteract > sleepTimeoutMs && a.sleepFrames.isNotEmpty()) {
                    if (a.state != MascotState.SLEEP) {
                        a.state = MascotState.SLEEP
                        a.frameIdx = 0
                        a.showBubble("zzz…")
                    }
                } else if (a.state == MascotState.WALK) {
if (now > a.walkEnd) {
a.state = MascotState.IDLE
} else {
val nx = a.mParams.x + (a.dirX * dp(4)).toInt()
val ny = a.mParams.y + (a.dirY * dp(4)).toInt()
if (nx < 0) { a.dirX = abs(a.dirX) }
if (nx > sw - a.mParams.width) { a.dirX = -abs(a.dirX) }
if (ny < dp(28)) { a.dirY = abs(a.dirY) }
if (ny > sh - a.mParams.height - dp(36)) { a.dirY = -abs(a.dirY) }
a.mParams.x = nx.coerceIn(0, (sw - a.mParams.width).coerceAtLeast(0))
a.mParams.y = ny.coerceIn(dp(28), (sh - a.mParams.height - dp(36)).coerceAtLeast(dp(28)))
if (a.imageView.isAttachedToWindow) {
wm.updateViewLayout(a.imageView, a.mParams)
a.updateBubblePos()
}
}
} else if (a.state == MascotState.IDLE && enableWalk && Random.nextInt(100) < 2) {
val angle = Random.nextDouble(0.0, Math.PI * 2)
a.dirX = cos(angle).toFloat()
a.dirY = sin(angle).toFloat()
a.state = MascotState.WALK
a.walkEnd = now + Random.nextLong(2200L, 4500L)
if (Random.nextBoolean()) {
val wLines = MascotStorage.getLines(this@MascotService, a.charId, "walk_line", 5)
if (wLines.isNotEmpty()) a.showBubble(wLines.random())
}
}
}
checkCollision()
val allSleeping = actors.values.all { it.state == MascotState.SLEEP }
handler.postDelayed(this, if (allSleeping) 500L else 80L)
}
}
private fun checkCollision() {
val a1 = actors[1] ?: return
val a2 = actors[2] ?: return
val now = System.currentTimeMillis()
if (now - lastBumpTime < 3500L) return
val c1x = a1.mParams.x + a1.mParams.width / 2f
val c1y = a1.mParams.y + a1.mParams.height / 2f
val c2x = a2.mParams.x + a2.mParams.width / 2f
val c2y = a2.mParams.y + a2.mParams.height / 2f
val dist = hypot(c1x - c2x, c1y - c2y)
val hitDist = (a1.mParams.width + a2.mParams.width) * 0.28f
if (dist < hitDist) {
lastBumpTime = now
val dx = if (dist > 1f) (c1x - c2x) / dist else 1f
val dy = if (dist > 1f) (c1y - c2y) / dist else 0f
val b1 = MascotStorage.getLines(this, 1, "bump_line", 5)
val b2 = MascotStorage.getLines(this, 2, "bump_line", 5)
val speaker = if (Random.nextBoolean()) 1 else 2
if (a1.state != MascotState.DRAG) a1.triggerBump(dx, dy, speak = (speaker == 1 || b2.isEmpty()))
if (a2.state != MascotState.DRAG) a2.triggerBump(-dx, -dy, speak = (speaker == 2 || b1.isEmpty()))
}
}
private val idleTalkLoop = object : Runnable {
override fun run() {
if (!isScreenOn || isHiddenByApp || actors.isEmpty()) return
actors.values.forEach { a ->
if (a.state != MascotState.SLEEP && Random.nextInt(100) < talkChancePercent) {
val iLines = MascotStorage.getLines(this@MascotService, a.charId, "idle_line", 25)
if (iLines.isNotEmpty()) a.showBubble(iLines.random())
}
}
handler.postDelayed(this, talkIntervalMs)
}
}
private val homeCheckLoop = object : Runnable {
override fun run() {
if (!isScreenOn || !homeOnly || actors.isEmpty()) return
val vis = isLauncherForeground()
if (vis && isHiddenByApp) {
isHiddenByApp = false
actors.values.forEach { it.imageView.visibility = View.VISIBLE }
resumeAnimationLoops()
} else if (!vis && !isHiddenByApp) {
isHiddenByApp = true
actors.values.forEach {
it.imageView.visibility = View.GONE
it.bubbleView.visibility = View.GONE
}
pauseAnimationLoops()
}
handler.postDelayed(this, 2000L)
}
}
private fun cacheLaunchers() {
val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
@Suppress("DEPRECATION")
val list = packageManager.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY)
launcherPackages = list.mapNotNull { it.activityInfo?.packageName }.toSet()
}
private fun isLauncherForeground(): Boolean {
val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return true
val now = System.currentTimeMillis()
val events = usm.queryEvents(now - 10_000L, now)
var lastPkg: String? = null
val ev = UsageEvents.Event()
while (events.hasNextEvent()) {
events.getNextEvent(ev)
if (ev.eventType == 1) lastPkg = ev.packageName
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
val n = b.setContentTitle("HAKONIWA").setContentText("お散歩中").setSmallIcon(R.drawable.applicationicon).setContentIntent(pi).build()
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
} else {
startForeground(1, n)
}
}
private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
override fun onDestroy() {
super.onDestroy()
if (isReceiverRegistered) {
try {
unregisterReceiver(screenReceiver)
} catch (_: Exception) {
}
isReceiverRegistered = false
}
pauseAnimationLoops()
handler.removeCallbacksAndMessages(null)
actors.values.forEach { it.destroy() }
actors.clear()
}
}
