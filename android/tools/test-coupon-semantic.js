"use strict";

const assert = require("assert");
const fs = require("fs");
const vm = require("vm");
const path = require("path");
const semantic = require("../app/src/assistant/assets/project/core/coupon-semantic.js");
function line(text, left, top, right, bottom, confidence) {
  return {text: text, left: left, top: top, right: right, bottom: bottom, confidence: confidence === undefined ? 0.98 : confidence};
}
function frame(y, state, amount) {
  return {width:1440,height:3120,elapsedMs:125,lines:[
    line("提现笔笔省 | 微信支付官方平台",50,240,1100,310),
    line((amount || "40")+"提现券",420,y-30,740,y+30),
    line(state || "领取",1100,y-30,1280,y+30),
    line("领券下单得提现券",420,y+280,950,y+340),
    line("领取",1100,y+280,1280,y+340)
  ]};
}
[750,1300,1705,2300,2700].forEach(function(y) {
  ["30","40","50","100","2.5"].forEach(function(amount) {
    assert.strictEqual(semantic.findTarget(frame(y,"领取",amount)).state,"NOT_COMPLETED");
    assert.strictEqual(semantic.findTarget(frame(y,"已领取",amount)).state,"COMPLETED_TODAY");
    assert.strictEqual(semantic.findTarget(frame(y,"免费领取",amount)).amount,amount);
  });
});
const original=frame(1705);
const resized=JSON.parse(JSON.stringify(original));
resized.width=720; resized.height=1560;
resized.lines.forEach(function(l) { ["left","top","right","bottom"].forEach(function(k) {l[k]/=2;}); });
assert.strictEqual(semantic.findTarget(resized).y,1705);
assert.strictEqual(semantic.findTarget(resized).x,semantic.findTarget(original).x);
const vertical=frame(1705);
vertical.lines=[vertical.lines[0],line("今日免费领取",150,1300,650,1360),
  line("每日40提现券",150,1430,650,1490),line("立即领取",210,1770,500,1830)];
assert.strictEqual(semantic.findTarget(vertical).state,"NOT_COMPLETED");
vertical.lines[1].text="我的福利"; vertical.lines[2].text="40提现券";
assert.strictEqual(semantic.findTarget(vertical).state,"UNKNOWN","vertical controls require explicit daily/free wording");

["下单满10元","购物得提现券","银行任务","支付后领取","观看视频","邀请好友","开通会员","领券下单"].forEach(function(text) {
  const conditional=frame(1705);
  conditional.lines.push(line(text,420,1780,940,1825));
  assert.strictEqual(semantic.findTarget(conditional).state,"UNKNOWN",text);
});
["5000银行提现券","下单最高得1万提现券","领取40提现券","提现券","0提现券"].forEach(function(text) {
  const invalid=frame(1705); invalid.lines[1].text=text;
  assert.strictEqual(semantic.findTarget(invalid).state,"UNKNOWN",text);
});
const duplicate=frame(1705);
duplicate.lines.push(line("40提现券",120,1675,350,1735));
assert.strictEqual(semantic.findTarget(duplicate).state,"NOT_COMPLETED","duplicate artwork on same row is one control");
duplicate.lines.push(line("50提现券",420,2270,740,2330),line("领取",1100,2270,1280,2330));
assert.strictEqual(semantic.findTarget(duplicate).detail,"semantic-ambiguous-candidates");
const conflict=frame(1705); conflict.lines.push(line("50提现券",100,1670,350,1735));
assert.strictEqual(semantic.findTarget(conflict).state,"UNKNOWN","different amounts sharing a control are ambiguous");
const uncertain=frame(1705);
uncertain.lines.push(line("50提现券",420,2270,740,2330,0.4),line("领取",1100,2270,1280,2330,0.4));
assert.strictEqual(semantic.findTarget(uncertain).state,"UNKNOWN","a faint second row remains ambiguous");
const faintCondition=frame(1705);
faintCondition.lines.push(line("下单满10元",420,1780,940,1825,0.3));
assert.strictEqual(semantic.findTarget(faintCondition).state,"UNKNOWN","faint conditions cannot be ignored");
const medium=frame(1705);
medium.lines[1].confidence=0.66;medium.lines[2].confidence=0.54;
assert.strictEqual(semantic.findTarget(medium).state,"UNKNOWN","medium amount needs a second source");
medium.lines.push(line("40",193,1659,272,1716,0.87),line("提现券",198,1731,269,1754,0.63));
assert.strictEqual(semantic.findTarget(medium).state,"NOT_COMPLETED","independent artwork corroborates the exact amount and caption");
medium.lines[2].confidence=0.49;
assert.strictEqual(semantic.findTarget(medium).state,"UNKNOWN");
[0,1,2].forEach(function(index) {
  const poor=frame(1705); poor.lines[index].confidence=0.2;
  assert.strictEqual(semantic.findTarget(poor).state,"UNKNOWN");
});
["请输入验证码","请登录","设备验证"].forEach(function(text) {
  const security=frame(1705);security.lines.push(line(text,200,900,900,970));
  assert.strictEqual(semantic.findTarget(security).terminal,true);
  assert.strictEqual(semantic.findTarget(security).state,"UNKNOWN");
});
const noTitle=frame(1705);noTitle.lines.shift();
assert.strictEqual(semantic.findTarget(noTitle).state,"UNKNOWN");
const outside=frame(1705);outside.lines[2].right=1500;
assert.strictEqual(semantic.findTarget(outside).state,"UNKNOWN");
assert.strictEqual(semantic.findTarget({error:"timeout"}).state,"UNKNOWN");
const chosen=semantic.findTarget(frame(1705));
assert.ok(semantic.sameTarget(chosen,semantic.findTarget(frame(1715))));
assert.ok(!semantic.sameTarget(chosen,semantic.findTarget(frame(1790))));
assert.ok(!semantic.sameTarget(chosen,semantic.findTarget(frame(1705,"领取","50"))));

function harness(provider) {
  let now=0, calls=0, taps=0, captured=0, packageName="com.tencent.mm";
  const context={module:{exports:{}}, Date:{now:function(){return now;}},
    currentPackage:function(){return packageName;},device:{width:1440,height:3200},
    sleep:function(ms){now+=ms;},click:function(){taps+=1;return true;},
    colors:{red:function(n){return(n>>>16)&255;},green:function(n){return(n>>>8)&255;},blue:function(n){return n&255;}},
    automator:{captureScreen:function(){captured+=1;return {width:1440,height:3120,bitmap:{},pixel:function(){return 0xffffff;},recycle:function(){}};}},
    require:function(name){assert.strictEqual(name,"./coupon-semantic.js");return semantic;},
    Packages:{com:{local:{dailyautomation:{runtime:{CouponOcr:{detectBitmap:function(){calls+=1;return JSON.stringify(provider({calls:calls,taps:taps}));}}}}}}}
  };
  vm.createContext(context);
  vm.runInContext(fs.readFileSync(path.join(__dirname,"../app/src/assistant/assets/project/core/vision.js"),"utf8"),context);
  return {vision:context.module.exports, context:context,advance:function(ms){now+=ms;},
    package:function(p){packageName=p;},stats:function(){return {calls:calls,taps:taps,captured:captured,now:now};}};
}
let test=harness(function(s){return frame(2100,s.taps ? "已领取" : "领取");});
assert.strictEqual(test.vision.probeCoupon().state,"UNKNOWN");
assert.strictEqual(test.stats().calls,0,"loading grace does not start OCR");
test.advance(650);
assert.strictEqual(test.vision.probeCoupon().state,"NOT_COMPLETED");
test.vision.probeCoupon();
assert.strictEqual(test.stats().calls,1,"loading polls throttle OCR");
test.vision.clickCouponClaim({semanticOnly:true});
assert.strictEqual(test.stats().taps,1);
assert.strictEqual(test.stats().calls,4,"one probe, two fresh prechecks and one postcheck");
assert.throws(function(){test.vision.clickCouponClaim({semanticOnly:true});},/VISUAL_PRECONDITION/);
assert.strictEqual(test.stats().taps,1,"claimed state cannot be clicked twice");
test=harness(function(s){return frame(s.calls === 1 ? 2100 : 2300);});
assert.throws(function(){test.vision.clickCouponClaim({semanticOnly:true});},/moved-or-changed/);
assert.strictEqual(test.stats().taps,0);
test=harness(function(s){return frame(2100,s.taps ? "已领取" : "领取",s.taps ? "50":"40");});
assert.throws(function(){test.vision.clickCouponClaim({semanticOnly:true});},/POSTCONDITION/);
assert.strictEqual(test.stats().taps,1,"another amount's claimed marker is not success");
assert.ok(test.stats().calls<=6,"OCR call budget is bounded even on no successful postcondition");
test=harness(function(){throw new Error("engine unavailable");});
assert.strictEqual(test.vision.probeCoupon({force:true}).state,"UNKNOWN");
test.package("com.taobao.idlefish");
assert.strictEqual(test.vision.probeCoupon({force:true}).detail,"wrong-package");
assert.throws(function(){test.vision.clickCouponClaim({semanticOnly:true});},/wrong-package/);
assert.strictEqual(test.stats().taps,0);
process.stdout.write("Adaptive coupon semantics, bounded OCR and fresh-frame safety: PASS\n");
