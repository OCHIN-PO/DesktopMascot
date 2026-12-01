package com.example.desktopmascot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

object MascotStorage {

    private const val PREFS_NAME = "MascotPrefs"

    private val DEFAULT_RES_MAP = mapOf(
        "idle_1" to R.drawable.`default`,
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

    fun saveImageFromUri(context: Context, uri: Uri, slotKey: String): Boolean {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }

            var sample = 1
            while (bounds.outWidth / sample > 1000 || bounds.outHeight / sample > 1000) {
                sample *= 2
            }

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

            FileOutputStream(File(context.filesDir, "$slotKey.png")).use { out ->
                finalBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            finalBmp.recycle()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun deleteImage(context: Context, slotKey: String) {
        val f = File(context.filesDir, "$slotKey.png")
        if (f.exists()) f.delete()
    }

    fun hasCustomWalk(context: Context, sidePrefix: String): Boolean {
        return (1..3).any { File(context.filesDir, "${sidePrefix}_$it.png").exists() }
    }

    fun loadBitmap(context: Context, slotKey: String, targetPx: Int, flipHorizontal: Boolean = false): Bitmap? {
        val f = File(context.filesDir, "$slotKey.png")
        val bmp = if (f.exists()) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / sample > targetPx * 2 && bounds.outHeight / sample > targetPx * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(f.absolutePath, opts)
        } else {
            val resId = DEFAULT_RES_MAP[slotKey] ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(context.resources, resId, bounds)
            var sample = 1
            while (bounds.outWidth / sample > targetPx * 2 && bounds.outHeight / sample > targetPx * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeResource(context.resources, resId, opts)
        } ?: return null

        if (!flipHorizontal) return bmp
        val matrix = Matrix().apply { preScale(-1f, 1f) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true).also {
            if (it != bmp) bmp.recycle()
        }
    }

    fun loadFrameList(context: Context, prefix: String, count: Int, targetPx: Int, flip: Boolean = false): List<Bitmap> {
        val list = mutableListOf<Bitmap>()
        for (i in 1..count) {
            loadBitmap(context, "${prefix}_$i", targetPx, flip)?.let { list.add(it) }
        }
        return list
    }

    fun getLines(context: Context, prefix: String, count: Int): List<String> {
        val p = prefs(context)
        return (1..count).mapNotNull { i ->
            p.getString("${prefix}_$i", "")?.takeIf { it.isNotBlank() }
        }
    }
}
