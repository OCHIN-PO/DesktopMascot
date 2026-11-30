package com.example.desktopmascot
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
class MainActivity : Activity() {
private lateinit var prefs: SharedPreferences
private val tapInputs = mutableListOf()
private val walkInputs = mutableListOf()
private val idleInputs = mutableListOf()
override fun onCreate(savedInstanceState: Bundle?) {
super.onCreate(savedInstanceState)
prefs = getSharedPreferences("MascotPrefs", Context.MODE_PRIVATE)
val bgCream = Color.parseColor("#FAF6F0")
val cardWhite = Color.parseColor("#FFFDF9")
val borderBeige = Color.parseColor("#E2D8CE")
val textCocoa = Color.parseColor("#4A3E38")
val textSub = Color.parseColor("#8C7B70")
val accentWarm = Color.parseColor("#E08E79")
val accentSub = Color.parseColor("#A39589")
val scrollView = ScrollView(this).apply {
setBackgroundColor(bgCream)
}
val root = LinearLayout(this).apply {
orientation = LinearLayout.VERTICAL
setPadding(dp(18), dp(24), dp(18), dp(40))
}
root.addView(TextView(this).apply {
text = "✦ DESKTOP MASCOT ✦"
setTextColor(textCocoa)
setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
typeface = Typeface.create("sans-serif-rounded", Typeface.BOLD)
gravity = Gravity.CENTER
letterSpacing = 0.08f
setPadding(0, 0, 0, dp(16))
})
val controlCard = createCard(cardWhite, borderBeige)
val btnRow = LinearLayout(this).apply {
orientation = LinearLayout.HORIZONTAL
gravity = Gravity.CENTER
}
val summonBtn = createStyledButton("召喚する (ON)", accentWarm).apply {
layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
setOnClickListener { checkOverlayAndStart() }
}
val restBtn = createStyledButton("おやすみ (OFF)", accentSub).apply {
layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(8) }
setOnClickListener {
stopService(Intent(this@MainActivity, MascotService::class.java))
Toast.makeText(this@MainActivity, "おやすみさせました", Toast.LENGTH_SHORT).show()
}
}
btnRow.addView(summonBtn)
btnRow.addView(restBtn)
controlCard.addView(btnRow)
val savedSize = prefs.getInt("mascot_size", 150)
val sizeLabel = TextView(this).apply {
text = "マスコットの大きさ：${savedSize}dp"
setTextColor(textCocoa)
setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
typeface = Typeface.create("sans-serif-rounded", Typeface.BOLD)
setPadding(0, dp(16), 0, dp(6))
}
controlCard.addView(sizeLabel)
val seekBar = SeekBar(this).apply {
max = 240
progress = (savedSize - 60).coerceIn(0, 240)
setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
val newSize = progress + 60
sizeLabel.text = "マスコットの大きさ：${newSize}dp"
prefs.edit().putInt("mascot_size", newSize).apply()
sendActionToService("ACTION_UPDATE_SIZE")
}
override fun onStartTrackingTouch(sb: SeekBar?) {}
override fun onStopTrackingTouch(sb: SeekBar?) {}
})
}
controlCard.addView(seekBar)
root.addView(controlCard)
fun addDialogueSection(title: String, subtitle: String, prefix: String, count: Int, hintLabel: String, targetList: MutableList) {
val card = createCard(cardWhite, borderBeige).apply {
(layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
}
card.addView(TextView(this).apply {
text = title
setTextColor(textCocoa)
setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
typeface = Typeface.create("sans-serif-rounded", Typeface.BOLD)
})
card.addView(TextView(this).apply {
text = subtitle
setTextColor(textSub)
setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
setPadding(0, dp(2), 0, dp(10))
})
for (i in 1..count) {
val editText = EditText(this).apply {
hint = "ここにhintLabel{i}を入力…"
setText(prefs.getString("{prefix}_i", ""))
setTextColor(textCocoa)
setHintTextColor(Color.parseColor("#B8ACA2"))
setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
typeface = Typeface.create("sans-serif-rounded", Typeface.NORMAL)
background = GradientDrawable().apply {
shape = GradientDrawable.RECTANGLE
cornerRadius = dp(12).toFloat()
setColor(bgCream)
setStroke(dp(1), borderBeige)
}
setPadding(dp(14), dp(10), dp(14), dp(10))
layoutParams = LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT,
ViewGroup.LayoutParams.WRAP_CONTENT
).apply { bottomMargin = dp(8) }
}
targetList.add(editText)
card.addView(editText)
}
root.addView(card)
}
addDialogueSection("✦ タップ時のセリフ（5枠）", "キャラクターを軽く触ったときに喋ります", "tap_line", 5, "タップ時のセリフ", tapInputs)
addDialogueSection("✦ 歩行中のセリフ（5枠）", "画面をお散歩しているときに呟きます", "walk_line", 5, "歩行中のセリフ", walkInputs)
addDialogueSection("✦ 放置・ランダムセリフ（25枠）", "1分おきにランダムで勝手に呟きます", "idle_line", 25, "ランダムセリフ", idleInputs)
val saveBtn = createStyledButton("✦ セリフを保存して反映する ✦", accentWarm).apply {
layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply {
topMargin = dp(20)
}
setOnClickListener { saveAllLines() }
}
root.addView(saveBtn)
scrollView.addView(root)
setContentView(scrollView)
}
private fun saveAllLines() {
val editor = prefs.edit()
tapInputs.forEachIndexed { idx, et -> editor.putString("tap_line_${idx + 1}", et.text.toString().trim()) }
walkInputs.forEachIndexed { idx, et -> editor.putString("walk_line_${idx + 1}", et.text.toString().trim()) }
idleInputs.forEachIndexed { idx, et -> editor.putString("idle_line_${idx + 1}", et.text.toString().trim()) }
editor.apply()
sendActionToService("ACTION_RELOAD_LINES")
Toast.makeText(this, "セリフを保存しました！", Toast.LENGTH_SHORT).show()
}
private fun sendActionToService(actionName: String) {
val intent = Intent(this, MascotService::class.java).apply { action = actionName }
try {
startService(intent)
} catch (_: Exception) {}
}
private fun checkOverlayAndStart() {
if (!Settings.canDrawOverlays(this)) {
Toast.makeText(this, "「他のアプリの上に重ねて表示」をONにしてください", Toast.LENGTH_LONG).show()
startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
} else {
val serviceIntent = Intent(this, MascotService::class.java).apply { action = "ACTION_UPDATE_SIZE" }
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
startForegroundService(serviceIntent)
} else {
startService(serviceIntent)
}
Toast.makeText(this, "マスコットを召喚しました！", Toast.LENGTH_SHORT).show()
}
}
private fun createCard(bgColor: Int, strokeColor: Int): LinearLayout {
return LinearLayout(this).apply {
orientation = LinearLayout.VERTICAL
background = GradientDrawable().apply {
shape = GradientDrawable.RECTANGLE
cornerRadius = dp(18).toFloat()
setColor(bgColor)
setStroke(dp(1).coerceAtLeast(2), strokeColor)
}
elevation = dp(3).toFloat()
setPadding(dp(16), dp(16), dp(16), dp(16))
layoutParams = LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT,
ViewGroup.LayoutParams.WRAP_CONTENT
)
}
}
private fun createStyledButton(label: String, bgColor: Int): Button {
return Button(this).apply {
text = label
setTextColor(Color.WHITE)
setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
typeface = Typeface.create("sans-serif-rounded", Typeface.BOLD)
background = GradientDrawable().apply {
shape = GradientDrawable.RECTANGLE
cornerRadius = dp(14).toFloat()
setColor(bgColor)
}
elevation = dp(2).toFloat()
}
}
private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
