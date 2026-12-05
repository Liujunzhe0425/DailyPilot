"use strict";

const assert = require("assert");
const path = require("path");

const selectorsPath = path.resolve(__dirname, "../app/src/assistant/assets/project/core/selectors.js");
const navigationPath = path.resolve(__dirname, "../app/src/assistant/assets/project/core/navigation.js");
const selectors = require(selectorsPath);
const ocr = require("../app/src/assistant/assets/project/core/xianyu-ocr.js");
let readable = true;
ocr.navigationLabel = function(label) {
  if (!readable) return null;
  return label === "我的" ? {x:1280,y:3080} : {x:230,y:1180};
};

let now = 0;
let activePackage = "com.miui.home";
let page = "launcher";
const coordinateClicks = [];
let visibleTextCalls = 0;
let mineReadyAt = 0;
let mineEnteredAt = 0;

function bounds(left, top, right, bottom) {
  return {
    left: left, top: top, right: right, bottom: bottom,
    width: function () { return right - left; },
    height: function () { return bottom - top; },
    centerX: function () { return Math.floor((left + right) / 2); },
    centerY: function () { return Math.floor((top + bottom) / 2); }
  };
}

const launcherIcon = {
  bounds: function () { return bounds(1000, 1800, 1300, 2150); },
  clickable: function () { return true; },
  click: function () { activePackage = "com.taobao.idlefish"; page = "home"; return true; },
  parent: function () { return null; },
  desc: function () { return "闲鱼"; }
};

const publishedEntry = {
  bounds: function () { return bounds(80, 1120, 280, 1280); },
  clickable: function () { return true; },
  click: function () { page = "published"; return true; },
  parent: function () { return null; }
};

global.device = { width: 1440, height: 3200 };
global.home = function () { activePackage = "com.miui.home"; page = "launcher"; };
global.sleep = function (millis) { now += millis; };
global.currentPackage = function () { return activePackage; };
global.click = function (x, y) {
  coordinateClicks.push([x, y]);
  if (activePackage === "com.taobao.idlefish" && y >= 2969) {
    page = "mine";
    mineEnteredAt = now;
  }
  else if (page === "mine" && x < 400 && y >= 900 && y <= 1400) page = "published";
  return true;
};
global.swipe = function () { return true; };
global.desc = function (label) {
  return {
    findOnce: function () { return label === "闲鱼" && page === "launcher" ? launcherIcon : null; },
    find: function () { return label === "闲鱼" && page === "launcher" ? [launcherIcon] : []; }
  };
};
global.text = function () { return { findOnce: function () { return null; }, find: function () { return []; } }; };
global.textContains = function (label) {
  return {
    findOnce: function () {
      if (page === "mine" && now < mineReadyAt) return null;
      if (["我发布的", "我的交易"].indexOf(label) >= 0 && (page === "mine" || page === "published")) return publishedEntry;
      if (["在卖", "草稿", "已下架"].indexOf(label) >= 0 && page === "published") return publishedEntry;
      return null;
    }
  };
};
global.descContains = global.textContains;

const originalNow = Date.now;
Date.now = function () { return now; };

selectors.visibleTexts = function () {
  visibleTextCalls += 1;
  if (page === "mine") return ["我发布的"];
  if (page === "published") return ["我发布的", "在卖", "草稿", "已下架", "今日已擦亮"];
  // Regression condition: Flutter exposes no usable text on the homepage.
  return [];
};
selectors.exactNode = function () { return null; };
selectors.waitForAnyTextContaining = function (markers) {
  const joined = selectors.visibleTexts().join("\n");
  return markers.some(function (marker) { return joined.indexOf(marker) >= 0; });
};

try {
  delete require.cache[navigationPath];
  const navigation = require(navigationPath);
  assert.strictEqual(navigation.openXianyuPublishedItems(), true);
  assert.strictEqual(page, "published");
  assert(now < 15000, "navigation must not wait for the old 15-second homepage timeout");
  assert(coordinateClicks.some(function (point) {
    return point[0] === 1280 && point[1] === 3080;
  }), "fallback must tap inside the real bottom-tab bounds");
  assert(coordinateClicks.some(function (point) {
    return point[0] === 230 && point[1] === 1180;
  }), "merged semantics must use the observed published-entry label");
  assert.strictEqual(visibleTextCalls, 0, "successful Flutter navigation must not traverse the full accessibility tree");
  assert(now - mineEnteredAt <= 450, "loaded merged semantics must not wait 3500 ms for an exact node");

  // Slow mine-page loading must hold the published-entry gesture until the
  // real page markers arrive and remain stable; keep the full 8-second limit.
  now = 0;
  page = "launcher";
  activePackage = "com.miui.home";
  coordinateClicks.length = 0;
  mineReadyAt = 6000;
  assert.strictEqual(navigation.openXianyuPublishedItems(), true);
  assert(now >= mineReadyAt + 300, "must wait for loaded, stable mine-page markers");
  assert(now < 11000);

  now = 0;
  page = "launcher";
  activePackage = "com.miui.home";
  coordinateClicks.length = 0;
  mineReadyAt = Infinity;
  assert.strictEqual(navigation.openXianyuPublishedItems(), false);
  assert.strictEqual(coordinateClicks.length, 1, "no published-entry tap when the mine page never loads");
  page = "launcher"; readable = false; coordinateClicks.length = 0;
  assert.strictEqual(navigation.openXianyuPublishedItems(), false);
  assert.strictEqual(coordinateClicks.length, 0, "unreadable tab must not trigger blind navigation");
  console.log("Xianyu navigation without homepage texts: PASS");
} finally {
  Date.now = originalNow;
}
