"use strict";

// All positions come from the current frame. Only an individually bounded label
// inside the published-items statistics panel can become a tap target.
function compact(value) { return String(value || "").replace(/[\s\u200b]/g, "").replace(/＋/g, "+"); }
function cx(b) { return (b.left + b.right) / 2; }
function cy(b) { return (b.top + b.bottom) / 2; }
function unknown(detail, stop) { return {state:"UNKNOWN", detail:detail, stop:!!stop}; }
const confirmed = /^(?:今日已擦亮|今天已擦亮|擦亮成功|今日擦亮已完成)[！!]?$/;
const paid = /超级|超强|加曝光|推广|充值|付费|扣费|托管|无忧卖|购买|开通|会员|闲鱼币|闲气值|支付|消耗|金币|试用|订阅|续费|下单|[¥￥]|\d元/;
const dialog = /确认(?:支付|购买|开通|扣费)|立即支付|收银台|付款方式|请输入支付密码|验证码|人脸验证|设备验证|安全验证|重新登录/;
const ordinary = /^(?:一键擦亮|免费擦亮|免费一键擦亮|一键免费擦亮|擦亮)(?:\+5曝光)?$/;
function overlap(a,b) { return a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top; }

function find(frame) {
  if (!frame || frame.error || !frame.width || !frame.height) return unknown("frame-unavailable");
  const w = frame.width, h = frame.height;
  const all = (frame.lines || []).filter(function(b) {
    return b.text && b.right > b.left && b.bottom > b.top && b.left >= 0 && b.top >= 0 && b.right <= w && b.bottom <= h;
  });
  if (all.some(function(b){return dialog.test(compact(b.text));})) return unknown("verification-or-checkout", true);
  const lines = all.filter(function(b){return b.bottom-b.top < w*0.16 && b.right-b.left < w*0.75;});
  function exact(regex) {return lines.filter(function(b){return regex.test(compact(b.text)) && b.confidence >= 0.5;});}
  const headers = exact(/^我发布的$/);
  // The circled information icon is sometimes joined to the heading as a Latin o.
  const daily = exact(/^今日[数教]据[0oOⓘ○]?$/);
  const tabs = exact(/^(?:(?:草稿|已下架|在卖)\d*)+$/);
  const exposure = exact(/^宝贝曝光$/), views = exact(/^宝贝浏览$/);
  // Older Flutter versions group the title and all daily statistics into two nodes.
  // These nodes can prove completion but never provide a location to tap.
  const published = headers.length || all.some(function(b){return /^我发布的(?:\s|$)/.test(b.text);});
  const mergedDone = published && all.some(function(b){
    const words = String(b.text).split(/\n/).map(compact);
    if (b.right-b.left >= w*0.8 || b.bottom-b.top >= w*0.65 || words[0] !== "今日数据" ||
        words.indexOf("宝贝曝光")<0 || words.indexOf("宝贝浏览")<0 ||
        !tabs.some(function(t){return t.top >= b.bottom && t.top-b.bottom<w*0.2;})) return false;
    return !words.some(function(word){return ordinary.test(word);}) &&
      (words.some(function(word){return confirmed.test(word);}) ||
       (words.indexOf("试试超级擦亮")>=0 && words.indexOf("有机会当天出单")>=0));
  });
  if (mergedDone) return {state:"COMPLETED_TODAY",detail:"completed-daily-card"};
  if (!tabs.length || !daily.length || !headers.length) return unknown("published-panel-not-ready");
  function inPanel(b) {
    return daily.some(function(d){
      return headers.some(function(title){return cy(title)<cy(d);}) &&
        cy(b)>cy(d) && cy(b)-cy(d)<w*0.55 && Math.abs(cx(b)-cx(d))<w*0.48 &&
        tabs.some(function(t){return cy(t)>cy(b) && cy(t)-cy(d)<w*0.95;});
    });
  }
  if (exact(confirmed).some(inPanel)) return {state:"COMPLETED_TODAY",detail:"published-polished-today"};

  const candidates = lines.filter(function(b){return ordinary.test(compact(b.text)) && inPanel(b);});
  if (!candidates.length) {
    const consumed = exact(/^试试超强擦亮免费拿2000曝光$/).some(inPanel) ||
      (exact(/^试试超级擦亮$/).some(inPanel) && exact(/^有机会当天出单$/).some(inPanel));
    if (consumed && exposure.some(inPanel) && views.some(inPanel))
      return {state:"COMPLETED_TODAY",detail:"daily-free-control-consumed"};
    return unknown("free-polish-not-ready");
  }
  if (candidates.length !== 1) return unknown("ambiguous-polish-controls",true);
  const b = candidates[0], label = compact(b.text);
  if (b.right-b.left > w*0.36 || b.bottom-b.top > w*0.12) return unknown("imprecise-control");
  if (!exposure.some(inPanel) || !views.some(inPanel)) return unknown("stats-not-ready");
  const badge = exact(/^\+5曝光$/).some(function(n){return Math.abs(cx(b)-cx(n))<w*0.14 &&
    cy(n)>=b.top-w*0.09 && cy(n)<cy(b)+w*0.045;});
  if (!/免费|\+5曝光/.test(label) && !badge) return unknown("no-free-polish-evidence");
  const minConfidence = label === "一键擦亮" && badge ? 0.48 : 0.55;
  if (!(b.confidence >= minConfidence)) return unknown("imprecise-control");
  const margin = w*0.018;
  const targetArea = {left:b.left-margin,right:b.right+margin,top:b.top-w*0.065,bottom:b.bottom+margin};
  if (all.some(function(n){
    const nearControl = n.right-n.left <= w*0.46 && n.bottom-n.top <= w*0.2;
    return nearControl && paid.test(compact(n.text)) && overlap(n,targetArea);
  })) return unknown("paid-control-overlaps",true);
  return {state:"NOT_COMPLETED",detail:"unique-free-polish",x:Math.round(cx(b)),y:Math.round(cy(b)),label:label,node:b.node};
}
module.exports = {find:find};
