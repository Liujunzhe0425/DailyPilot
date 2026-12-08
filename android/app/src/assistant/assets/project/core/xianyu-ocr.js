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

function value(line) { return String(line.text || "").replace(/[\s\u200b]/g, ""); }
function midY(line) { return (line.top + line.bottom) / 2; }
function point(line) { return {x:Math.round((line.left+line.right)/2), y:Math.round(midY(line))}; }

// Read only on-screen labels with their own bounds. A Flutter container can
// describe the entire trade card, whose center is a different shortcut.
function navigationState(frame) {
  if (!frame || frame.error || !frame.width || !frame.height) return {};
  const w = frame.width, h = frame.height;
  const visible = (frame.lines || []).filter(function(l) {
    return l.left >= 0 && l.top >= 0 && l.right <= w && l.bottom <= h &&
      l.right > l.left && l.bottom > l.top;
  });
  if (visible.some(function(l){return /确认(?:支付|购买|开通)|立即支付|付款方式|收银台|验证码|安全验证/.test(value(l));})) {
    return {blocked:true};
  }
  const lines = visible.filter(function(l){return l.confidence >= 0.55 && l.bottom-l.top < w*0.13;});
  const small = lines.filter(function(l){return l.right-l.left < w*0.33;});
  const titles = small.filter(function(l){return value(l) === "我发布的";});
  const headers = lines.filter(function(l){return /^我的交易/.test(value(l));});
  const peers = small.filter(function(l){return /^我(?:卖出的|买到的|可卖的)$/.test(value(l));});
  const entries = titles.filter(function(t) {
    if (!headers.some(function(hd){return hd.bottom <= t.top && t.top-hd.bottom < w*0.42;})) return false;
    const neighbors = {};
    peers.forEach(function(p) {
      if ((p.right <= t.left || p.left >= t.right) && Math.abs(midY(p)-midY(t)) <= w*0.057) neighbors[value(p)] = true;
    });
    return Object.keys(neighbors).length >= 2;
  });
  if (entries.length === 1) return {entry:point(entries[0])};
  if (entries.length > 1) return {blocked:true};
  // Do not fall through to the bottom tab while the trade card is loading.
  if (headers.length) return {profile:true};
  const daily = visible.filter(function(l){return /^今日[数教]据[0oOⓘ○]?$/.test(value(l)) && l.confidence >= 0.5 &&
    l.right-l.left < w*0.33 && l.bottom-l.top < w*0.13;});
  const tabs = small.filter(function(l){return /^(?:(?:在卖|草稿|已下架)\d*)+$/.test(value(l));});
  if (titles.some(function(t){return daily.some(function(d){return d.top>=t.bottom && tabs.some(function(tab){return tab.top>d.bottom;});});})) {
    return {published:true};
  }
  const bottom = small.filter(function(l){return l.top>h*0.85;});
  const mine = bottom.filter(function(l){return value(l)==="我的";});
  if (mine.length===1 && bottom.some(function(l){return /^(?:闲鱼|首页|消息)$/.test(value(l));})) return {mine:point(mine[0])};
  return {};
}
module.exports = {read:read, navigationState:navigationState};
