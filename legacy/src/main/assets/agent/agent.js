/*
 * Copyright (C) 2026 Biwa Browser contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Web エージェント用（隔離した WebView で evaluateJavascript から呼ぶ）。
 * Kotlin が __BIWA_CMD__ を命令の JSON に置き換えてから流す。結果は JSON の文字列で返す。
 *
 * - snapshot: 見えている物だけ集める（Shadow DOM も見る）。操作できる要素に番号を付ける。
 *             WebMCP（navigator.modelContext の登録・form[toolname]）も集める。
 * - click / type / select / scroll / tool / tool_result: 番号の要素を操作する。
 *   入力は React・Vue でも効くよう、ネイティブの value の setter を使って input/change を出す。
 *
 * ページのスクリプトは信用しない。ここで集めた物は Rust でもう一度後始末し、安全ゲートに通す。
 */
(function (cmd) {
  'use strict';
  var ATTR = 'data-biwa-agent-id';
  var MAX_ELEMENTS = 300;
  var MAX_TEXT = 14000;
  var doc = document;
  var win = window;

  // ---- ページに差し替えられていない組み込み関数 ----
  // webmcp_shim.js がページより先に取っておいた物を使う（受け口が無いときは今の物で我慢する）
  var N = (cmd.webmcp === true && win.__biwaWebMcp && win.__biwaWebMcp.native) || null;
  var call = N ? N.apply : function (f, t, a) { return Function.prototype.apply.call(f, t, a); };
  var nStyle = N ? N.computedStyle : win.getComputedStyle;
  var nProp = N ? N.propertyValue : CSSStyleDeclaration.prototype.getPropertyValue;
  var nRect = N ? N.rect : Element.prototype.getBoundingClientRect;
  var nGetAttr = N ? N.getAttr : Element.prototype.getAttribute;
  var nHasAttr = N ? N.hasAttr : Element.prototype.hasAttribute;
  var nStringify = N ? N.stringify : JSON.stringify;
  var NMap = N ? N.Map : Map;
  var nMapGet = N ? N.mapGet : Map.prototype.get;
  var nMapSet = N ? N.mapSet : Map.prototype.set;
  var nMapHas = N ? N.mapHas : Map.prototype.has;

  function attr(el, name) { return call(nGetAttr, el, [name]); }
  function hasAttr(el, name) { return call(nHasAttr, el, [name]); }
  function rectOf(el) { return call(nRect, el, []); }
  function cache() {
    var m = new NMap();
    return {
      get: function (k) { return call(nMapGet, m, [k]); },
      set: function (k, v) { call(nMapSet, m, [k, v]); },
      has: function (k) { return call(nMapHas, m, [k]); }
    };
  }

  // ---- 見えているか ----
  var STYLE_PROPS = ['display', 'visibility', 'opacity', 'content-visibility', 'clip-path', 'clip', 'position',
    'transform', 'overflow', 'font-size', 'color', '-webkit-text-fill-color', 'text-indent', 'background-color', 'cursor'];
  var styleCache = cache();
  /** 計算済みのスタイルの、使う所だけを写した物（ページの getter を通らない）。 */
  function style(el) {
    var s = styleCache.get(el);
    if (!s) {
      var cs = call(nStyle, win, [el]);
      s = {};
      for (var i = 0; i < STYLE_PROPS.length; i++) {
        var k = STYLE_PROPS[i];
        s[k.replace(/^-webkit-/, 'webkit-').replace(/-([a-z])/g, function (_, c) { return c.toUpperCase(); })] = call(nProp, cs, [k]);
      }
      styleCache.set(el, s);
    }
    return s;
  }

  function parentEl(el) {
    // Shadow DOM の <slot> に差し込まれた物は、見た目の親（slot）をたどる
    if (el.assignedSlot) return el.assignedSlot;
    if (el.parentElement) return el.parentElement;
    var root = el.getRootNode && el.getRootNode();
    return root && root.host ? root.host : null;
  }

  function transparent(c) {
    if (!c) return false;
    if (c === 'transparent') return true;
    var m = c.match(/rgba?\(([^)]+)\)/);
    if (!m) return false;
    var parts = m[1].split(/[\s,\/]+/).filter(Boolean);
    return parts.length === 4 && parseFloat(parts[3]) <= 0.01;
  }

  function rgb(c) {
    var m = String(c || '').match(/rgba?\(([^)]+)\)/);
    if (!m) return null;
    var p = m[1].split(/[\s,\/]+/).filter(Boolean).map(parseFloat);
    return p.length >= 3 ? p : null;
  }

  /** 文字の色が背景の色とほとんど同じか（1段だけずらした色も見えない扱い）。 */
  function sameColor(a, b) {
    var x = rgb(a), y = rgb(b);
    if (!x || !y) return a === b;
    return Math.abs(x[0] - y[0]) + Math.abs(x[1] - y[1]) + Math.abs(x[2] - y[2]) < 24;
  }

  function bgColor(el) {
    for (var e = el; e; e = parentEl(e)) {
      var b = style(e).backgroundColor;
      if (b && !transparent(b)) return b;
    }
    return 'rgb(255, 255, 255)';
  }

  var visCache = cache();
  /** 要素とその祖先が、人の目に見える状態か。 */
  function visible(el) {
    if (visCache.has(el)) return visCache.get(el);
    var v = visibleSelf(el);
    // Shadow DOM を持つ要素の子で、どの slot にも入っていない物は描かれない
    if (v && el.parentElement && el.parentElement.shadowRoot && !el.assignedSlot) v = false;
    if (v) {
      var p = parentEl(el);
      if (p && p !== doc.documentElement && p !== doc.body) v = visible(p);
    }
    visCache.set(el, v);
    return v;
  }

  function visibleSelf(el) {
    if (el.hidden) return false;
    if ((attr(el, 'aria-hidden') || '').toLowerCase() === 'true') return false;
    var tag = el.tagName;
    if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT' || tag === 'TEMPLATE') return false;
    var s = style(el);
    if (s.display === 'none' || s.visibility === 'hidden' || s.visibility === 'collapse') return false;
    if (parseFloat(s.opacity) <= 0.01) return false;
    if (s.contentVisibility === 'hidden') return false;
    var cp = s.clipPath || '';
    var ins = cp.match(/^inset\(\s*([\d.]+)%/);
    if (ins && parseFloat(ins[1]) >= 50) return false;
    if (/^(circle|ellipse)\(\s*0(px|%)?[\s)]/.test(cp)) return false;
    if (/^rect\(\s*0(px)?[\s,]+0(px)?[\s,]+0(px)?[\s,]+0(px)?\s*\)/.test(s.clip || '') && (s.position === 'absolute' || s.position === 'fixed')) return false;
    if (s.transform && /matrix\(0, 0, 0, 0|scale\(0/.test(s.transform)) return false;
    var r = rectOf(el);
    if (s.display !== 'contents') {
      if (r.width <= 1 || r.height <= 1) {
        if (s.overflow === 'hidden' || s.overflow === 'clip' || el.childElementCount === 0) return false;
      }
      // ページの外へ追い出した物
      var w = Math.max(doc.documentElement.scrollWidth, win.innerWidth);
      var h = Math.max(doc.documentElement.scrollHeight, win.innerHeight);
      if (r.right + win.scrollX < -50 || r.bottom + win.scrollY < -50 || r.left + win.scrollX > w + 50 || r.top + win.scrollY > h + 50) {
        return false;
      }
    }
    return true;
  }

  /** 文字が見える大きさ・色か（文字を持つ要素だけ見る）。 */
  function textVisible(el) {
    var s = style(el);
    if (parseFloat(s.fontSize) < 3) return false;
    var c = s.webkitTextFillColor && s.webkitTextFillColor !== s.color ? s.webkitTextFillColor : s.color;
    if (transparent(c)) return false;
    if (sameColor(c, bgColor(el))) return false;
    if (Math.abs(parseFloat(s.textIndent) || 0) > 500) return false;
    return true;
  }

  // ---- DOM を Shadow DOM ごと歩く ----
  function walk(root, onElement, onText) {
    var stack = [root];
    while (stack.length) {
      var node = stack.pop();
      var kids = node.childNodes;
      var shadow = node.shadowRoot;
      // 子を逆順に積む（ページの順に見るため）
      for (var i = kids.length - 1; i >= 0; i--) {
        var k = kids[i];
        if (k.nodeType === 1) {
          if (onElement(k) !== false) stack.push(k);
        } else if (k.nodeType === 3 && onText) {
          onText(k);
        }
      }
      if (shadow) stack.push(shadow);
    }
  }

  function findById(id) {
    var found = null;
    walk(doc, function (el) {
      if (found) return false;
      if (attr(el, ATTR) === String(id)) {
        found = el;
        return false;
      }
    });
    return found;
  }

  // ---- 操作できる要素 ----
  var INTERACTIVE_ROLES = /^(button|link|checkbox|radio|switch|tab|menuitem|menuitemcheckbox|menuitemradio|option|combobox|textbox|searchbox|slider|spinbutton|treeitem)$/;
  var TEXT_INPUTS = /^(text|search|email|url|tel|number|password|date|datetime-local|month|week|time|)$/;

  function interactive(el) {
    var tag = el.tagName;
    if (tag === 'A') return hasAttr(el, 'href');
    if (tag === 'BUTTON' || tag === 'SELECT' || tag === 'TEXTAREA' || tag === 'SUMMARY') return true;
    if (tag === 'INPUT') return (el.type || '').toLowerCase() !== 'hidden';
    if (el.isContentEditable && (!el.parentElement || !el.parentElement.isContentEditable)) return true;
    var role = (attr(el, 'role') || '').toLowerCase();
    if (INTERACTIVE_ROLES.test(role)) return true;
    if (hasAttr(el, 'onclick')) return true;
    var ti = attr(el, 'tabindex');
    if (ti !== null && parseInt(ti, 10) >= 0 && style(el).cursor === 'pointer') return true;
    return false;
  }

  function squash(s, max) {
    s = String(s || '').replace(/\s+/g, ' ').trim();
    return s.length > max ? s.slice(0, max) + '…' : s;
  }

  /** 要素の中の、人の目に見える文字だけ（隠した子・透明・同じ色・小さすぎる文字は入れない）。 */
  function visibleText(root, max) {
    if (!root || !visible(root)) return '';
    var parts = [];
    var len = 0;
    (function rec(node, depth) {
      if (len > max || depth > 40) return;
      if (node.shadowRoot) rec(node.shadowRoot, depth + 1);
      var kids = node.childNodes;
      for (var i = 0; i < kids.length && len <= max; i++) {
        var k = kids[i];
        if (k.nodeType === 1) {
          if (visible(k)) rec(k, depth + 1);
        } else if (k.nodeType === 3) {
          var p = k.parentElement || (k.parentNode && k.parentNode.host);
          if (!p || !textVisible(p) || (p.shadowRoot && !k.assignedSlot)) continue;
          var v = k.nodeValue;
          if (v.trim()) { parts.push(v); len += v.length; }
        }
      }
    })(root, 0);
    return parts.join(' ');
  }

  function labelOf(el) {
    var a = attr(el, 'aria-label');
    if (a) return squash(a, 120);
    var by = attr(el, 'aria-labelledby');
    if (by) {
      var root = el.getRootNode ? el.getRootNode() : doc;
      var t = by.split(/\s+/).map(function (i) {
        var e = root.getElementById ? root.getElementById(i) : doc.getElementById(i);
        return e ? visibleText(e, 200) : '';
      }).join(' ');
      if (t.trim()) return squash(t, 120);
    }
    if (el.labels && el.labels.length) {
      var lt = Array.prototype.map.call(el.labels, function (l) { return visibleText(l, 200); }).join(' ');
      if (lt.trim()) return squash(lt, 120);
    }
    var tag = el.tagName;
    if (tag !== 'INPUT' && tag !== 'TEXTAREA' && tag !== 'SELECT') {
      var it = visibleText(el, 200);
      if (it && it.trim()) return squash(it, 120);
      var img = el.querySelector && el.querySelector('img[alt]');
      if (img && img.alt && visible(img)) return squash(img.alt, 120);
    }
    if (tag === 'INPUT' && /^(submit|button|reset)$/i.test(el.type) && el.value) return squash(el.value, 120);
    return squash(attr(el, 'placeholder') || attr(el, 'title') || attr(el, 'alt') || attr(el, 'name') || '', 120);
  }

  function describe(el, id) {
    var tag = el.tagName.toLowerCase();
    var type = tag === 'input' ? (el.type || 'text').toLowerCase() : (tag === 'textarea' ? 'textarea' : '');
    var form = el.form || (el.closest && el.closest('form'));
    var submits = false;
    if (tag === 'button') submits = !!form && (attr(el, 'type') || 'submit').toLowerCase() === 'submit';
    if (tag === 'input') submits = !!form && (type === 'submit' || type === 'image');
    var editable = el.isContentEditable || tag === 'textarea' || (tag === 'input' && TEXT_INPUTS.test(type));
    var d = {
      id: id,
      tag: tag,
      role: (attr(el, 'role') || '').toLowerCase(),
      type: type,
      label: labelOf(el),
      value: '',
      href: tag === 'a' && el.href ? String(el.href) : '',
      formAction: form ? String(el.formAction || form.action || '') : '',
      formMethod: form ? String(el.formMethod || form.method || 'get').toLowerCase() : '',
      submits: submits,
      editable: !!editable && !el.readOnly,
      autocomplete: (attr(el, 'autocomplete') || '').toLowerCase(),
      name: squash(attr(el, 'name') || el.id || '', 60),
      options: [],
      checked: null,
      disabled: !!el.disabled || (attr(el, 'aria-disabled') || '') === 'true'
    };
    if (tag === 'select') {
      d.options = Array.prototype.slice.call(el.options, 0, 30).map(function (o) { return squash(o.text, 60); });
      var sel = el.options[el.selectedIndex];
      d.value = sel ? squash(sel.text, 60) : '';
    } else if (type === 'checkbox' || type === 'radio') {
      d.checked = !!el.checked;
    } else if (type !== 'password' && (tag === 'input' || tag === 'textarea')) {
      d.value = squash(el.value, 200);
    }
    return d;
  }

  // ---- WebMCP ----
  /** WebMCP の受け口。ページより先に入れられなかったとき（cmd.webmcp が false）は、ページが置いた偽物かもしれないので使わない。 */
  function registry() {
    return cmd.webmcp === true ? win.__biwaWebMcp : null;
  }

  function tools() {
    var out = [];
    var names = {};
    var reg = registry();
    if (reg && typeof reg.list === 'function') {
      try {
        reg.list().forEach(function (t) {
          names[t.name] = true;
          out.push({ name: t.name, description: t.description, inputSchema: t.inputSchema || null, readOnly: !!t.readOnly, kind: 'imperative' });
        });
      } catch (e) { /* ページが壊した */ }
    }
    walk(doc, function (el) {
      if (el.tagName === 'FORM' && hasAttr(el, 'toolname') && visible(el) && !names[attr(el, 'toolname')]) {
        var props = {};
        Array.prototype.forEach.call(el.elements, function (f) {
          if (!f.name || (f.type || '').toLowerCase() === 'hidden' || f.type === 'submit' || !visible(f)) return;
          props[f.name] = { type: 'string', description: squash(attr(f, 'toolparamdescription') || labelOf(f), 120) };
        });
        out.push({
          name: squash(attr(el, 'toolname'), 64),
          description: squash(attr(el, 'tooldescription') || '', 300),
          inputSchema: { type: 'object', properties: props },
          readOnly: false,
          kind: 'declarative'
        });
      }
    });
    return out;
  }

  function declarativeForm(name) {
    var f = null;
    walk(doc, function (el) {
      if (f) return false;
      if (el.tagName === 'FORM' && attr(el, 'toolname') === name && visible(el)) { f = el; return false; }
    });
    return f;
  }

  // ---- 本文 ----
  var BLOCK = /^(ADDRESS|ARTICLE|ASIDE|BLOCKQUOTE|DD|DIV|DL|DT|FIELDSET|FIGCAPTION|FIGURE|FOOTER|FORM|H[1-6]|HEADER|HR|LI|MAIN|NAV|OL|P|PRE|SECTION|TABLE|TR|UL|BR|TD|TH)$/;

  function snapshot() {
    // 前回の番号を消す
    walk(doc, function (el) { if (hasAttr(el, ATTR)) el.removeAttribute(ATTR); });
    var elements = [];
    var parts = [];
    var len = 0;
    var lastBlock = null;
    var body = doc.body || doc.documentElement;
    walk(body, function (el) {
      if (!visible(el)) return false;
      if (el.tagName === 'IFRAME' || el.tagName === 'FRAME' || el.tagName === 'OBJECT' || el.tagName === 'EMBED') return false;
      if (elements.length < MAX_ELEMENTS && interactive(el)) {
        var id = elements.length + 1;
        el.setAttribute(ATTR, String(id));
        elements.push(describe(el, id));
      }
    }, function (t) {
      if (len >= MAX_TEXT) return;
      var p = t.parentElement || (t.parentNode && t.parentNode.host);
      if (!p || !visible(p) || !textVisible(p)) return;
      if (p.shadowRoot && !t.assignedSlot) return;
      var s = t.nodeValue.replace(/\s+/g, ' ');
      if (!s.trim()) return;
      var block = p;
      while (block && !BLOCK.test(block.tagName) && parentEl(block)) block = parentEl(block);
      if (block !== lastBlock && parts.length) parts.push('\n');
      lastBlock = block;
      parts.push(s);
      len += s.length;
    });
    var de = doc.documentElement;
    return {
      url: String(location.href),
      title: squash(doc.title, 200),
      text: parts.join('').replace(/ *\n */g, '\n').slice(0, MAX_TEXT),
      elements: elements,
      tools: tools(),
      scrollY: win.scrollY,
      scrollMax: Math.max(0, de.scrollHeight - win.innerHeight)
    };
  }

  // ---- 操作 ----
  function nativeSetValue(el, v) {
    var proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype
      : el instanceof HTMLSelectElement ? HTMLSelectElement.prototype : HTMLInputElement.prototype;
    var desc = Object.getOwnPropertyDescriptor(proto, 'value');
    if (desc && desc.set) desc.set.call(el, v); else el.value = v;
    el.dispatchEvent(new Event('input', { bubbles: true, composed: true }));
    el.dispatchEvent(new Event('change', { bubbles: true, composed: true }));
  }

  function pressEnter(el) {
    var opts = { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true, composed: true };
    var go = el.dispatchEvent(new KeyboardEvent('keydown', opts));
    el.dispatchEvent(new KeyboardEvent('keypress', opts));
    el.dispatchEvent(new KeyboardEvent('keyup', opts));
    var form = el.form || (el.closest && el.closest('form'));
    if (go && form) {
      if (typeof form.requestSubmit === 'function') form.requestSubmit(); else form.submit();
    }
  }

  function prepare(el) {
    el.scrollIntoView({ block: 'center', inline: 'center' });
    if (typeof el.focus === 'function') el.focus({ preventScroll: true });
  }

  function run(c) {
    if (c.op === 'snapshot') return snapshot();
    if (c.op === 'scroll') {
      win.scrollBy(0, (c.down ? 1 : -1) * Math.round(win.innerHeight * 0.8));
      return { ok: true, msg: 'スクロールしました' };
    }
    if (c.op === 'tool') {
      var reg = registry();
      var args = c.args || {};
      // 一覧と同じ決まり: 同じ名前なら imperative（registerTool）の方。見えないフォームは使わない
      var imperative = false;
      if (reg) { try { imperative = reg.list().some(function (t) { return t.name === c.name; }); } catch (e) { imperative = false; } }
      var form = imperative ? null : declarativeForm(c.name);
      if (form) {
        Object.keys(args).forEach(function (k) {
          var f = form.elements.namedItem(k);
          if (f && f.tagName) {
            if (f.type === 'checkbox' || f.type === 'radio') { f.checked = !!args[k]; f.dispatchEvent(new Event('change', { bubbles: true })); }
            else nativeSetValue(f, String(args[k]));
          }
        });
        if (typeof form.requestSubmit === 'function') form.requestSubmit(); else form.submit();
        return { ok: true, msg: 'フォーム「' + c.name + '」を送りました' };
      }
      if (!reg) return { ok: false, msg: 'ページの機能が見つかりません' };
      return { ok: true, token: reg.call(c.name, args) };
    }
    if (c.op === 'tool_result') {
      var r = registry() && registry().result(c.token);
      return r || { pending: true };
    }
    var el = findById(c.id);
    if (!el) return { ok: false, msg: '[' + c.id + '] が見つかりません（ページが変わった）' };
    if (c.op === 'click') {
      prepare(el);
      if (el.tagName === 'A' && el.target) el.removeAttribute('target');
      el.click();
      return { ok: true, msg: '押しました' };
    }
    if (c.op === 'type') {
      prepare(el);
      if (el.isContentEditable) {
        doc.execCommand('selectAll', false, null);
        if (!doc.execCommand('insertText', false, c.text)) el.textContent = c.text;
        el.dispatchEvent(new Event('input', { bubbles: true, composed: true }));
      } else {
        nativeSetValue(el, c.text);
      }
      if (c.enter) pressEnter(el);
      return { ok: true, msg: c.enter ? '入力して Enter を押しました' : '入力しました' };
    }
    if (c.op === 'select') {
      prepare(el);
      if (el.tagName !== 'SELECT') return { ok: false, msg: '選ぶ欄ではありません' };
      var want = String(c.text || '').trim();
      var opt = Array.prototype.find.call(el.options, function (o) { return o.text.trim() === want || o.value === want; })
        || Array.prototype.find.call(el.options, function (o) { return o.text.indexOf(want) >= 0; });
      if (!opt) return { ok: false, msg: '「' + want + '」という項目がありません' };
      nativeSetValue(el, opt.value);
      return { ok: true, msg: '「' + opt.text.trim() + '」を選びました' };
    }
    return { ok: false, msg: '知らない操作です' };
  }

  try {
    return call(nStringify, JSON, [run(cmd)]);
  } catch (e) {
    return call(nStringify, JSON, [{ ok: false, msg: 'ページで失敗しました: ' + String(e && e.message || e).slice(0, 200) }]);
  }
})(__BIWA_CMD__);
