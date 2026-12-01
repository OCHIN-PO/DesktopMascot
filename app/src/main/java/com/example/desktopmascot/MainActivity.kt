package com.example.desktopmascot

import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.widget.*

class MainActivity : Activity() {

    private val tapInputs = mutableListOf<EditText>()
    private val walkInputs = mutableListOf<EditText>()
    private val idleInputs = mutableListOf<EditText>()
    private val previews = mutableMapOf<String, ImageView>()
    private var pendingSlot: String? = null

    private val cCream = Color.parseColor("#FAF6F0")
    private val cCard = Color.parseColor("#FFFDF9")
    private val cBorder = Color.parseColor("#E2D8CE")
    private val cCocoa = Color.parseColor("#4A3E38")
    private val cSub = Color.parseColor("#8C7B70")
    private val cWarm = Color.parseColor("#E08E79")
    private val cGray = Color.parseColor("#A39589")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = MascotStorage.prefs(this)

        val scroll = ScrollView(this).apply { setBackgroundColor(cCream) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(40))
        }

        root.addView(TextView(this).apply {
            text = "✦ HAKONIWA ✦"
            setTextColor(cCocoa)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.create("sans-serif-rounded", Typeface.BOLD)
            gravity = Gravity.CENTER
            letterSpacing = 0.08f
            setPadding(0, 0, 0, dp(16))
        })

        // 1. 操作・スイッチパネル
        val ctrl = card()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(btn("召喚する (ON)", cWarm).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
            setOnClickListener { startMascot() }
        })
        row.addView(btn("おやすみ (OFF)", cGray).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(8) }
            setOnClickListener {
                stopService(Intent(this@MainActivity, MascotService::class.java))
                Toast.makeText(this@MainActivity, "おやすみさせました", Toast.LENGTH_SHORT).show()
            }
        })
        ctrl.addView(row)

        val savedSize = prefs.getInt("mascot_size", 150)
        val sizeTxt = label("マスコットの大きさ：${savedSize}dp", 14f, true).apply { setPadding(0, dp(14), 0, dp(4)) }
        ctrl.addView(sizeTxt)
        ctrl.addView(SeekBar(this).apply {
            max = 240
            progress = (savedSize - 60).coerceIn(0, 240)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) {
                    val s = p + 60
                    sizeTxt.text = "マスコットの大きさ：${s}dp"
                    prefs.edit().putInt("mascot_size", s).apply()
                    notifyService("ACTION_UPDATE_SIZE")
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })

        ctrl.addView(Switch(this).apply {
            text = "気まぐれお散歩（自律移動）"
            isChecked = prefs.getBoolean("enable_walk", true)
            setTextColor(cCocoa)
            setPadding(0, dp(12), 0, dp(4))
            setOnCheckedChangeListener { _, on ->
                prefs.edit().putBoolean("enable_walk", on).apply()
                notifyService("ACTION_RELOAD_CONFIG")
            }
        })

        ctrl.addView(Switch(this).apply {
            text = "ホーム画面にいる時だけ表示"
            isChecked = prefs.getBoolean("home_only_mode", true)
            setTextColor(cCocoa)
            setPadding(0, dp(6), 0, 0)
            setOnCheckedChangeListener { _, on ->
                prefs.edit().putBoolean("home_only_mode", on).apply()
                if (on && !hasUsagePermission()) requestUsagePermission()
                notifyService("ACTION_RELOAD_CONFIG")
            }
        })
        root.addView(ctrl)

        // 2. 画像スロット
        addImageCard(root, "✦ 基本＆ドラッグ差分", "最大1000×1000透過PNG対応（初期ボタンで元の絵に戻ります）", listOf(
            "idle_1" to "正面 1", "idle_2" to "正面 2", "idle_3" to "正面 3", "drag_1" to "ドラッグ中差分"
        ))
        addImageCard(root, "✦ 歩き（左右）", "片方だけ変更した場合、反対向きは自動で左右反転します", listOf(
            "walk_left_1" to "左歩き 1", "walk_left_2" to "左歩き 2", "walk_left_3" to "左歩き 3",
            "walk_right_1" to "右歩き 1", "walk_right_2" to "右歩き 2", "walk_right_3" to "右歩き 3"
        ))
        addImageCard(root, "✦ タップ反応（3種類）", "触ったときに登録済みの反応からランダム再生", listOf(
            "tap1_1" to "反応A-1", "tap1_2" to "反応A-2", "tap1_3" to "反応A-3",
            "tap2_1" to "反応B-1", "tap2_2" to "反応B-2", "tap2_3" to "反応B-3",
            "tap3_1" to "反応C-1", "tap3_2" to "反応C-2", "tap3_3" to "反応C-3"
        ))
        addImageCard(root, "✦ おやすみ（放置睡眠）", "しばらく放置すると寝ます", listOf(
            "sleep_1" to "寝顔 1", "sleep_2" to "寝顔 2", "sleep_3" to "寝顔 3"
        ))

        // 3. セリフ編集（35枠）
        addLineCard(root, "✦ タップ時のセリフ（5枠）", "tap_line", 5, "タップ時のセリフ", tapInputs)
        addLineCard(root, "✦ 歩行中のセリフ（5枠）", "walk_line", 5, "歩行中のセリフ", walkInputs)
        addLineCard(root, "✦ 放置・ランダムセリフ（25枠）", "idle_line", 25, "ランダムセリフ", idleInputs)

        root.addView(btn("✦ セリフを保存して反映する ✦", cWarm).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(18) }
            setOnClickListener {
                val ed = prefs.edit()
                tapInputs.forEachIndexed { i, e -> ed.putString("tap_line_${i + 1}", e.text.toString().trim()) }
                walkInputs.forEachIndexed { i, e -> ed.putString("walk_line_${i + 1}", e.text.toString().trim()) }
                idleInputs.forEachIndexed { i, e -> ed.putString("idle_line_${i + 1}", e.text.toString().trim()) }
                ed.apply()
                notifyService("ACTION_RELOAD_CONFIG")
                Toast.makeText(this@MainActivity, "セリフを保存しました！", Toast.LENGTH_SHORT).show()
            }
        })

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun addImageCard(root: LinearLayout, title: String, sub: String, slots: List<Pair<String, String>>) {
        val c = card().apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(14) }
        c.addView(label(title, 15f, true))
        c.addView(label(sub, 12f, false, cSub).apply { setPadding(0, dp(2), 0, dp(8)) })
        for ((key, name) in slots) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = box(cCream, cBorder, 10)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
            }
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = box(Color.parseColor("#EFE9E1"), cBorder, 6)
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            }
            previews[key] = iv
            refreshThumb(key)
            r.addView(iv)
            r.addView(label(name, 13f, true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) }
            })
            r.addView(btn("変更", cWarm).apply {
                layoutParams = LinearLayout.LayoutParams(dp(58), dp(34)).apply { marginEnd = dp(4) }
                setPadding(0, 0, 0, 0)
                setOnClickListener {
                    pendingSlot = key
                    startActivityForResult(Intent.createChooser(Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*" }, "画像選択"), 1001)
                }
            })
            r.addView(btn("初期", cGray).apply {
                layoutParams = LinearLayout.LayoutParams(dp(52), dp(34))
                setPadding(0, 0, 0, 0)
                setOnClickListener {
                    MascotStorage.deleteImage(this@MainActivity, key)
                    refreshThumb(key)
                    notifyService("ACTION_RELOAD_IMAGES")
                    Toast.makeText(this@MainActivity, "${name}を初期画像に戻しました", Toast.LENGTH_SHORT).show()
                }
            })
            c.addView(r)
        }
        root.addView(c)
    }

    private fun addLineCard(root: LinearLayout, title: String, prefix: String, count: Int, hintBase: String, out: MutableList<EditText>) {
        val prefs = MascotStorage.prefs(this)
        val c = card().apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(14) }
        c.addView(label(title, 15f, true).apply { setPadding(0, 0, 0, dp(8)) })
        for (i in 1..count) {
            val et = EditText(this).apply {
                hint = "ここに${hintBase}${i}を入力…"
                setText(prefs.getString("${prefix}_$i", ""))
                setTextColor(cCocoa)
                setHintTextColor(Color.parseColor("#B8ACA2"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                background = box(cCream, cBorder, 10)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
            }
            out.add(et)
            c.addView(et)
        }
        root.addView(c)
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 1001 && res == RESULT_OK) {
val uri = data?.data ?: return
val key = pendingSlot ?: return
if (MascotStorage.saveImageFromUri(this, uri, key)) {
refreshThumb(key)
notifyService("ACTION_RELOAD_IMAGES")
Toast.makeText(this, "セットしました！", Toast.LENGTH_SHORT).show()
}
}
}
private fun refreshThumb(key: String) {
previews[key]?.setImageBitmap(MascotStorage.loadBitmap(this, key, dp(40)))
}
private fun startMascot() {
if (!Settings.canDrawOverlays(this)) {
Toast.makeText(this, "「他のアプリの上に重ねて表示」をONにしてください", Toast.LENGTH_LONG).show()
startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
return
}
if (MascotStorage.prefs(this).getBoolean("home_only_mode", true) && !hasUsagePermission()) {
requestUsagePermission()
return
}
val i = Intent(this, MascotService::class.java).apply { action = "ACTION_UPDATE_SIZE" }
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
Toast.makeText(this, "マスコットを召喚しました！", Toast.LENGTH_SHORT).show()
}
private fun hasUsagePermission(): Boolean {
val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
} else {
@Suppress("DEPRECATION") ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
}
return mode == AppOpsManager.MODE_ALLOWED
}
private fun requestUsagePermission() {
Toast.makeText(this, "「使用状況へのアクセス」でHAKONIWAをONにしてください", Toast.LENGTH_LONG).show()
try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (_: Exception) {}
}
private fun notifyService(act: String) {
try { startService(Intent(this, MascotService::class.java).apply { action = act }) } catch (_: Exception) {}
}
private fun card() = LinearLayout(this).apply {
orientation = LinearLayout.VERTICAL
background = box(cCard, cBorder, 16)
elevation = dp(2).toFloat()
setPadding(dp(14), dp(14), dp(14), dp(14))
layoutParams = LinearLayout.LayoutParams(-1, -2)
}
private fun label(txt: String, sp: Float, bold: Boolean, col: Int = cCocoa) = TextView(this).apply {
text = txt
setTextColor(col)
setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
typeface = Typeface.create("sans-serif-rounded", if (bold) Typeface.BOLD else Typeface.NORMAL)
}
private fun btn(txt: String, col: Int) = Button(this).apply {
text = txt
setTextColor(Color.WHITE)
setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
typeface = Typeface.create("sans-serif-rounded", Typeface.BOLD)
background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(col) }
}
private fun box(bg: Int, stroke: Int, r: Int) = GradientDrawable().apply {
cornerRadius = dp(r).toFloat(); setColor(bg); setStroke(dp(1).coerceAtLeast(2), stroke)
}
private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
