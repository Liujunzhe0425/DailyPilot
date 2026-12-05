package com.local.dailyautomation.runtime

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.gson.Gson
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.roundToInt

/** Local, bundled Chinese OCR. Initialized only when the coupon fast probe fails. */
object CouponOcr {
    private val gson = Gson()
    private val lock = Any()
    private val directExecutor = Executor { it.run() }
    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }
    private var pending: Task<Text>? = null

    data class Line(
        val text: String, val confidence: Float,
        val left: Int, val top: Int, val right: Int, val bottom: Int,
    )
    data class Frame(
        val width: Int, val height: Int, val lines: List<Line>,
        val elapsedMs: Long, val error: String? = null,
    )

    /** Re-read a small, uncertain action label next to the known +5曝光 badge at higher resolution. */
    @JvmStatic
    fun detectPolishBitmap(bitmap: Bitmap, timeoutMs: Int): String {
        val start = SystemClock.elapsedRealtime()
        val initial = detectBitmap(bitmap, timeoutMs)
        val frame = gson.fromJson(initial, Frame::class.java)
        if (frame.error != null) return initial
        val badge = frame.lines.singleOrNull { it.text.replace(" ", "").replace("＋", "+") == "+5曝光" && it.confidence >= 0.5f } ?: return initial
        val width = frame.width
        val label = frame.lines.singleOrNull {
            it.text.trim().matches(Regex(".{1,4}亮")) && it.top >= badge.top &&
                it.top - badge.bottom in (-width / 90)..(width / 15) &&
                kotlin.math.abs(it.left + it.right - badge.left - badge.right) < width / 3
        } ?: return initial
        if (label.text == "一键擦亮" && label.confidence >= 0.55f) return initial
        val budget = timeoutMs - (SystemClock.elapsedRealtime() - start).toInt()
        if (budget < 150) return initial
        val rect = android.graphics.Rect(
            (label.left - width * 0.07).toInt().coerceAtLeast(0),
            maxOf(badge.bottom + 1, (label.top - width * 0.0145).toInt()),
            (label.right + width * 0.043).toInt().coerceAtMost(width),
            (label.bottom + width * 0.018).toInt().coerceAtMost(bitmap.height),
        )
        if (rect.isEmpty || rect.width() > width * 0.45 || rect.height() > width * 0.13) return initial
        val crop = Bitmap.createBitmap(rect.width() * 2, rect.height() * 2, Bitmap.Config.ARGB_8888)
        try {
            val gray = android.graphics.ColorMatrix().apply { setSaturation(0f) }
            val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = android.graphics.ColorMatrixColorFilter(gray)
            }
            android.graphics.Canvas(crop).drawBitmap(bitmap, rect, android.graphics.Rect(0, 0, crop.width, crop.height), paint)
            val detail = gson.fromJson(detectBitmap(crop, budget), Frame::class.java)
            val exact = detail.lines.singleOrNull {
                it.text.replace(" ", "") == "一键擦亮" && it.confidence >= 0.48f
            } ?: return initial
            // The other lines, including adjacent promotions, stay in original screen coordinates.
            val corrected = exact.copy(left = rect.left + exact.left / 2, right = rect.left + exact.right / 2,
                top = rect.top + exact.top / 2, bottom = rect.top + exact.bottom / 2)
            return gson.toJson(frame.copy(lines = frame.lines - label + corrected))
        } finally {
            crop.recycle()
        }
    }

    @JvmStatic
    fun detectBitmap(bitmap: Bitmap, timeoutMs: Int): String {
        val started = SystemClock.elapsedRealtime()
        val deadline = started + timeoutMs.coerceIn(150, 1400)
        val width = bitmap.width
        val height = bitmap.height
        fun result(lines: List<Line> = emptyList(), error: String? = null): String {
            val elapsed = SystemClock.elapsedRealtime() - started
            // No recognized text, screenshot, or account information in logcat.
            Log.d("CouponOcr", "${width}x$height elapsedMs=$elapsed lines=${lines.size} error=$error")
            return gson.toJson(Frame(width, height, lines, elapsed, error))
        }
        return try {
            val task = synchronized(lock) {
                if (pending?.isComplete == false) return result(error = "busy")
                // Own the input: a timed-out caller can recycle its screenshot safely.
                val targetWidth = width.coerceAtMost(1440)
                val targetHeight = (height * targetWidth.toDouble() / width).roundToInt()
                val scaled = Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
                val owned = if (scaled === bitmap) {
                    requireNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false))
                } else scaled
                try {
                    recognizer.process(InputImage.fromBitmap(owned, 0)).also { work ->
                        pending = work
                        // Run independently of the main looper and release even after timeout.
                        work.addOnCompleteListener(directExecutor) { owned.recycle() }
                    }
                } catch (error: Exception) {
                    owned.recycle()
                    throw error
                }
            }
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) return result(error = "timeout")
            val text = Tasks.await(task, remaining, TimeUnit.MILLISECONDS)
            val scale = width.toDouble() / width.coerceAtMost(1440)
            val lines = text.textBlocks.flatMap { it.lines }.take(240).mapNotNull { line ->
                val bounds = line.boundingBox ?: return@mapNotNull null
                Line(
                    line.text.take(160), line.confidence.takeIf { it.isFinite() } ?: 0f,
                    (bounds.left * scale).roundToInt(), (bounds.top * scale).roundToInt(),
                    (bounds.right * scale).roundToInt(), (bounds.bottom * scale).roundToInt(),
                )
            }
            result(lines)
        } catch (_: TimeoutException) {
            result(error = "timeout")
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            result(error = "interrupted")
        } catch (_: Exception) {
            result(error = "unavailable")
        }
    }
}
