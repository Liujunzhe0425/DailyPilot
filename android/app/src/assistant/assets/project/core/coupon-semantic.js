"use strict";

// OCR supplies words and rectangles, never a suggested action. All decisions
// stay local and require one unambiguous, unconditional daily-coupon row.
function normalized(text) {
  return String(text || "").replace(/[\s\u200b\u3000]/g, "");
}

function centerY(line) { return (line.top + line.bottom) / 2; }
function centerX(line) { return (line.left + line.right) / 2; }
function height(line) { return line.bottom - line.top; }
function unknown(detail, pageKnown, terminal) {
  return { state: "UNKNOWN", detail: "semantic-" + detail,
    pageKnown: pageKnown === true, terminal: terminal === true };
}

const CONDITIONS = /下单|购物|买好物|购买|订单|满\d|消费|交易|银行|开卡|转账|支付|充值|邀请|开通|订阅|会员|贷款|借款|视频|看剧|短剧|游戏|广告|任务|去完成|赚取|有机会|抽奖|兑换|外卖/;
const FREE_DAILY = /每日(?:免费)?(?:领|福利|提现券)|今日免费|免费(?:领|提现券)/;
const SECURITY = /验证码|人脸识别|安全验证|设备验证|请登录|登录后领取|账号异常/;

function amountOf(text) {
  const match = /^(?:(?:每日|今日)(?:免费)?|免费)?(\d{1,7}(?:\.\d{1,2})?)提现券$/.exec(normalized(text));
  return match && parseFloat(match[1]) > 0 ? String(parseFloat(match[1])) : null;
}

function actionState(text) {
  const value = normalized(text);
  if (/^(?:今日)?已领取$|^已领$|^领取成功$/.test(value)) return "COMPLETED_TODAY";
  if (/^(?:领取|立即领取|免费领取|立即免费领取|领取提现券)$/.test(value)) return "NOT_COMPLETED";
  return null;
}

function findTarget(frame) {
  if (!frame || frame.error || !(frame.width > 0) || frame.height / frame.width < 1.5 ||
    frame.height / frame.width > 2.5 || !Array.isArray(frame.lines)) return unknown("frame-unavailable");
  const width = frame.width;
  const lines = frame.lines.filter(function (line) {
    return line && isFinite(line.confidence) && line.confidence >= 0 && line.confidence <= 1 &&
      [line.left, line.top, line.right, line.bottom].every(function (n) { return typeof n === "number" && isFinite(n); }) &&
      line.left >= 0 && line.top >= 0 && line.right <= width && line.bottom <= frame.height &&
      line.right > line.left && line.bottom > line.top;
  });
  const header = lines.filter(function (line) { return line.confidence >= 0.55 && centerY(line) < frame.height * 0.35; });
  if (!header.some(function (line) { return /提现笔笔省/.test(normalized(line.text)); }) ||
    !header.some(function (line) { return /微信支付/.test(normalized(line.text)); })) return unknown("page-title-missing");
  if (lines.some(function (line) { return SECURITY.test(normalized(line.text)); })) return unknown("security-page", true, true);
  // Uncertain reward/control words still count as possible competing rows;
  // weak confidence must not make a second candidate disappear.
  const amounts = lines.filter(function (line) { return amountOf(line.text); });
  const actions = lines.filter(function (line) {
    return actionState(line.text) &&
      line.right - line.left <= width * 0.38 && line.bottom < frame.height * 0.96;
  });
  const candidates = [];
  let conditional = false;
  amounts.forEach(function (amount) {
    actions.forEach(function (action) {
      const dy = centerY(action) - centerY(amount);
      const sameRow = Math.abs(dy) <= Math.max(height(amount), height(action), width * 0.025) * 0.9 &&
        action.left >= amount.right + width * 0.025;
      const below = dy > Math.max(height(amount), height(action)) && dy <= width * 0.42 &&
        Math.abs(centerX(action) - centerX(amount)) <= width * 0.26;
      if (!sameRow && !below) return;
      const padding = Math.max(height(amount), height(action), width * 0.08);
      const top = Math.min(amount.top, action.top) - padding;
      const bottom = Math.max(amount.bottom, action.bottom) + padding;
      const context = lines.filter(function (line) {
        return centerY(line) >= top && centerY(line) <= bottom;
      });
      if (context.some(function (line) { return CONDITIONS.test(normalized(line.text)); })) {
        conditional = true;
        return;
      }
      // A vertical card needs an explicit free/daily label as well as the
      // amount. A distant generic claim button is never paired by proximity.
      if (!sameRow && (!context.some(function (line) { return FREE_DAILY.test(normalized(line.text)); }) ||
        actions.some(function (other) { return other !== action && centerY(other) > amount.bottom && centerY(other) < action.top; }))) return;
      const value = amountOf(amount.text);
      const key = [value, action.left, action.top, action.right, action.bottom].join(":");
      if (candidates.some(function (entry) { return entry.key === key; })) return;
      candidates.push({ key: key, amount: value, title: amount, action: action, state: actionState(action.text) });
    });
  });
  if (candidates.length !== 1) return unknown(candidates.length > 1 ? "ambiguous-candidates" :
    conditional ? "conditional-reward" : "daily-row-not-ready", true, candidates.length > 1 || conditional);
  const candidate = candidates[0];
  const action = candidate.action;
  const matchingAmounts = amounts.filter(function (line) {
    return amountOf(line.text) === candidate.amount && Math.abs(centerY(line) - centerY(action)) <=
      Math.max(height(line), height(action), width * 0.025) * 0.9;
  });
  // ML Kit's Chinese scores are not probabilities: the real control can be
  // correctly read at ~0.54. A medium-score amount needs independent proof
  // from the artwork's clear number AND its separate "提现券" caption.
  function corroborated(title) {
    return lines.some(function (number) {
      if (normalized(number.text) !== candidate.amount || number.confidence < 0.8 || number.right > title.left ||
        Math.abs(centerY(number) - centerY(title)) > width * 0.08) return false;
      return lines.some(function (caption) {
        return normalized(caption.text) === "提现券" && caption.confidence >= 0.5 &&
          Math.abs(centerX(caption) - centerX(number)) < width * 0.08 &&
          caption.top >= number.bottom - width * 0.02 && caption.top - number.bottom < width * 0.12;
      });
    });
  }
  const titles = matchingAmounts.length > 0 ? matchingAmounts : [candidate.title];
  if (action.confidence < 0.5 || !titles.some(function (title) {
    return title.confidence >= 0.72 || (title.confidence >= 0.6 && corroborated(title));
  })) return unknown("low-confidence", true);
  const scale = 1440 / width;
  return {
    state: candidate.state, amount: candidate.amount, method: "semantic", pageKnown: true,
    // Use the left part of the recognized control, away from right overlays.
    x: Math.round((action.left + (action.right - action.left) * 0.3) * scale),
    y: Math.round(centerY(action) * scale),
    detail: "visual-semantic-" + (candidate.state === "NOT_COMPLETED" ? "free-claim-button" : "claimed-button") +
      ";amount:" + candidate.amount + ";ocr-ms:" + (frame.elapsedMs || 0)
  };
}

function sameTarget(before, after) {
  return !!before && !!after && before.method === "semantic" && after.method === "semantic" &&
    before.state === "NOT_COMPLETED" && after.state === "NOT_COMPLETED" && before.amount === after.amount &&
    Math.abs(before.x - after.x) <= 28 && Math.abs(before.y - after.y) <= 28;
}

module.exports = { findTarget: findTarget, sameTarget: sameTarget };
