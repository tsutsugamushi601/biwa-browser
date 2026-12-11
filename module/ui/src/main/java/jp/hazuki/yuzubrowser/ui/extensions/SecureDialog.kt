// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

package jp.hazuki.yuzubrowser.ui.extensions

import android.app.Dialog
import android.view.View

/**
 * 大事な確認（証明書の「続行」・権限・外部アプリ・ダウンロードなど）で、ほかのアプリが上に重ねた画面越しのタップを受け付けない
 * （タップジャッキング対策）。表示したあと（show の後）に呼ぶ。中の全部のボタンに効く。
 */
fun <T : Dialog> T.blockObscuredTouches(): T {
    window?.decorView?.filterTouchesWhenObscured = true
    return this
}

/** 画面の一部（ボタンや欄）に同じ守りを付ける。 */
fun View.blockObscuredTouches() {
    filterTouchesWhenObscured = true
}

/**
 * クリップボードに入れる内容に「機密」の印を付ける（Android 13 以降、コピーしたときの画面の見本に中身を出さない）。
 * AI の答え・設定の書き出しなど、人に見られたくない物に使う。
 */
fun android.content.ClipData.asSensitive(): android.content.ClipData {
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        description.extras = android.os.PersistableBundle().apply {
            putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    return this
}
