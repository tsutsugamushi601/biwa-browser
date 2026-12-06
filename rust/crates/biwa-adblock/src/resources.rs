// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 置き換え用の部品（`$redirect=` で返す空のファイル）と、スクリプトレット（`##+js(...)`）。
//!
//! uBlock Origin の部品集は GPL-3.0 なので使わない。ここの中身はすべてこのプロジェクトで書いた
//! Apache-2.0 のもの。名前（noop.js など）はフィルタから呼ばれる「目印」なので、よく使われる名前に合わせる。

use adblock::resources::{MimeType, Resource, ResourceType};
use base64::Engine as _;
use base64::prelude::BASE64_STANDARD;

/// 1x1 の透明 GIF（GIF89a、ここで組み立てたもの）。
const GIF_1X1: &[u8] = &[
    0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00, 0x80, 0x00, 0x00, 0x00, 0x00,
    0x00, 0xff, 0xff, 0xff, 0x21, 0xf9, 0x04, 0x01, 0x00, 0x00, 0x00, 0x00, 0x2c, 0x00, 0x00,
    0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x02, 0x02, 0x44, 0x01, 0x00, 0x3b,
];

fn res(name: &str, aliases: &[&str], kind: ResourceType, body: &[u8]) -> Resource {
    Resource {
        name: name.to_owned(),
        aliases: aliases.iter().map(|s| (*s).to_owned()).collect(),
        kind,
        content: BASE64_STANDARD.encode(body),
        dependencies: Vec::new(),
        permission: Default::default(),
    }
}

fn with_deps(mut r: Resource, deps: &[&str]) -> Resource {
    r.dependencies = deps.iter().map(|s| (*s).to_owned()).collect();
    r
}

/// エンジンに入れる部品の一覧。
pub fn builtin() -> Vec<Resource> {
    use MimeType::*;
    vec![
        res("noop.js", &["noopjs", "blank-js"], ResourceType::Mime(ApplicationJavascript), b"(function(){})();"),
        res("noop.txt", &["nooptext"], ResourceType::Mime(TextPlain), b""),
        res("empty", &[], ResourceType::Mime(TextPlain), b""),
        res("noop.html", &["noopframe"], ResourceType::Mime(TextHtml), b"<!DOCTYPE html><html><head></head><body></body></html>"),
        res("noop.css", &[], ResourceType::Mime(TextCss), b""),
        res("noop.json", &["noopjson"], ResourceType::Mime(ApplicationJson), b"{}"),
        res("1x1.gif", &["1x1-transparent.gif"], ResourceType::Mime(ImageGif), GIF_1X1),
        res(
            "googletagservices_gpt.js",
            &["googletagservices.com/gpt.js"],
            ResourceType::Mime(ApplicationJavascript),
            GPT_STUB.as_bytes(),
        ),
        res("set-constant.js", &["set.js"], ResourceType::Template, SET_CONSTANT.as_bytes()),
        with_deps(
            res("abort-on-property-read.js", &["aopr.js"], ResourceType::Template, ABORT_ON_READ.as_bytes()),
            &["biwa-silence-error.fn"],
        ),
        with_deps(
            res("abort-on-property-write.js", &["aopw.js"], ResourceType::Template, ABORT_ON_WRITE.as_bytes()),
            &["biwa-silence-error.fn"],
        ),
        res("biwa-silence-error.fn", &[], ResourceType::Mime(FnJavascript), SILENCE_ERROR.as_bytes()),
    ]
}

/// Google の広告タグ（gpt.js）を止めたときに代わりに返す物。`googletag.cmd.push(fn)` の fn をすぐ呼び、
/// `googletag.pubads().refresh()` などを何もしない形で受け付ける（ページのスクリプトがエラーで止まらないように）。
const GPT_STUB: &str = r#"(function () {
var noop = function () {};
var chain = function (obj, names) { names.forEach(function (n) { obj[n] = function () { return obj; }; }); return obj; };
var slot = chain({}, ['addService', 'clearCategoryExclusions', 'clearTargeting', 'defineSizeMapping', 'set',
  'setCategoryExclusion', 'setClickUrl', 'setCollapseEmptyDiv', 'setConfig', 'setForceSafeFrame',
  'setSafeFrameConfig', 'setTargeting', 'updateTargetingFromMap']);
slot.getAdUnitPath = function () { return ''; };
slot.getSlotElementId = function () { return ''; };
slot.getTargeting = function () { return []; };
slot.getTargetingKeys = function () { return []; };
slot.getResponseInformation = function () { return null; };
slot.get = function () { return null; };
slot.getServices = function () { return []; };
slot.getSizes = function () { return []; };
var pubads = chain({}, ['addEventListener', 'removeEventListener', 'clear', 'clearCategoryExclusions',
  'clearTargeting', 'collapseEmptyDivs', 'disableInitialLoad', 'display', 'enableAsyncRendering',
  'enableLazyLoad', 'enableSingleRequest', 'enableVideoAds', 'refresh', 'set', 'setCentering',
  'setCategoryExclusion', 'setCookieOptions', 'setForceSafeFrame', 'setLocation', 'setPrivacySettings',
  'setPublisherProvidedId', 'setRequestNonPersonalizedAds', 'setSafeFrameConfig', 'setTagForChildDirectedTreatment',
  'setTagForUnderAgeOfConsent', 'setTargeting', 'setVideoContent', 'updateCorrelator']);
pubads.get = function () { return null; };
pubads.getAttributeKeys = function () { return []; };
pubads.getName = function () { return 'publisher_ads'; };
pubads.getSlotIdMap = function () { return {}; };
pubads.getSlots = function () { return []; };
pubads.getTargeting = function () { return []; };
pubads.getTargetingKeys = function () { return []; };
pubads.isInitialLoadDisabled = function () { return true; };
var gt = window.googletag || {};
var queued = Array.isArray(gt.cmd) ? gt.cmd : [];
var run = function (f) { try { if (typeof f === 'function') f(); } catch (e) {} };
gt.apiReady = true;
gt.pubadsReady = true;
gt.pubads = function () { return pubads; };
var companion = chain({}, ['addEventListener', 'removeEventListener', 'set', 'setRefreshUnfilledSlots']);
companion.get = function () { return null; };
companion.getAttributeKeys = function () { return []; };
var content = chain({}, ['addEventListener', 'removeEventListener', 'set', 'setContent']);
content.get = function () { return null; };
content.getAttributeKeys = function () { return []; };
gt.companionAds = function () { return companion; };
gt.content = function () { return content; };
gt.enums = { OutOfPageFormat: { TOP_ANCHOR: 2, BOTTOM_ANCHOR: 3, REWARDED: 4, INTERSTITIAL: 5,
  LEFT_SIDE_RAIL: 6, RIGHT_SIDE_RAIL: 7, AD_INTERSTITIAL: 5, GAME_MANUAL_INTERSTITIAL: 8 },
  TrafficSource: { ORGANIC: 0, PURCHASED: 1 } };
gt.defineSlot = function () { return slot; };
gt.defineOutOfPageSlot = function () { return slot; };
gt.destroySlots = function () { return true; };
gt.getVersion = function () { return ''; };
gt.display = noop; gt.enableServices = noop; gt.disablePublisherConsole = noop;
gt.openConsole = noop; gt.setAdIframeTitle = noop; gt.setConfig = noop;
gt.sizeMapping = function () { var b = { addSize: function () { return b; }, build: function () { return []; } }; return b; };
// cmd は配列のまま（Array.isArray や length を見るページがある）、push だけ「すぐ呼ぶ」に替える
var cmd = [];
cmd.push = function () { for (var i = 0; i < arguments.length; i++) run(arguments[i]); return cmd.length; };
gt.cmd = cmd;
window.googletag = gt;
queued.forEach(run);
})();"#;

// --- スクリプトレット ---
// 「function 名前(引数…) {」で始まる形にすると、adblock-rust がフィルタの引数を JSON の文字列として
// 安全に埋めて `名前("a", "b")` と呼ぶ（引数でスクリプトを書き換えられない）。

/// `##+js(set-constant, a.b.c, value)`: プロパティを決まった値に固定する。
const SET_CONSTANT: &str = r#"function biwaSetConstant(path, raw) {
if (typeof path !== 'string' || path === '') return;
var noop = function () {};
var map = { 'undefined': undefined, 'null': null, 'true': true, 'false': false, 'noopFunc': noop,
  'trueFunc': function () { return true; }, 'falseFunc': function () { return false; },
  "''": '', '""': '', 'emptyStr': '', 'emptyArr': [], 'emptyObj': {}, '0': 0, '1': 1, '-1': -1 };
var value;
if (Object.prototype.hasOwnProperty.call(map, raw)) { value = map[raw]; }
else if (/^-?\d+(\.\d+)?$/.test(raw)) { value = Number(raw); if (Math.abs(value) > 0x7fff) return; }
else return;
var parts = path.split('.');
var define = function (owner, i) {
  var key = parts[i];
  if (i === parts.length - 1) {
    try { Object.defineProperty(owner, key, { configurable: false, get: function () { return value; }, set: function () {} }); } catch (e) {}
    return;
  }
  var cur = owner[key];
  if (cur instanceof Object) { define(cur, i + 1); return; }
  try {
    Object.defineProperty(owner, key, { configurable: true,
      get: function () { return cur; },
      set: function (v) { cur = v; if (v instanceof Object) define(v, i + 1); } });
  } catch (e) {}
};
define(window, 0);
}"#;

/// `##+js(abort-on-property-read, a.b)`: 読まれたら例外にして、そのスクリプトを止める。
const ABORT_ON_READ: &str = r#"function biwaAbortOnRead(path) {
if (typeof path !== 'string' || path === '') return;
var magic = 'biwa' + Math.random().toString(36).slice(2);
var parts = path.split('.');
var trap = function (owner, i) {
  var key = parts[i];
  if (i === parts.length - 1) {
    try { Object.defineProperty(owner, key, { configurable: false, get: function () { throw new ReferenceError(magic); }, set: function () {} }); } catch (e) {}
    return;
  }
  var cur = owner[key];
  if (cur instanceof Object) { trap(cur, i + 1); return; }
  try {
    Object.defineProperty(owner, key, { configurable: true,
      get: function () { return cur; },
      set: function (v) { cur = v; if (v instanceof Object) trap(v, i + 1); } });
  } catch (e) {}
};
trap(window, 0);
biwaSilenceError(magic);
}"#;

/// `##+js(abort-on-property-write, a)`: 書き込まれたら例外にする。
const ABORT_ON_WRITE: &str = r#"function biwaAbortOnWrite(prop) {
if (typeof prop !== 'string' || prop === '' || prop.indexOf('.') !== -1) return;
var magic = 'biwa' + Math.random().toString(36).slice(2);
try {
  delete window[prop];
  Object.defineProperty(window, prop, { configurable: false, get: function () { return undefined; },
    set: function () { throw new ReferenceError(magic); } });
} catch (e) {}
biwaSilenceError(magic);
}"#;

/// 上の2つが投げた例外だけを、コンソールのエラーとして出さない。
const SILENCE_ERROR: &str = r#"function biwaSilenceError(magic) {
var prev = window.onerror;
window.onerror = function (msg) {
  if (typeof msg === 'string' && msg.indexOf(magic) !== -1) return true;
  return prev instanceof Function ? prev.apply(this, arguments) : false;
};
}"#;
