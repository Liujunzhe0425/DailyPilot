"use strict";

const navigation = require("../core/navigation.js");
const target = require("../core/xianyu-target.js");
const PKG = "com.taobao.idlefish";

function foreground() { return String(currentPackage() || "") === PKG; }

function nodeFrame() {
  const lines = [], seen = {};
  classNameMatches(".*").packageName(PKG).find().forEach(function(node) {
    const b = node.bounds();
    if (!b || !node.visibleToUser() || !node.enabled()) return;
    const names = [String(node.text() || ""), String(node.desc() || "")];
    names.forEach(function(value) {
      if (!value) return;
      const key = [b.left,b.top,b.right,b.bottom,value].join(":");
      if (seen[key]) return;
      seen[key] = true;
      lines.push({text:value,left:b.left,top:b.top,right:b.right,bottom:b.bottom,confidence:1,node:node.clickable() ? node : null});
    });
  });
  return {width:device.width,height:device.height,lines:lines};
}

const polishOcr = require("../core/xianyu-ocr.js");

function sample(useOcr) {
  if (!foreground()) return {state:"UNKNOWN", detail:"wrong-package", stop:true};
  const observed = target.find(nodeFrame());
  if (observed.state !== "UNKNOWN" || observed.stop || !useOcr) return observed;
  if (!foreground()) return {state:"UNKNOWN", detail:"wrong-package", stop:true};
  return target.find(polishOcr.read(true));
}

function waitForPanel(timeoutMs, completedOnly) {
  const start = Date.now(), end = start + timeoutMs;
  let nextOcr = start + 350, calls = 0, result;
  do {
    var allow = calls < 4 && Date.now() >= nextOcr;
    result = sample(allow);
    if (allow) { calls += 1; nextOcr = Date.now() + 650; }
    if (result.stop || result.state === "COMPLETED_TODAY" || (!completedOnly && result.state === "NOT_COMPLETED")) return result;
    sleep(180);
  } while (Date.now() < end);
  return result;
}

function respond(ctx, observed) { return ctx.response(observed.state, observed.detail, false); }
function navigationFailure(ctx, stage) {
  return ctx.response("UNKNOWN", stage, stage !== "xianyu-navigation-unsafe-or-ambiguous" && stage !== "xianyu-left-app");
}
function probe(ctx) {
  const stage = navigation.openXianyuPublishedItems();
  if (stage !== "published") return navigationFailure(ctx,stage);
  return respond(ctx, waitForPanel(4400,false));
}
module.exports.probe = probe;
module.exports.verify = probe;
module.exports.execute = function(ctx) {
  if (ctx.command.readOnly) return ctx.response("FAILED","read-only-command",false);
  const stage = navigation.openXianyuPublishedItems();
  if (stage !== "published") return navigationFailure(ctx,stage);
  const first = waitForPanel(4400,false);
  if (first.state !== "NOT_COMPLETED") return respond(ctx,first);
  sleep(120);
  const fresh = sample(true);
  if (fresh.state !== "NOT_COMPLETED") return respond(ctx,fresh);
  const tolerance = device.width * 0.018;
  if (first.label !== fresh.label || Math.abs(first.x-fresh.x)>tolerance ||
      Math.abs(first.y-fresh.y)>tolerance || !foreground()) return ctx.response("UNKNOWN","polish-button-changed",false);
  // An accessibility action stays tied to the observed control if the page moves.
  const accepted = fresh.node ? fresh.node.click() : click(fresh.x,fresh.y);
  if (!accepted) return ctx.response("FAILED","free-polish-tap-failed",false);
  const after = waitForPanel(5200,true);
  if (after.state !== "COMPLETED_TODAY") return ctx.response("FAILED","free-polish-result-unconfirmed",false);
  return ctx.response("VERIFIED_AFTER_ACTION",after.detail);
};
module.exports.cleanup = function(ctx) {return ctx.response("CLEANED","no-op");};
