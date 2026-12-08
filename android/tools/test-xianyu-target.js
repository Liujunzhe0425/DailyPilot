"use strict";
const assert = require("assert");
const {find} = require("../app/src/assistant/assets/project/core/xianyu-target.js");
function box(text,x,y,width,height) {
  return {text:text,left:x,top:y,right:x+width,bottom:y+height,confidence:0.9};
}
const panel=[box("我发布的",580,180,260,70),box("今日数据",85,370,220,60),
  box("宝贝曝光",85,590,165,40),box("宝贝浏览",364,590,165,40),box("草稿",275,950,105,70)];
const control=box("一键擦亮\n+5曝光",84,714,315,122);
const paid=box("加曝光",427,714,266,126);
function test(extra) {return find({width:1440,height:3200,lines:panel.concat(extra)});}
assert.strictEqual(test([control,paid]).state,"NOT_COMPLETED");
const joinedInfo = panel.map(b => b.text === "今日数据" ? {...b,text:"今日数据o",confidence:0.52} : b);
assert.strictEqual(find({width:1440,height:3200,lines:joinedInfo.concat([control,paid])}).state,"NOT_COMPLETED");
assert.strictEqual(test([control,paid]).x,242);
assert.strictEqual(test([box("一键擦亮",420,740,180,50),box("+5曝光",520,695,100,38)]).x,510);
assert.strictEqual(test([paid]).state,"UNKNOWN");
assert.strictEqual(test([box("一键擦亮",120,740,210,50)]).state,"UNKNOWN");
assert.strictEqual(test([control,box("一键擦亮",430,730,180,50)]).state,"UNKNOWN");
assert.strictEqual(test([control,box("购买",200,700,100,45)]).state,"UNKNOWN");
assert.strictEqual(test([control,box("确认支付",300,1250,300,90)]).state,"UNKNOWN");
assert.strictEqual(test([box("今日已擦亮",100,730,205,60)]).state,"COMPLETED_TODAY");
assert.strictEqual(test([box("今日已擦亮",100,1450,205,60)]).state,"UNKNOWN");
assert.strictEqual(test([box("试试超级擦亮",90,730,290,60),box("一键擦亮",90,740,180,50)]).state,"UNKNOWN");
assert.strictEqual(test([box("超级擦亮",160,730,205,60)]).state,"UNKNOWN");
assert.strictEqual(test([box("试试超级擦亮",90,730,290,60)]).state,"UNKNOWN");
const upsell=box("试试超强擦亮\n免费拿2000曝光",84,714,413,123);
assert.strictEqual(test([upsell,paid]).state,"COMPLETED_TODAY");
assert.strictEqual(test([control,upsell]).state,"UNKNOWN");
assert.strictEqual(test([box("免费拿2000曝光",84,714,315,123)]).state,"UNKNOWN");
const merged = box("今日数据\n35\n宝贝曝光\n0\n宝贝浏览\n加曝光\n试试超级擦亮\n有机会当天出单",28,305,847,588);
assert.strictEqual(find({width:1440,height:3200,lines:[panel[0],panel[4],merged]}).state,"COMPLETED_TODAY");
console.log("Xianyu free polish, moving controls and paid neighbors: PASS");
