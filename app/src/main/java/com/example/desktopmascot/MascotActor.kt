package com.example.desktopmascot

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.TextView
import kotlin.math.abs

enum class MascotState { IDLE, DRAG, WALK, TAP_REACT, SLEEP, BUMP }

class MascotActor(
    private val context: Context,
    private val wm: WindowManager,
    private val handler: Handler,
    val charId: Int,
    private val onDragMove: () -> Unit,
    private val isHiddenCheck: () -> Boolean
) {
    val imageView = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    val bubbleView: TextView
    val mParams: WindowManager.LayoutParams
    val bParams: WindowManager.LayoutParams

    var idleFrames = listOf<Bitmap>()
    var dragFrame: Bitmap? = null
    var walkLeftFrames = listOf<Bitmap>()
    var walkRightFrames = listOf<Bitmap>()
    var tapSets = listOf<List<Bitmap>>()
    var sleepFrames = listOf<Bitmap>()

    var tapLines = listOf<String>()
    var walkLines = listOf<String>()
    var bumpLines = listOf<String>()
    var idleLines = listOf<String>()

    var state = MascotState.IDLE
    var frameIdx = 0
    var activeTapFrames = listOf<Bitmap>()
    var lastInteract = System.currentTimeMillis()
    var walkEnd = 0L
    var bumpEnd = 0L
    var dirX = 0f
    var dirY = 0f

    private var initX = 0
    private var initY = 0
    private var touchX = 0f
    private var touchY = 0f
    private var isMoving = false
    private var hideBubbleTask: Runnable? = null

    init {
        val p = MascotStorage.prefs(context)
        val sz = dp(p.getInt("c${charId}_size", 150))
        imageView.pivotY = sz.toFloat()

        val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        mParams = WindowManager.LayoutParams(
            sz, sz, flag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = p.getInt("c${charId}_pos_x", if (charId == 1) 80 else 280)
            y = p.getInt("c${charId}_pos_y", if (charId == 1) 300 else 420)
        }

        bubbleView = TextView(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(Color.parseColor("#EBFFFDF9"))
                setStroke(dp(1).coerceAtLeast(2), Color.parseColor("#DCD3C9"))
            }
            setTextColor(Color.parseColor("#4A3E38"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-rounded", Typeface.BOLD)
            letterSpacing = 0.03f
            gravity = Gravity.CENTER
            maxWidth = dp(230)
            minWidth = dp(64)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            elevation = dp(6).toFloat()
            visibility = View.GONE
            alpha = 0f
        }

        bParams = WindowManager.LayoutParams(
            -2, -2, flag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }

        reloadConfig()
        reloadImages()
        setupTouch()

        wm.addView(imageView, mParams)
        wm.addView(bubbleView, bParams)
        if (isHiddenCheck()) imageView.visibility = View.GONE
    }

    fun reloadConfig() {
        tapLines = MascotStorage.getLines(context, charId, "tap_line", 5)
        walkLines = MascotStorage.getLines(context, charId, "walk_line", 5)
        bumpLines = MascotStorage.getLines(context, charId, "bump_line", 5)
        idleLines = MascotStorage.getLines(context, charId, "idle_line", 25)
    }

    fun reloadImages() {
        val sz = mParams.width
        idleFrames = MascotStorage.loadFrameList(context, charId, "idle", 3, sz)
        dragFrame = MascotStorage.loadBitmap(context, charId, "drag_1", sz, withShadow = true)

        val cL = MascotStorage.hasCustomWalk(context, charId, "walk_left")
        val cR = MascotStorage.hasCustomWalk(context, charId, "walk_right")
        val hasAnyL = MascotStorage.hasAnyValidSlot(context, charId, "walk_left")
        val hasAnyR = MascotStorage.hasAnyValidSlot(context, charId, "walk_right")

        walkLeftFrames = when {
            cL -> MascotStorage.loadFrameList(context, charId, "walk_left", 3, sz, false)
            cR -> MascotStorage.loadFrameList(context, charId, "walk_right", 3, sz, true)
            hasAnyL -> MascotStorage.loadFrameList(context, charId, "walk_left", 3, sz, false)
            hasAnyR -> MascotStorage.loadFrameList(context, charId, "walk_right", 3, sz, true)
            else -> emptyList()
        }
        walkRightFrames = when {
            cR -> MascotStorage.loadFrameList(context, charId, "walk_right", 3, sz, false)
            cL -> MascotStorage.loadFrameList(context, charId, "walk_left", 3, sz, true)
            hasAnyR -> MascotStorage.loadFrameList(context, charId, "walk_right", 3, sz, false)
            hasAnyL -> MascotStorage.loadFrameList(context, charId, "walk_left", 3, sz, true)
            else -> emptyList()
        }

        tapSets = listOf("tap1", "tap2", "tap3")
            .map { MascotStorage.loadFrameList(context, charId, it, 3, sz) }
            .filter { it.isNotEmpty() }
        sleepFrames = MascotStorage.loadFrameList(context, charId, "sleep", 3, sz)
        applyFrame()
    }

    fun updateSize() {
        val sz = dp(MascotStorage.prefs(context).getInt("c${charId}_size", 150))
        mParams.width = sz
        mParams.height = sz
        imageView.pivotY = sz.toFloat()
        reloadImages()
        if (imageView.isAttachedToWindow) wm.updateViewLayout(imageView, mParams)
        updateBubblePos()
    }

    fun applyFrame() {
        val list = when (state) {
            MascotState.IDLE -> idleFrames
            MascotState.DRAG, MascotState.BUMP -> listOfNotNull(dragFrame).ifEmpty { idleFrames }
            MascotState.WALK -> (if (dirX >= 0f) walkRightFrames else walkLeftFrames).ifEmpty { idleFrames }
            MascotState.TAP_REACT -> activeTapFrames.ifEmpty { idleFrames }
            MascotState.SLEEP -> sleepFrames.ifEmpty { idleFrames }
        }
        if (list.isNotEmpty()) {
            imageView.setImageBitmap(list[frameIdx % list.size])
        } else {
            imageView.setImageDrawable(null)
        }
    }

    fun playBounce() {
        val sx = PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.24f, 0.9f, 1f)
        val sy = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 0.8f, 1.15f, 1f)
        ObjectAnimator.ofPropertyValuesHolder(imageView, sx, sy).apply {
            duration = 380L
            interpolator = OvershootInterpolator()
            start()
        }
    }

        fun triggerBump(awayX: Float, awayY: Float, speak: Boolean) {
        lastInteract = System.currentTimeMillis()
        state = MascotState.BUMP
        bumpEnd = System.currentTimeMillis() + 750L
        dirX = awayX
        dirY = awayY
        applyFrame()
        playBounce()
        if (speak) {
            val lines = MascotStorage.getLines(context, charId, "bump_line", 5)
            if (lines.isNotEmpty()) showBubble(lines.random())
        }
    }

    private fun setupTouch() {
        val slop = dp(10)
        imageView.setOnTouchListener { _, e ->
            lastInteract = System.currentTimeMillis()
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = mParams.x
                    initY = mParams.y
                    touchX = e.rawX
                    touchY = e.rawY
                    isMoving = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - touchX).toInt()
                    val dy = (e.rawY - touchY).toInt()
                    if (abs(dx) > slop || abs(dy) > slop) {
                        isMoving = true
                        if (state != MascotState.DRAG) {
                            state = MascotState.DRAG
                            applyFrame()
                        }
                        mParams.x = initX + dx
                        mParams.y = initY + dy
                        if (imageView.isAttachedToWindow) wm.updateViewLayout(imageView, mParams)
                        updateBubblePos()
                        onDragMove()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isMoving) {
                        state = MascotState.IDLE
                        applyFrame()
                        MascotStorage.prefs(context).edit()
                            .putInt("c${charId}_pos_x", mParams.x)
                            .putInt("c${charId}_pos_y", mParams.y)
                            .apply()
                    } else {
                        playBounce()
                        if (tapSets.isNotEmpty()) {
                            activeTapFrames = tapSets.random()
                            state = MascotState.TAP_REACT
                            frameIdx = 0
                            applyFrame()
                        } else {
                            state = MascotState.IDLE
                        }
                        val lines = MascotStorage.getLines(context, charId, "tap_line", 5)
                        if (lines.isNotEmpty()) showBubble(lines.random())
                    }
                    true
                }
                else -> false
            }
        }
    }
fun showBubble(txt: String) {
if (isHiddenCheck() || !bubbleView.isAttachedToWindow) return
hideBubbleTask?.let { handler.removeCallbacks(it) }
bubbleView.text = txt
bubbleView.visibility = View.VISIBLE
bubbleView.measure(View.MeasureSpec.makeMeasureSpec(dp(230), View.MeasureSpec.AT_MOST), 0)
updateBubblePos(bubbleView.measuredWidth, bubbleView.measuredHeight)
bubbleView.animate().cancel()
bubbleView.scaleX = 0.75f
bubbleView.scaleY = 0.75f
bubbleView.alpha = 0f
bubbleView.animate()
.alpha(1f).scaleX(1f).scaleY(1f)
.setDuration(250).setInterpolator(OvershootInterpolator(1.4f))
.setListener(null).start()
hideBubbleTask = Runnable {
bubbleView.animate()
.alpha(0f).scaleX(0.9f).scaleY(0.9f)
.setDuration(200).setInterpolator(AccelerateInterpolator())
.setListener(object : AnimatorListenerAdapter() {
override fun onAnimationEnd(a: Animator) { bubbleView.visibility = View.GONE }
}).start()
}
handler.postDelayed(hideBubbleTask!!, 4000L)
}
fun updateBubblePos(
w: Int = bubbleView.measuredWidth.takeIf { it > 0 } ?: dp(120),
h: Int = bubbleView.measuredHeight.takeIf { it > 0 } ?: dp(44)
) {
if (!bubbleView.isAttachedToWindow) return
val sw = context.resources.displayMetrics.widthPixels
val m = dp(8)
bParams.x = (mParams.x + mParams.width / 2 - w / 2).coerceIn(m, (sw - w - m).coerceAtLeast(m))
var ty = mParams.y - h - dp(4)
if (ty < dp(32)) ty = mParams.y + mParams.height + dp(4)
bParams.y = ty
wm.updateViewLayout(bubbleView, bParams)
}
fun destroy() {
hideBubbleTask?.let { handler.removeCallbacks(it) }
if (bubbleView.isAttachedToWindow) wm.removeView(bubbleView)
if (imageView.isAttachedToWindow) wm.removeView(imageView)
}
private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()
}
