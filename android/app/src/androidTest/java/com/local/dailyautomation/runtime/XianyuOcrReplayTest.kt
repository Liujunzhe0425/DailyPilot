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
