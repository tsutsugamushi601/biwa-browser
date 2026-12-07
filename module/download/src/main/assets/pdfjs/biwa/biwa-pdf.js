// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0
//
// Biwa の PDF ビューアの設定。viewer.html から PDF.js より先に読み、
// PDF.js が動き出す直前（webviewerloaded）に設定を決める。
"use strict";

document.addEventListener(
  "webviewerloaded",
  () => {
    const options = window.PDFViewerApplicationOptions;
    if (!options) {
      return;
    }
    const params = new URLSearchParams(location.search);

    // 設定を localStorage から読み戻さない（下の設定が上書きされないように）
    options.set("disablePreferences", true);
    // PDF の中のプログラムは動かさない
    options.set("enableScripting", false);
    // 書き込み（注釈・署名）は出さない。印刷・保存・ファイルを開くは Biwa のメニューで扱う
    options.set("annotationEditorMode", -1);
    options.set("enableSignatureEditor", false);
    options.set("enableComment", false);
    options.set("supportsPrinting", false);
    options.set("supportsDownloading", false);
    // 外へ通信しうる機能は切る（画像の説明文を作る AI のモデルの取り寄せなど）
    options.set("enableAltTextModelDownload", false);
    options.set("enableGuessAltText", false);
    // ページの位置を URL の # やブラウザの履歴に積まない（戻るで画面が閉じるように）
    options.set("disableHistory", true);
    options.set("defaultUrl", "");
    // PDF の中のリンクは同じ画面で開こうとさせ、Biwa 側（shouldOverrideUrlLoading）で受ける
    options.set("externalLinkTarget", 0);
    // 最初は横の一覧を閉じておく（小さい画面を広く使う）
    options.set("sidebarViewOnLoad", 0);

    // ネットの PDF なら、PDF の中の相対リンクを元の場所から解く
    const base = params.get("base");
    if (base && /^https?:\/\//i.test(base)) {
      options.set("docBaseUrl", base);
    }
  },
  { once: true }
);
