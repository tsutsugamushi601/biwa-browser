/*
 * Copyright (C) 2026 Biwa Browser contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * WebMCP（navigator.modelContext）の受け口。エージェント用の WebView にだけ、ページより先に入れる
 * （addDocumentStartJavaScript）。ページが registerTool / provideContext で用意した機能を覚え、
 * エージェントの JS（agent.js）から一覧・呼び出しができるようにする。
 *
 * window.__biwaWebMcp は書き換え・削除できない形で置く（ページが偽の一覧を差し込めないように）。
 * 呼び出しは Rust の安全ゲートを通った物だけ（readOnlyHint の無い機能は人の確認が要る）。
 *
 * ページと同じ JS の世界で動くので、ページが後から組み込み関数（Map・JSON など）を差し替えても
 * 困らないよう、使う関数は最初に手元へ取っておく。登録された機能の名前・説明・入力の形・readOnlyHint は
 * 登録のときに写しを取り、あとでページが元の物を書き換えても変わらないようにする。
 * （同じ世界なので完全には守れない。最後の守りは Rust の安全ゲートと人の確認）
 */
(function () {
  'use strict';
  if (window.__biwaWebMcp) return;
  // ページより先に、使う組み込み関数を取っておく
  var apply = Reflect.apply;
  var MapCls = Map;
  var mapGet = Map.prototype.get, mapSet = Map.prototype.set, mapDel = Map.prototype.delete;
  var mapClear = Map.prototype.clear, mapForEach = Map.prototype.forEach;
  var jsonParse = JSON.parse, jsonStringify = JSON.stringify;
  var Str = String, isArray = Array.isArray;
  var tools = new MapCls();
  var results = new MapCls();
  var seq = 0;

  function mget(m, k) { return apply(mapGet, m, [k]); }
  function mset(m, k, v) { apply(mapSet, m, [k, v]); }
  function mdel(m, k) { apply(mapDel, m, [k]); }
  function mclear(m) { apply(mapClear, m, []); }

  function add(t) {
    if (!t || typeof t.name !== 'string' || !t.name || typeof t.execute !== 'function') {
      throw new TypeError('registerTool: name and execute are required');
    }
    // 登録のときの姿で固定する（あとから annotations や execute を書き換えても効かない）
    var schema = null;
    try { schema = apply(jsonStringify, JSON, [t.inputSchema || null]); } catch (e) { schema = null; }
    var a = t.annotations;
    mset(tools, Str(t.name), {
      name: Str(t.name),
      description: Str(t.description || ''),
      schema: typeof schema === 'string' ? schema : 'null',
      readOnly: !!(a && a.readOnlyHint === true),
      execute: t.execute,
      self: t
    });
  }

  var registry = {
    list: function () {
      var out = [];
      apply(mapForEach, tools, [function (t) {
        var schema = null;
        try { schema = apply(jsonParse, JSON, [t.schema]); } catch (e) { schema = null; }
        if (out.length < 30) out[out.length] = { name: t.name, description: t.description, inputSchema: schema, readOnly: t.readOnly };
      }]);
      return out;
    },
    call: function (name, args) {
      var token = 'r' + (++seq);
      var t = mget(tools, name);
      if (!t) {
        mset(results, token, { ok: false, code: 'tool_missing', arg: name });
        return token;
      }
      var client = { requestUserInteraction: function () { return Promise.reject(new Error('not supported')); } };
      Promise.resolve()
        .then(function () { return apply(t.execute, t.self, [args || {}, client]); })
        .then(function (r) {
          var text;
          if (r && isArray(r.content)) {
            text = r.content.map(function (c) { return c && c.type === 'text' ? String(c.text) : ''; }).join('\n');
          } else {
            try { text = typeof r === 'string' ? r : apply(jsonStringify, JSON, [r]); } catch (e) { text = Str(r); }
          }
          mset(results, token, { ok: !(r && r.isError), msg: Str(text || '').slice(0, 4000) });
        }, function (e) {
          mset(results, token, { ok: false, msg: Str(e && e.message || e).slice(0, 500) });
        });
      return token;
    },
    result: function (token) {
      var r = mget(results, token);
      if (r) mdel(results, token);
      return r || null;
    }
  };
  // agent.js（ページの読み取り）が使う組み込み関数の、ページが手を出す前の姿。
  // ページが getComputedStyle や JSON.stringify を差し替えて「見えない文字を見える」と偽らせないため
  var elProto = Element.prototype;
  registry.native = Object.freeze({
    apply: apply,
    stringify: jsonStringify,
    computedStyle: window.getComputedStyle,
    propertyValue: CSSStyleDeclaration.prototype.getPropertyValue,
    rect: elProto.getBoundingClientRect,
    getAttr: elProto.getAttribute,
    hasAttr: elProto.hasAttribute,
    Map: MapCls,
    mapGet: mapGet,
    mapSet: mapSet,
    mapHas: Map.prototype.has
  });
  Object.defineProperty(window, '__biwaWebMcp', { value: Object.freeze(registry), writable: false, configurable: false, enumerable: false });

  if (!('modelContext' in navigator)) {
    var mc = {
      registerTool: function (t) {
        add(t);
        var n = Str(t.name);
        return { unregister: function () { mdel(tools, n); } };
      },
      unregisterTool: function (name) { mdel(tools, Str(name)); },
      provideContext: function (ctx) {
        mclear(tools);
        var list = (ctx && ctx.tools) || [];
        for (var i = 0; i < list.length; i++) add(list[i]);
      },
      clearContext: function () { mclear(tools); }
    };
    Object.defineProperty(navigator, 'modelContext', { value: Object.freeze(mc), configurable: false, enumerable: true });
  }
})();
