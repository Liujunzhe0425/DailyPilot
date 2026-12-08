package com.local.dailyautomation.runtime

import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.mozilla.javascript.Context
import org.mozilla.javascript.ScriptableObject
import java.io.File

/** Opt-in, read-only replay of a locally supplied published-items screen. */
class XianyuOcrReplayTest {
    @Test fun findsTradeEntryInArchivedProfileFrames() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(app.cacheDir, "xianyu-profile-replay")
        val frames = directory.listFiles { f -> f.extension == "png" }.orEmpty()
        assumeTrue(frames.isNotEmpty())
        val script = app.assets.open("project/core/xianyu-ocr.js").bufferedReader().use { it.readText() }
        for (file in frames) {
            val image = requireNotNull(BitmapFactory.decodeFile(file.path))
            val frame = try {
                val first = CouponOcr.detectBitmap(image, 1400)
                if (JsonParser.parseString(first).asJsonObject.has("error")) CouponOcr.detectBitmap(image, 1400) else first
            } finally { image.recycle() }
            val output = Context.enter().use { context ->
                context.languageVersion = Context.VERSION_ES6
                context.isInterpretedMode = true
                val scope = context.initStandardObjects()
                ScriptableObject.putProperty(scope, "frameJson", frame)
                Context.toString(context.evaluateString(scope, "var module={exports:{}};\n" + script +
                    "\nJSON.stringify(module.exports.navigationState(JSON.parse(String(frameJson))))", "profile-replay", 1, null))
            }
            val entry = JsonParser.parseString(output).asJsonObject.getAsJsonObject("entry")
            assertTrue(file.name + " " + output, entry != null &&
                entry["x"].asInt in 117..285 && entry["y"].asInt in 1165..1221)
        }
    }

    @Test fun locatesFreeActionFromPixels() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = File(app.cacheDir, "xianyu-ocr-replay.png")
        assumeTrue(fixture.exists())
        val bitmap = requireNotNull(BitmapFactory.decodeFile(fixture.path))
        val frame = try {
            val first = CouponOcr.detectPolishBitmap(bitmap, 1400)
            if (JsonParser.parseString(first).asJsonObject.has("error")) CouponOcr.detectPolishBitmap(bitmap, 1400) else first
        } finally {
            bitmap.recycle()
        }
        if (InstrumentationRegistry.getArguments().getString("dumpXianyuFrame") == "true") {
            File(app.cacheDir, "xianyu-ocr-frame.json").writeText(frame)
        }
        val script = app.assets.open("project/core/xianyu-target.js").bufferedReader().use { it.readText() }
        val result = Context.enter().use { context ->
            context.languageVersion = Context.VERSION_ES6
            context.isInterpretedMode = true
            val scope = context.initStandardObjects()
            ScriptableObject.putProperty(scope, "frameJson", frame)
            Context.toString(context.evaluateString(scope,
                "var module={exports:{}};\n" + script + "\nJSON.stringify(module.exports.find(JSON.parse(frameJson)))",
                "xianyu-ocr-replay", 1, null))
        }
        val target = JsonParser.parseString(result).asJsonObject
        assertEquals(result, "NOT_COMPLETED", target["state"].asString)
        // Bounds of the ordinary free control on this 1440 × 3200 reference frame.
        assertTrue(result, target["x"].asInt in 84..398 && target["y"].asInt in 714..836)
    }
}
