package com.example.desktopmascot

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
    private var memeAnimator: ValueAnimator? = null

    private val actors = HashMap<Int, MascotActor>()
    private var enableWalk = true
    private var homeOnly = true
    private var isHiddenByApp = false
    private var launcherPackages = setOf<String>()
    private var lastBumpTime = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startForegroundNotif()
        cacheLaunchers()
        reloadGlobalConfig()
        syncSlots()

        startMemeBreath()
        handler.post(frameLoop)
        handler.post(aiLoop)
        handler.postDelayed(idleTalkLoop, 60_000L)
        handler.post(homeCheckLoop)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "ACTION_SYNC_SLOTS" -> syncSlots()
            "ACTION_UPDATE_SIZE" -> actors.values.forEach { it.updateSize() }
            "ACTION_RELOAD_IMAGES" -> actors.values.forEach { it.reloadImages() }
            "ACTION_RELOAD_CONFIG" -> {
                reloadGlobalConfig()
                actors.values.forEach { it.reloadConfig() }
            }
        }
        return START_STICKY
    }

    private fun reloadGlobalConfig() {
        val p = MascotStorage.prefs(this)
        enableWalk = p.getBoolean("enable_walk", true)
        homeOnly = p.getBoolean("home_only_mode", true)
    }

    private fun syncSlots() {
        val p = MascotStorage.prefs(this)
        for (id in 1..2) {
            val active = p.getBoolean("c${id}_active", false)
            if (active && !actors.containsKey(id)) {
                actors.put(
                    id,
                    MascotActor(
                        context = this,
                        wm = wm,
                        handler = handler,
                        charId = id,
                        onDragMove = { checkCollision() },
                        isHiddenCheck = { isHiddenByApp }
                    )
                )
            } else if (!active && actors.containsKey(id)) {
                actors.remove(id)?.destroy()
            }
        }
        if (actors.isEmpty()) stopSelf()
    }

    private fun startMemeBreath() {
        memeAnimator?.cancel()
        memeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 650L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                val v = anim.animatedValue as Float
                actors.values.forEach { a ->
                    if (a.state == MascotState.DRAG || a.state == MascotState.BUMP) return@forEach
                    val amp = if (a.state == MascotState.SLEEP) 0.025f else 0.045f
                    a.imageView.scaleY = 1f - amp + (v * amp * 1.8f)
                    a.imageView.scaleX = 1f + (amp * 0.6f) - (v * amp * 1.1f)
                }
            }
            start()
        }
    }

    private val frameLoop = object : Runnable {
        override fun run() {
            actors.values.forEach { a ->
                a.frameIdx++
                if (a.state == MascotState.TAP_REACT && a.frameIdx >= a.activeTapFrames.size) {
                    a.state = MascotState.IDLE
                    a.frameIdx = 0
                }
                a.applyFrame()
            }
            handler.postDelayed(this, 260L)
        }
    }

    private val aiLoop = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val sw = resources.displayMetrics.widthPixels
            val sh = resources.displayMetrics.heightPixels

            if (!isHiddenByApp) {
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

                    if (now - a.lastInteract > 180_000L && a.sleepFrames.isNotEmpty()) {
                        if (a.state != MascotState.SLEEP) {
                            a.state = MascotState.SLEEP
                            a.frameIdx = 0
                            a.showBubble("zzz…")
                        }
                    } else if (a.state == MascotState.WALK) {
                        if (now > a.walkEnd) {
                            a.state = MascotState.IDLE
                        } else {
                            var nx = a.mParams.x + (a.dirX * dp(4)).toInt()
                            var ny = a.mParams.y + (a.dirY * dp(4)).toInt()
                            if (nx < 0) { nx = 0; a.dirX = abs(a.dirX) }
                            if (nx > sw - a.mParams.width) { nx = sw - a.mParams.width; a.dirX = -abs(a.dirX) }
                            if (ny < dp(28)) { ny = dp(28); a.dirY = abs(a.dirY) }
                            if (ny > sh - a.mParams.height - dp(36)) { ny = sh - a.mParams.height - dp(36); a.dirY = -abs(a.dirY) }
                            a.mParams.x = nx
                            a.mParams.y = ny
                            if (a.imageView.isAttachedToWindow) {
                                wm.updateViewLayout(a.imageView, a.mParams)
                                a.updateBubblePos()
                            }
                        }
                    } else if (a.state == MascotState.IDLE && enableWalk && Random.nextInt(100) < 3) {
                        val angle = Random.nextDouble(0.0, Math.PI * 2)
                        a.dirX = cos(angle).toFloat()
                        a.dirY = sin(angle).toFloat()
                        a.state = MascotState.WALK
                        a.walkEnd = now + Random.nextLong(2200L, 4500L)
                        a.bringToFront()
                        if (a.walkLines.isNotEmpty() && Random.nextBoolean()) a.showBubble(a.walkLines.random())
                    }
                }
                checkCollision()
            }
            handler.postDelayed(this, 80L)
        }
    }

    private fun checkCollision() {
        val a1 = actors.get(1) ?: return
        val a2 = actors.get(2) ?: return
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

            val speaker = if (Random.nextBoolean()) 1 else 2
            if (a1.state != MascotState.DRAG) a1.triggerBump(dx, dy, speak = (speaker == 1 || a2.bumpLines.isEmpty()))
            if (a2.state != MascotState.DRAG) a2.triggerBump(-dx, -dy, speak = (speaker == 2 || a1.bumpLines.isEmpty()))
        }
    }

    private val idleTalkLoop = object : Runnable {
        override fun run() {
            if (!isHiddenByApp) {
                actors.values.forEach { a ->
                    if (a.state != MascotState.SLEEP && a.idleLines.isNotEmpty() && Random.nextBoolean()) {
                        a.showBubble(a.idleLines.random())
                    }
                }
            }
            handler.postDelayed(this, 60_000L)
        }
    }

    private val homeCheckLoop = object : Runnable {
        override fun run() {
            val vis = if (!homeOnly) true else isLauncherForeground()
            if (vis && isHiddenByApp) {
                isHiddenByApp = false
                actors.values.forEach { it.imageView.visibility = View.VISIBLE }
            } else if (!vis && !isHiddenByApp) {
                isHiddenByApp = true
                actors.values.forEach {
                    it.imageView.visibility = View.GONE
                    it.bubbleView.visibility = View.GONE
                }
            }
            handler.postDelayed(this, 500L)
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
val events = usm.queryEvents(now - 60_000L, now)
var lastPkg: String? = null
val ev = UsageEvents.Event()
while (events.hasNextEvent()) {
events.getNextEvent(ev)
if (ev.eventType == 1) lastPkg = ev.packageName
}
if (lastPkg == null) return !isHiddenByApp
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
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
}
private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
override fun onDestroy() {
super.onDestroy()
memeAnimator?.cancel()
handler.removeCallbacksAndMessages(null)
actors.values.forEach { it.destroy() }
actors.clear()
}
}
