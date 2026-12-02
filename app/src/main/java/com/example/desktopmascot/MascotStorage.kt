package com.example.desktopmascot

import android.content.Context
import android.graphics.*
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

object MascotStorage {

    private const val PREFS_NAME = "MascotPrefs"

    private val DEFAULT_RES_MAP = mapOf(
        "idle_1" to R.drawable.default1,
        "idle_2" to R.drawable.default2,
        "idle_3" to R.drawable.default3,
        "drag_1" to R.drawable.tap,
        "walk_left_1" to R.drawable.hidari1,
        "walk_left_2" to R.drawable.hidari2,
        "walk_left_3" to R.drawable.hidari3,
        "walk_right_1" to R.drawable.migi1,
        "walk_right_2" to R.drawable.migi2,
        "walk_right_3" to R.drawable.migi3,
        "tap1_1" to R.drawable.sawaru1,
        "tap1_2" to R.drawable.sawaru2,
        "tap1_3" to R.drawable.sawaru3,
        "tap2_1" to R.drawable.sawaru11,
        "tap2_2" to R.drawable.sawaru22,
        "tap2_3" to R.drawable.sawaru33,
        "tap3_1" to R.drawable.sawaru111,
        "tap3_2" to R.drawable.sawaru222,
        "tap3_3" to R.drawable.sawaru333,
        "sleep_1" to R.drawable.sreepanime1,
        "sleep_2" to R.drawable.sreepanime2,
        "sleep_3" to R.drawable.sreepanime3
    )

    fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun fileName(charId: Int, slotKey: String) = "c${charId}_$slotKey.png"

    private fun nonePrefKey(charId: Int, slotKey: String) = "c${charId}_none_$slotKey"

    fun isAnyCharActive(context: Context): Boolean {
        val p = prefs(context)
        return p.getBoolean("c1_active", false) || p.getBoolean("c2_active", false)
    }

    fun getSleepTimeoutSec(context: Context): Int {
        return prefs(context).getInt("sleep_timeout_sec", 180)
    }

    fun setSleepTimeoutSec(context: Context, sec: Int) {
        prefs(context).edit().putInt("sleep_timeout_sec", sec).apply()
    }

    fun isSlotNone(context: Context, charId: Int, slotKey: String): Boolean {
        return prefs(context).getBoolean(nonePrefKey(charId, slotKey), false)
    }

    fun setSlotNone(context: Context, charId: Int, slotKey: String, none: Boolean) {
        prefs(context).edit().putBoolean(nonePrefKey(charId, slotKey), none).apply()
    }

    fun saveImageFromUri(context: Context, charId: Int, uri: Uri, slotKey: String): Boolean {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }

            var sample = 1
            while (bounds.outWidth / sample > 1000 || bounds.outHeight / sample > 1000) sample *= 2

            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return false

            val finalBmp = if (raw.width > 1000 || raw.height > 1000) {
                val ratio = minOf(1000f / raw.width, 1000f / raw.height)
                val w = (raw.width * ratio).toInt().coerceAtLeast(1)
                val h = (raw.height * ratio).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(raw, w, h, true).also { if (it != raw) raw.recycle() }
            } else raw

            FileOutputStream(File(context.filesDir, fileName(charId, slotKey))).use { out ->
                finalBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            finalBmp.recycle()

            setSlotNone(context, charId, slotKey, false)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun deleteImage(context: Context, charId: Int, slotKey: String) {
        val f = File(context.filesDir, fileName(charId, slotKey))
        if (f.exists()) f.delete()
        setSlotNone(context, charId, slotKey, false)
    }

    fun hasCustomWalk(context: Context, charId: Int, sidePrefix: String): Boolean {
        return (1..3).any { i ->
            val key = "${sidePrefix}_$i"
            !isSlotNone(context, charId, key) && File(context.filesDir, fileName(charId, key)).exists()
        }
    }

    fun hasAnyValidSlot(context: Context, charId: Int, sidePrefix: String): Boolean {
        return (1..3).any { i ->
            !isSlotNone(context, charId, "${sidePrefix}_$i")
        }
    }

    fun loadBitmap(
        context: Context,
        charId: Int,
        slotKey: String,
        targetPx: Int,
        flipHorizontal: Boolean = false,
        withShadow: Boolean = false
    ): Bitmap? {
        if (isSlotNone(context, charId, slotKey)) return null

        val f = File(context.filesDir, fileName(charId, slotKey))
        val rawBmp = if (f.exists()) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / sample > targetPx * 2 && bounds.outHeight / sample > targetPx * 2) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(f.absolutePath, opts)
        } else {
            val resId = DEFAULT_RES_MAP[slotKey] ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(context.resources, resId, bounds)
            var sample = 1
            while (bounds.outWidth / sample > targetPx * 2 && bounds.outHeight / sample > targetPx * 2) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeResource(context.resources, resId, opts)
        } ?: return null

        val oriented = if (flipHorizontal) {
            val m = Matrix().apply { preScale(-1f, 1f) }
            Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, m, true).also {
                if (it != rawBmp) rawBmp.recycle()
            }
        } else rawBmp

        return if (withShadow) applyDropShadow(oriented) else oriented
    }

    private fun applyDropShadow(src: Bitmap): Bitmap {
        val pad = (src.width * 0.06f).toInt().coerceAtLeast(6)
        val out = Bitmap.createBitmap(src.width + pad * 2, src.height + pad * 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val alphaBmp = src.extractAlpha()
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(55, 50, 40, 35)
            maskFilter = BlurMaskFilter(pad * 0.7f, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawBitmap(alphaBmp, pad.toFloat(), pad + (pad * 0.35f), shadowPaint)
        canvas.drawBitmap(src, pad.toFloat(), pad.toFloat(), null)
        alphaBmp.recycle()
        if (src != out) src.recycle()
        return out
    }

    fun loadFrameList(
        context: Context,
        charId: Int,
        prefix: String,
        count: Int,
        targetPx: Int,
        flip: Boolean = false,
        withShadow: Boolean = true
    ): List<Bitmap> {
        return (1..count).mapNotNull { i ->
            loadBitmap(context, charId, "${prefix}_$i", targetPx, flip, withShadow)
        }
    }

    fun getLines(context: Context, charId: Int, prefix: String, count: Int): List<String> {
        val p = prefs(context)
        return (1..count).mapNotNull { i ->
            p.getString("c${charId}_${prefix}_$i", "")?.takeIf { it.isNotBlank() }
        }
    }
}
