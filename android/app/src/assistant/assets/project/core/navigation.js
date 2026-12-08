"use strict";

const selectors = require("./selectors.js");
const safety = require("./safety.js");

function reopenPackage(packageName, readyMarkers) {
  app.launchPackage(packageName);
  return selectors.waitForAnyText(readyMarkers || [], 15000);
}

function clickExact(label, beforeMarkers, afterMarkers) {
  return safety.safeClick(selectors.exactNode(label), {
    visibleTexts: selectors.visibleTexts,
    beforeMarkers: beforeMarkers,
    afterMarkers: afterMarkers,
    waitForAnyText: selectors.waitForAnyText,
    timeoutMs: 5000
  });
}

function clickNavigationNode(node, coordinateFallback, verticalOffset) {
  if (!node) return false;
  let clickable = node;
  while (clickable && !clickable.clickable()) clickable = clickable.parent();
  if (clickable && clickable.click()) return true;
  if (coordinateFallback === true) {
    const bounds = node.bounds();
    if (bounds && bounds.width() > 0 && bounds.height() > 0) {
      const y = Math.max(0, Math.min(device.height - 1, bounds.centerY() + (verticalOffset || 0)));
      return !!click(bounds.centerX(), y);
    }
  }
  return false;
}

function exactNodeForAny(labels) {
  let found = null;
  labels.some(function (label) { found = selectors.exactNode(label); return !!found; });
  return found;
}

function desktopNodeForAny(labels) {
  let best = null;
  let bestScore = -1;
  function consider(node, label, descriptionMatch) {
    if (!node) return;
    const bounds = node.bounds();
    if (!bounds || bounds.width() <= 0 || bounds.height() <= 0 ||
      bounds.right <= 0 || bounds.bottom <= 0 || bounds.left >= device.width || bounds.top >= device.height) return;
    let score = descriptionMatch ? 80 : 40;
    if (node.clickable()) score += 100;
    if (bounds.width() >= 120 && bounds.height() >= 120 &&
      bounds.width() <= Math.floor(device.width * 0.45) && bounds.height() <= Math.floor(device.height * 0.35)) score += 30;
    if (String(node.desc() || "") === label) score += 20;
    if (score > bestScore) {
      best = node;
      bestScore = score;
    }
  }
  labels.forEach(function (label) {
    consider(desc(label).findOnce(), label, true);
    consider(text(label).findOnce(), label, false);
  });
  return best;
}

function openDesktopShortcut(shortcutLabels, targetPackage, readyMarkers, readyProbe, acceptTargetPackageAfterMs) {
  home();
  sleep(500);
  function tryOpen() {
    const target = desktopNodeForAny(shortcutLabels);
    if (target) {
      if (!clickNavigationNode(target)) return false;
      const deadline = Date.now() + 15000;
      let wrongPackageSince = 0;
      let targetPackageSince = 0;
      let activePackage = "";
      while (Date.now() < deadline) {
        activePackage = String(currentPackage() || "");
        if (activePackage === targetPackage) {
          if (targetPackageSince === 0) targetPackageSince = Date.now();
          if (acceptTargetPackageAfterMs > 0 &&
            Date.now() - targetPackageSince >= acceptTargetPackageAfterMs) return true;
        } else {
          targetPackageSince = 0;
        }
        if (activePackage && activePackage !== targetPackage &&
          activePackage !== "com.miui.home" && activePackage !== "com.android.systemui") {
          if (wrongPackageSince === 0) wrongPackageSince = Date.now();
          if (Date.now() - wrongPackageSince >= 800) {
            home();
            sleep(500);
            return false;
          }
        } else {
          wrongPackageSince = 0;
        }
        if (activePackage === targetPackage) {
          // The mini-program probes are screen-based and do not need a full
          // accessibility-tree traversal. On Flutter pages that traversal can
          // itself take several seconds, so try the focused probe first.
          if (typeof readyProbe === "function" && readyProbe([])) return true;
          if (readyMarkers.length > 0) {
            if (readyMarkers.some(function (marker) {
              return !!selectors.firstNodeContaining(marker);
            })) return true;
          }
        }
        sleep(250);
      }
      return false;
    }
    return null;
  }
  let opened = tryOpen();
  if (opened !== null) return opened;
  // Xiaomi launcher page numbers increase when the finger swipes left. The
  // two WeChat mini-program shortcuts are on page 4, so search forward first.
  for (let page = 0; page < 6; page += 1) {
    swipe(Math.floor(device.width * 0.82), Math.floor(device.height * 0.52),
      Math.floor(device.width * 0.18), Math.floor(device.height * 0.52), 300);
    sleep(300);
    opened = tryOpen();
    if (opened !== null) return opened;
  }
  for (let page = 0; page < 12; page += 1) {
    swipe(Math.floor(device.width * 0.18), Math.floor(device.height * 0.52),
      Math.floor(device.width * 0.82), Math.floor(device.height * 0.52), 300);
    sleep(300);
    opened = tryOpen();
    if (opened !== null) return opened;
  }
  return false;
}

function openWechatDesktopShortcut(shortcutLabels, readyMarkers, readyProbe) {
  return openDesktopShortcut(shortcutLabels, "com.tencent.mm", readyMarkers, readyProbe);
}

const fishPackage = "com.taobao.idlefish";

function isXianyuPublishedPage() {
  if (String(currentPackage() || "") !== fishPackage) return false;
  // Both the profile and the listing manager contain “我发布的”.
  return !!(selectors.firstNodeContaining("今日数据") && selectors.firstNodeContaining("我发布的") &&
    selectors.firstNodeContaining("草稿") && selectors.firstNodeContaining("已下架"));
}

function compactBox(node, maxWidth, maxHeight) {
  if (!node) return null;
  const b = node.bounds();
  return b && b.left >= 0 && b.top >= 0 && b.right <= device.width && b.bottom <= device.height &&
    b.width() > 0 && b.height() > 0 && b.width() <= device.width*maxWidth &&
    b.height() <= device.height*maxHeight ? b : null;
}

function fishTab() {
  const node = selectors.firstExactNode("我的") || selectors.firstExactNode("我");
  const b = compactBox(node, 0.35, 0.11);
  if (!b || b.top < device.height*0.85) return null;
  // In the current native tab bar the text alone lies against the system
  // gesture strip. Prefer the actual “我的，…选中状态” control when exposed.
  const parent = node.parent();
  const pb = compactBox(parent, 0.35, 0.12);
  if (pb && pb.top > device.height*0.85 && parent.clickable() && /^我的[，,]/.test(String(parent.desc() || ""))) {
    return {node:parent, x:pb.centerX(), y:pb.centerY()};
  }
  return {x:b.centerX(),y:b.centerY()};
}

function tradeEntry() {
  const nodes = selectors.nodesContaining("我发布的");
  let best = null;
  let ambiguous = false;
  nodes.forEach(function(n) {
    const b = compactBox(n, 0.34, 0.10);
    if (!b || !n.enabled() || !n.visibleToUser()) return;
    const explicit = function(v){return /^我发布的(?:\s*\d+\+?)?(?:[，,]\s*按钮)?$/.test(String(v || "").trim());};
    if (!explicit(n.text()) && !explicit(n.desc())) return;
    // The clickable cell and its child label overlap. Two separate cells
    // are ambiguous even when both have the same accessible name.
    if (best && !(best.b.left<b.right && best.b.right>b.left && best.b.top<b.bottom && best.b.bottom>b.top)) ambiguous=true;
    if (!best || (n.clickable() && !best.node)) best={b:b, node:n.clickable()?n:null, x:b.centerX(), y:b.centerY()};
  });
  return ambiguous ? null : best;
}

function tapFishNavigation(target) {
  if (String(currentPackage() || "") !== fishPackage) return false;
  const modal = ["确认支付","立即支付","付款方式","确认购买","验证码","安全验证"].some(function(label) {
    return !!selectors.firstNodeContaining(label);
  });
  if (modal || String(currentPackage() || "") !== fishPackage) return false;
  return !!((target.node && target.node.click()) || click(target.x,target.y));
}

// Return the stage on failure so history distinguishes an unreadable shortcut
// from a transition that never opened the listing manager.
function openXianyuPublishedItems() {
  if (String(currentPackage() || "") !== fishPackage &&
      !openDesktopShortcut(["闲鱼"], fishPackage, [], function() {
        return !!fishTab() || isXianyuPublishedPage() || !!selectors.firstNodeContaining("我的交易");
      }, 1800)) return "xianyu-launcher-not-ready";
  let deadline = Date.now() + 8000;
  let mineTapped = false, entryTapped = false, profileSeen = false;
  let nextOcr = Date.now() + 250;
  const reader = require("./xianyu-ocr.js");
  do {
    if (String(currentPackage() || "") !== fishPackage) return "xianyu-left-app";
    if (isXianyuPublishedPage()) return "published";
    var profile = !entryTapped && !!selectors.firstNodeContaining("我的交易");
    profileSeen = profileSeen || profile;
    var entry = profile && selectors.firstNodeContaining("我卖出的") ? tradeEntry() : null;
    var mine = !profileSeen && !mineTapped && !entryTapped ? fishTab() : null;
    if (!entry && !mine && Date.now() >= nextOcr) {
      var seen = reader.navigationState(reader.read());
      nextOcr = Date.now() + 650;
      if (seen.blocked) return "xianyu-navigation-unsafe-or-ambiguous";
      if (seen.published) return "published";
      profileSeen = profileSeen || !!seen.profile || !!seen.entry;
      if (!entryTapped) entry = seen.entry;
      if (!profileSeen && !mineTapped && !entryTapped) mine = seen.mine;
    }
    if (entry) {
      if (!tapFishNavigation(entry)) return "xianyu-trade-entry-tap-failed";
      entryTapped = true;
      deadline = Date.now() + 8000;
    } else if (mine) {
      if (!tapFishNavigation(mine)) return "xianyu-profile-tab-tap-failed";
      mineTapped = true;
      deadline = Date.now() + 8000;
    }
    sleep(150);
  } while (Date.now() < deadline);
  if (entryTapped) return "xianyu-listing-transition-timeout";
  return profileSeen || mineTapped ? "xianyu-trade-entry-not-found" : "xianyu-profile-tab-not-found";
}

function captureFailureEvidence(path) {
  if (!path) return null;
  try {
    requestScreenCapture(false);
    const image = captureScreen();
    images.save(image, path, "png", 90);
    image.recycle();
    return path;
  } catch (ignored) {
    return null;
  }
}

module.exports = {
  reopenPackage: reopenPackage,
  openDesktopShortcut: openDesktopShortcut,
  openWechatDesktopShortcut: openWechatDesktopShortcut,
  openXianyuPublishedItems: openXianyuPublishedItems,
  isXianyuPublishedPage: isXianyuPublishedPage,
  clickExact: clickExact,
  captureFailureEvidence: captureFailureEvidence
};
