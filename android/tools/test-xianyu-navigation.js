"use strict";

const assert = require("assert");


const selectors = require("../app/src/assistant/assets/project/core/selectors.js");
const reader = require("../app/src/assistant/assets/project/core/xianyu-ocr.js");
const navigation = require("../app/src/assistant/assets/project/core/navigation.js");

function line(text, left, top, right, bottom, confidence) {
  return {text,left,top,right,bottom,confidence:confidence === undefined ? 0.80 : confidence};
}
// Geometry and labels from the failing trade card. The income is illustrative.
const card = [line("我的交易 在闲鱼赚了…元",72,939,694,990), line("我发布的",119,1170,279,1212,0.66),
  line("我卖出的",465,1170,625,1213), line("我买到的",811,1173,973,1212), line("我可卖的",1158,1173,1319,1212)];
function frame(lines) { return {width:1440,height:3200,lines}; }
const locate = lines => reader.navigationState(frame(lines));
assert.deepStrictEqual(locate(card).entry,{x:199,y:1191});
assert.deepStrictEqual(locate(card.map(l=>({...l,top:l.top+660,bottom:l.bottom+660}))).entry,{x:199,y:1851});
assert(!locate(card.slice(0,3)).entry, "a lone neighboring shortcut is insufficient");
assert(!locate(card.concat(line("我发布的",310,1171,440,1211))).entry);
assert(!locate(card.map(l=>({...l,confidence:0.3}))).entry);
assert(!locate(card.concat(line("确认支付",200,1000,500,1080))).entry);
assert(!locate(card.slice(1)).entry);
assert(!locate(card.map(l=>l.text==="我发布的"?{...l,text:"我发布的推广"}:l)).entry);

let now, page, readyAt, available, coldMiss, entryTap, ocrCalls, profileTap;
function reset(initial) { now=0; page=initial; readyAt=0; available=true; coldMiss=false; entryTap=0; profileTap=0; ocrCalls=0; }
global.device={width:1440,height:3200};
global.currentPackage=()=>page==="launcher"?"com.miui.home":"com.taobao.idlefish";
global.sleep=ms=>{now+=ms;};
global.home=()=>{page="launcher";};
global.swipe=()=>true;
function icon() {
  return {bounds:()=>({width:()=>120,height:()=>120,left:100,top:100,right:220,bottom:220}),
    clickable:()=>true,click:()=>{page="home";return true;},desc:()=>"闲鱼"};
}
global.desc=label=>({findOnce:()=>label==="闲鱼"&&page==="launcher"?icon():null});
global.text=()=>({findOnce:()=>null});
selectors.firstExactNode=()=>null;
selectors.firstNodeContaining=label=>{
  if (page==="published" && ["我发布的","今日数据","草稿","已下架"].includes(label)) return {};
  if (page==="mine" && now>=readyAt && ["我的交易","我卖出的"].includes(label)) return {};
  return null;
};
selectors.nodesContaining=()=>[]; // Flutter merged all accessibility labels.
reader.read=()=>{
  ocrCalls++;
  if (!available || coldMiss && ocrCalls===1) return null;
  if (page==="home") return frame([line("首页",80,3096,170,3142),line("我的",1240,3096,1320,3142)]);
  if (page==="mine" && now>=readyAt) return frame(card);
  return null;
};
global.click=(x,y)=>{
  if (page==="home" && y>3000) {page="mine"; profileTap++; return true;}
  if (page==="mine" && x===199 && y===1191 && now>=readyAt) {page="published"; entryTap++; return true;}
  throw new Error("unexpected gesture "+x+","+y);
};
const originalNow=Date.now;
Date.now=()=>now;
try {
  reset("launcher"); assert.strictEqual(navigation.openXianyuPublishedItems(),"published");
  assert.strictEqual(profileTap,1); assert.strictEqual(entryTap,1); assert(now<4500);
  reset("mine"); coldMiss=true; assert.strictEqual(navigation.openXianyuPublishedItems(),"published");
  assert.strictEqual(profileTap,0); assert.strictEqual(entryTap,1); assert(ocrCalls>=2);
  reset("home"); readyAt=6400; assert.strictEqual(navigation.openXianyuPublishedItems(),"published");
  assert(now>=6400 && now<7800);
  reset("mine"); readyAt=Infinity; assert.notStrictEqual(navigation.openXianyuPublishedItems(),"published");
  assert.strictEqual(entryTap,0); assert.strictEqual(profileTap,0);
  reset("published"); assert.strictEqual(navigation.openXianyuPublishedItems(),"published");
  assert.strictEqual(ocrCalls,0); assert.strictEqual(entryTap,0);
  reset("home"); available=false; assert.strictEqual(navigation.openXianyuPublishedItems(),"xianyu-profile-tab-not-found");
  console.log("Xianyu profile and published navigation: PASS");
} finally { Date.now=originalNow; }
