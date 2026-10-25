package com.local.dailyautomation.runtime

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.autojs.autojs.AutoJs
import org.autojs.autojs.execution.ExecutionConfig
import org.autojs.autojs.execution.ScriptExecution
import org.autojs.autojs.execution.ScriptExecutionListener
import org.autojs.autojs.script.StringScriptSource
import org.mozilla.javascript.Context
import org.mozilla.javascript.ScriptableObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Opt-in real-image replay and live read-only probes. Never submits a real claim. */
class CouponAdaptiveDeviceTest {
    private val target get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val fixtureDir get() = File(target.cacheDir, "coupon-ocr-fixtures")
    private fun asset(name: String) = target.assets.open("project/core/$name.js").bufferedReader().use { it.readText() }

    private fun bitmap(name: String): Bitmap = requireNotNull(BitmapFactory.decodeFile(File(fixtureDir, name).absolutePath))

    private fun relocated(source: Bitmap): Bitmap {
        val result = requireNotNull(source.copy(Bitmap.Config.ARGB_8888, true))
        val canvas = Canvas(result)
        canvas.drawRect(0f, 1500f, result.width.toFloat(), result.height.toFloat(), Paint().apply { color = Color.WHITE })
        canvas.drawBitmap(source, Rect(44, 1560, 1396, 1850), Rect(44, 2280, 1396, 2570), null)
        return result
    }

    private fun classify(json: String): String = Context.enter().use { context ->
        context.languageVersion = Context.VERSION_ES6
        context.isInterpretedMode = true
        val scope = context.initStandardObjects()
        ScriptableObject.putProperty(scope, "frameJson", json)
        Context.toString(context.evaluateString(scope,
            "var module={exports:{}};\n${asset("coupon-semantic")}\nJSON.stringify(module.exports.findTarget(JSON.parse(String(frameJson))));",
            "coupon-device-semantics", 1, null))
    }

    @Test fun liveCouponProbeIsReadOnlyInTheShippedAutoJsRuntime() {
        assumeTrue("Open the coupon first and pass -e liveCoupon true", InstrumentationRegistry.getArguments().getString("liveCoupon") == "true")
        val directory = File(target.filesDir, "assistant-project")
        assertTrue("Run a normal module once to install the bundled project", File(directory, "core/vision.js").isFile)
        fixtureDir.mkdirs()
        val response = File(fixtureDir, "live-readonly.json").apply { delete() }
        val completed = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        // Run with --no-restart so the authorized accessibility connection
        // survives. No permission is changed here.
        Thread.sleep(750)
        val script = """
            var vision=require('./core/vision.js');
            var navigation=require('./core/navigation.js');
            // Re-enter through the shipped navigation so a fresh foreground
            // event reaches AutoJs after instrumentation initializes it.
            navigation.openWechatDesktopShortcut(['微信支付提现笔笔省','提现笔笔省'],[],function(){
                return String(currentPackage())==='com.tencent.mm';
            });
            sleep(1000);
            var result=vision.probeCoupon({semanticOnly:true,force:true});
            files.write(${Gson().toJson(response.absolutePath)},JSON.stringify(result));
        """.trimIndent()
        val execution = AutoJs.instance.scriptEngineService.execute(
            StringScriptSource("coupon-readonly-device-test", script),
            object : ScriptExecutionListener {
                override fun onStart(execution: ScriptExecution) = Unit
                override fun onSuccess(execution: ScriptExecution, result: Any?) { completed.countDown() }
                override fun onException(execution: ScriptExecution, e: Throwable) { failure.set(e); completed.countDown() }
            },
            ExecutionConfig(workingDirectory = directory.absolutePath),
        )
        try {
            assertTrue("Read-only OCR script timed out", completed.await(25, TimeUnit.SECONDS))
            failure.get()?.let { throw AssertionError("Live OCR bridge failed", it) }
            assertTrue("Probe did not write its result", response.isFile)
            val result = JsonParser.parseString(response.readText()).asJsonObject
            val expected = InstrumentationRegistry.getArguments().getString("expectedCouponState") ?: "COMPLETED_TODAY"
            assertEquals(result.toString(), expected, result["state"].asString)
            if (expected == "UNKNOWN") {
                // A live load-failure page still exercises the real Bitmap
                // bridge. It must be recognized as this product with no row,
                // not silently pass because screenshot/OCR was unavailable.
                assertEquals(result.toString(), "semantic-daily-row-not-ready", result["detail"].asString)
                assertTrue(result.toString(), result["pageKnown"].asBoolean)
            } else {
                assertEquals("semantic", result["method"].asString)
            }
        } finally {
            execution.engine?.forceStop()
        }
    }

    @Test fun realImagesAndMovedCardUseBundledChineseOcr() {
        assumeTrue("Pass -e couponFixtures true with private cache fixtures", InstrumentationRegistry.getArguments().getString("couponFixtures") == "true")
        val results = mutableListOf<Map<String, Any>>()
        val available = bitmap("available.png")
        val claimed = bitmap("claimed.png")
        val movedAvailable = relocated(available)
        val movedClaimed = relocated(claimed)
        try {
            val inputs = listOf(
                Triple("available", available, "NOT_COMPLETED"),
                Triple("claimed", claimed, "COMPLETED_TODAY"),
                Triple("relocated-available", movedAvailable, "NOT_COMPLETED"),
                Triple("relocated-claimed", movedClaimed, "COMPLETED_TODAY"),
            )
            inputs.forEach { (name, image, expected) ->
                val raw = CouponOcr.detectBitmap(image, 1400)
                File(fixtureDir, "$name-ocr.json").writeText(raw)
                val outcome = JsonParser.parseString(classify(raw)).asJsonObject
                val ms = JsonParser.parseString(raw).asJsonObject["elapsedMs"].asLong
                results += mapOf("fixture" to name, "elapsedMs" to ms, "outcome" to outcome)
                Log.i("CouponAdaptiveTest", "fixture=$name elapsedMs=$ms outcome=$outcome")
                assertEquals("$name: $raw", expected, outcome["state"].asString)
                if (name.startsWith("relocated")) assertTrue(outcome["y"].asInt in 2350..2500)
            }
            // Full shipped JS + real OCR + Rhino bridge. Only fake capture/click
            // use replay bitmaps: no accessibility gesture reaches WeChat.
            val clickResult = Context.enter().use { context ->
                context.languageVersion = Context.VERSION_ES6
                context.isInterpretedMode = true
                context.applicationClassLoader = CouponOcr::class.java.classLoader
                val scope = context.initStandardObjects()
                ScriptableObject.putProperty(scope, "beforeBitmap", Context.javaToJS(movedAvailable, scope))
                ScriptableObject.putProperty(scope, "afterBitmap", Context.javaToJS(movedClaimed, scope))
                val script = """
                    var semantic=(function(){var module={exports:{}};${asset("coupon-semantic")};return module.exports;})();
                    var module={exports:{}};
                    function require(){return semantic;}
                    var activeBitmap=beforeBitmap, taps=0, lastTap=[];
                    function currentPackage(){return 'com.tencent.mm';}
                    var device={width:1440,height:3200};
                    var colors={red:function(n){return(n>>>16)&255;},green:function(n){return(n>>>8)&255;},blue:function(n){return n&255;}};
                    function sleep(ms){java.lang.Thread.sleep(ms);}
                    function click(x,y){taps+=1;lastTap=[x,y];activeBitmap=afterBitmap;return true;}
                    var automator={captureScreen:function(){var bitmap=activeBitmap;return {
                        width:Number(bitmap.getWidth()),height:Number(bitmap.getHeight()),bitmap:bitmap,
                        pixel:function(x,y){return bitmap.getPixel(x,y);},recycle:function(){}
                    };}};
                    ${asset("vision")}
                    var missedFast=findCouponTarget(automator.captureScreen()).state;
                    var start=Date.now();
                    var success=clickCouponClaim({semanticOnly:true});
                    var elapsed=Date.now()-start;
                    var refused=false;
                    try{clickCouponClaim({semanticOnly:true});}catch(error){refused=String(error).indexOf('VISUAL_PRECONDITION')>=0;}
                    JSON.stringify({fast:missedFast,success:success,taps:taps,position:lastTap,elapsedMs:elapsed,duplicateRefused:refused});
                """.trimIndent()
                Context.toString(context.evaluateString(scope, script, "coupon-offline-click", 1, null))
            }
            val click = JsonParser.parseString(clickResult).asJsonObject
            results += mapOf("fixture" to "rhino-relocated-click", "outcome" to click)
            assertEquals("UNKNOWN", click["fast"].asString)
            assertTrue(clickResult, click["success"].asBoolean)
            assertEquals(1, click["taps"].asInt)
            assertTrue(click["duplicateRefused"].asBoolean)
        } finally {
            File(fixtureDir, "results.json").writeText(Gson().toJson(results))
            available.recycle(); claimed.recycle(); movedAvailable.recycle(); movedClaimed.recycle()
        }
    }
}
