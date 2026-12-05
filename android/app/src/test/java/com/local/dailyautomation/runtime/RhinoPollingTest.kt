package com.local.dailyautomation.runtime

import org.junit.Assert.assertEquals
import org.junit.Test
import org.mozilla.javascript.Context
import java.io.File

/** Node does not reproduce the bundled Rhino interpreter's loop-const bug. */
class RhinoPollingTest {
    private val semanticSetup: String get() = """
        var semantic = (function() {
            var module = {exports:{}};
            ${File("src/assistant/assets/project/core/coupon-semantic.js").readText()}
            return module.exports;
        })();
        function require(name) { return semantic; }
        function frame(y, claimed, amount) {
            function line(text,l,t,r,b) { return {text:text,left:l,top:t,right:r,bottom:b,confidence:0.99}; }
            return {width:1440,height:3120,lines:[
                line('提现笔笔省 微信支付官方平台',50,240,1100,310),
                line((amount || '40')+'提现券',420,y-30,740,y+30),
                line(claimed ? '已领取' : '领取',1100,y-30,1280,y+30)
            ]};
        }
    """.trimIndent()

    private fun evaluate(asset: String, setup: String, exercise: String): String {
        Context.enter().use { context ->
            context.languageVersion = Context.VERSION_ES6
            context.isInterpretedMode = true
            val scope = context.initStandardObjects()
            val source = File("src/assistant/assets/project/core/$asset.js").readText()
            val script = """
                var module = { exports: {} };
                var now = 0;
                Date.now = function() { return now; };
                function sleep(ms) { now += ms; }
                $setup
                $source
                $exercise
            """.trimIndent()
            return Context.toString(context.evaluateString(scope, script, "polling-$asset", 1, null))
        }
    }

    @Test fun `weihuda accepts every weekday without reading variable course content`() {
        assertEquals((0..6).joinToString("|") { "NOT_COMPLETED:COMPLETED_TODAY:24" }, evaluate("vision", """
            var colors = {
                red: function(n) { return (n >>> 16) & 255; },
                green: function(n) { return (n >>> 8) & 255; },
                blue: function(n) { return n & 255; }
            };
            var selectedDay = 0;
            var signed = false;
            var reads = 0;
            var image = { width: 1440, height: 3120, pixel: function(x, y) {
                reads += 1;
                if (y >= 780 && y < 2850) throw new Error('course content must not be read');
                if (y === 430 && x === [130,330,525,720,915,1110,1300][selectedDay]) return 0x4c8ac6;
                if (x === 179 && y === 2980) return 0x4c8ac6;
                if (x === 100 && y === 540) return 0xf9f9f9;
                if ((x === 1100 && y === 620) || (x === 1310 && y === 690)) return signed ? 0xedeff1 : 0x4c8ac6;
                return 0xffffff;
            } };
        """, """
            [0,1,2,3,4,5,6].map(function(day) {
                selectedDay = day;
                reads = 0;
                signed = false;
                var before = findWeihudaTarget(image).state;
                signed = true;
                return before + ':' + findWeihudaTarget(image).state + ':' + reads;
            }).join('|');
        """))
    }

    @Test fun `refreshed coupon uses a bounded scan and avoids the pause overlay`() {
        assertEquals("NOT_COMPLETED:1150:1705:COMPLETED_TODAY:true", evaluate("vision", """
            var colors = {
                red: function(n) { return (n >>> 16) & 255; },
                green: function(n) { return (n >>> 8) & 255; },
                blue: function(n) { return n & 255; }
            };
            var signed = false;
            var reads = 0;
            var image = {width:1440,height:3120,pixel:function(x,y) {
                reads += 1;
                if (x === 100 && y === 150) return 0x58be6a;
                if (x === 720 && y === 630) return 0xdee6e1;
                if (x >= 1240 && y >= 1550 && y <= 1810) return 0x0000f5;
                if (x >= 105 && x <= 360 && y >= 1630 && y <= 1780) return 0x5fcb75;
                if (y === 1853 && x >= 105 && x <= 1335) return 0xd9d9d9;
                if (x >= 1075 && x <= 1335 && Math.abs(y-1705) <= 55) {
                    if (signed && x >= 1140 && x <= 1260 && Math.abs(y-1705) <= 15) return 0xaaaaaa;
                    return signed ? 0xf4f4f4 : 0xfdf3c7;
                }
                return 0xffffff;
            }};
        """, """
            var before = findCouponTarget(image);
            var availableReads = reads;
            signed = true;
            reads = 0;
            var after = findCouponTarget(image);
            before.state + ':' + before.x + ':' + before.y + ':' + after.state + ':' +
                (availableReads <= 100 && reads <= 100);
        """))
    }

    @Test fun `adaptive semantics follows relocated rows and rejects conditional or multiple rewards`() {
        assertEquals("NOT_COMPLETED:750|NOT_COMPLETED:1705|NOT_COMPLETED:2400|UNKNOWN|UNKNOWN", evaluate("vision", semanticSetup, """
            var results = [750,1705,2400].map(function(y) {
                var found = semantic.findTarget(frame(y, false));
                return found.state + ':' + found.y;
            });
            var conditional = frame(1705, false);
            conditional.lines.push({text:'下单满10元',left:420,top:1780,right:900,bottom:1820,confidence:0.99});
            results.push(semantic.findTarget(conditional).state);
            var multiple = frame(1705, false);
            multiple.lines = multiple.lines.concat(frame(2400,false,'50').lines.slice(1));
            results.push(semantic.findTarget(multiple).state);
            results.join('|');
        """))
    }

    @Test fun `adaptive click rechecks fresh frames and observes later OCR success`() {
        assertEquals("true:1:3:true:750", evaluate("vision", semanticSetup + """
            var calls = 0, taps = 0;
            var Packages = {com:{local:{dailyautomation:{runtime:{CouponOcr:{detectBitmap:function(){
                calls += 1;
                return JSON.stringify(frame(2400,taps > 0));
            }}}}}}};
            function currentPackage(){return 'com.tencent.mm';}
            var device = {width:1440,height:3200};
            function click(){taps += 1;return true;}
            var automator = {captureScreen:function(){return {width:1440,height:3120,bitmap:{},recycle:function(){}};}};
        """, """
            var completed = clickCouponClaim({semanticOnly:true});
            var used = calls;
            var beforePolls = now;
            probeCoupon({semanticOnly:true});
            sleep(650);
            probeCoupon({semanticOnly:true});
            String(completed) + ':' + taps + ':' + used + ':' + (calls === used) + ':' + now;
        """))
    }

    @Test fun `adaptive OCR respects loading grace and stops on its call budget`() {
        assertEquals("0:1:1:6", evaluate("vision", semanticSetup + """
            var calls = 0;
            var Packages = {com:{local:{dailyautomation:{runtime:{CouponOcr:{detectBitmap:function(){
                calls += 1;
                return JSON.stringify(frame(2400,false));
            }}}}}}};
        """, """
            findSemanticCouponTarget({}, {});
            var first = calls;
            sleep(650);
            findSemanticCouponTarget({}, {});
            var ready = calls;
            findSemanticCouponTarget({}, {});
            var throttled = calls;
            [1,2,3,4,5,6,7,8].forEach(function(){findSemanticCouponTarget({}, {force:true});});
            first + ':' + ready + ':' + throttled + ':' + calls;
        """))
    }

    @Test fun `visual postcondition reads later probes and exits immediately on success`() {
        assertEquals("COMPLETED_TODAY:500:3", evaluate("vision", "", """
            var calls = 0;
            var result = waitFor(function() {
                calls += 1;
                return { state: calls < 3 ? 'NOT_COMPLETED' : 'COMPLETED_TODAY' };
            }, 'COMPLETED_TODAY', 8000);
            result.state + ':' + now + ':' + calls;
        """))
    }

    @Test fun `unknown visual state retains the full timeout`() {
        assertEquals("null:8000", evaluate("vision", "", """
            var result = waitFor(function() { return { state: 'UNKNOWN' }; }, 'COMPLETED_TODAY', 8000);
            String(result) + ':' + now;
        """))
    }

    @Test fun `text and exact node waits accept content that loads later`() {
        assertEquals("true:750:true:600:true:750:true:600", evaluate("selectors", """
            function classNameMatches() { return { find: function() {
                return now < 600 ? [] : [{text:function(){return '已签';},desc:function(){return '';} }];
            } }; }
            function text() { return {findOnce:function(){return now < 600 ? null : {ready:true};}}; }
            function desc() { return {findOnce:function(){return null;}}; }
        """, """
            var a = waitForAnyText(['已签'], 15000) + ':' + now;
            now = 0;
            var b = waitForAllTexts(['已签'], 15000) + ':' + now;
            now = 0;
            var c = waitForAnyTextContaining(['已'], 15000) + ':' + now;
            now = 0;
            var d = !!waitForExactNode('已签', 15000) + ':' + now;
            a + ':' + b + ':' + c + ':' + d;
        """))
    }

    @Test fun `containing node wait searches later markers and later frames`() {
        assertEquals("true:600", evaluate("selectors", """
            function textContains(label) { return {findOnce:function(){
                return now >= 600 && label === '擦亮成功' ? {ready:true} : null;
            }}; }
            function descContains() { return {findOnce:function(){return null;}}; }
        """, """
            !!waitForAnyNodeContaining(['今日已擦亮', '擦亮成功'], 15000) + ':' + now;
        """))
    }

    @Test fun `shortcut wait observes delayed foreground and waits for business readiness`() {
        assertEquals("true:3000", evaluate("navigation", """
            var selectorsStub = { firstNodeContaining:function(){return null;} };
            function require(name) { return name.indexOf('selectors') >= 0 ? selectorsStub : {}; }
            var device = {width:1440,height:3200};
            var launched = false;
            function home() { launched = false; }
            function currentPackage() { return launched && now >= 2000 ? 'com.tencent.mm' : 'com.miui.home'; }
            var icon = {bounds:function(){return {left:100,top:300,right:300,bottom:600,
                width:function(){return 200;},height:function(){return 300;}};},
                clickable:function(){return true;},click:function(){launched=true;return true;},
                desc:function(){return '湖南大学微生活';}};
            function desc() { return {findOnce:function(){return icon;}}; }
            function text() { return {findOnce:function(){return null;}}; }
        """, """
            openWechatDesktopShortcut(['湖南大学微生活'], [], function(){return now >= 3000;}) + ':' + now;
        """))
    }

    @Test fun `merged mine entry waits for late markers without retaining the first null`() {
        assertEquals("true", evaluate("navigation", """
            var page = 'launcher';
            var selectorsStub = {
                exactNode:function(){return null;}, firstExactNode:function(){return null;},
                firstNodeContaining:function(label){
                    if(page === 'published' && (label === '我发布的' || label === '在卖')) return {};
                    if(page === 'mine' && now >= 6000 && (label === '我的交易' || label === '我发布的')) return {};
                    return null;
                }
            };
            function require(name){return name.indexOf('selectors') >= 0 ? selectorsStub :
                {navigationLabel:function(label){return label === '我的' ? {x:1280,y:3090} : {x:200,y:1160};}};}
            var device = {width:1440,height:3200};
            function home(){page='launcher';}
            function currentPackage(){return page === 'launcher' ? 'com.miui.home' : 'com.taobao.idlefish';}
            var icon = {bounds:function(){return {left:100,top:300,right:300,bottom:600,
                width:function(){return 200;},height:function(){return 300;}};},
                clickable:function(){return true;},click:function(){page='home';return true;},
                desc:function(){return '闲鱼';}};
            function desc(){return {findOnce:function(){return icon;}};}
            function text(){return {findOnce:function(){return null;}};}
            function click(x,y){if(y > 2900) page='mine'; else page='published'; return true;}
        """, """
            var opened = openXianyuPublishedItems();
            String(opened && page === 'published' && now >= 6300 && now < 6600);
        """))
    }
}
