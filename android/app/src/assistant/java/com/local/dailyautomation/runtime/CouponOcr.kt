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
