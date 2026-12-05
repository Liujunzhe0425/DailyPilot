"use strict";

function read(polish) {
  if (String(currentPackage() || "") !== "com.taobao.idlefish") return null;
  let image = null;
  try {
    image = automator.captureScreen();
    if (!image || image.width !== device.width || Math.abs(image.height-device.height)>device.width*0.18) return null;
    const engine = Packages.com.local.dailyautomation.runtime.CouponOcr;
    const json = polish ? engine.detectPolishBitmap(image.bitmap,1400) : engine.detectBitmap(image.bitmap,1400);
    return JSON.parse(String(json));
  } catch (ignored) { return null; }
  finally { if (image) image.recycle(); }
}

function navigationLabel(label) {
  const frame = read();
  if (!frame || frame.error) return null;
  const lines = frame.lines || [];
  function value(line) { return String(line.text).replace(/\s/g,""); }
  if (lines.some(function(l){return /确认支付|付款方式|立即支付|验证码|安全验证/.test(value(l));})) return null;
  const mine = label === "我的";
  if (mine ? !lines.some(function(l){return /^(首页|消息)$/.test(value(l)) && l.top>frame.height*0.85;}) :
      !lines.some(function(l){return value(l)==="我的交易";})) return null;
  const hits = lines.filter(function(l){return value(l)===label && l.confidence>=0.55 &&
    l.right-l.left<frame.width*0.32 && l.bottom-l.top<frame.width*0.10 &&
    (!mine || l.top>frame.height*0.85);});
  return hits.length===1 ? {x:Math.round((hits[0].left+hits[0].right)/2),y:Math.round((hits[0].top+hits[0].bottom)/2)} : null;
}
module.exports = {read:read,navigationLabel:navigationLabel};
