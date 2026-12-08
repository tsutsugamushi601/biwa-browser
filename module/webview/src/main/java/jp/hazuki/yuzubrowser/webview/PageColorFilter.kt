/*
 * Copyright (C) 2026 Biwa Browser
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package jp.hazuki.yuzubrowser.webview

import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import jp.hazuki.yuzubrowser.webview.WebViewRenderingManager.Companion.RENDERING_INVERT
import jp.hazuki.yuzubrowser.webview.WebViewRenderingManager.Companion.RENDERING_INVERT_GRAY

/**
 * 色の反転を、ページの CSS で行う。
 *
 * 前は WebView の画面ごと色を反転していたので、写真や動画まで反転し、色合いも逆（赤が水色）になっていた。
 * 今はページ全体を反転したうえで色合いを戻し（hue-rotate）、写真・動画・埋め込みはもう一度反転して元の色で見せる。
 * 文書の始めに入れるので、読み込み中に白く光ったり、写真が一瞬反転して見えたりしない。
 * 一番上のフレームだけに入れる（埋め込みの中は、外側でもう一度反転して元の色に戻っている）。
 */
object PageColorFilter {

    private const val STYLE_ID = "biwa-color-filter"

    private const val MEDIA = "img,video,picture,canvas,iframe,embed,object,svg image"

    private const val INVERT_CSS =
        "html{filter:invert(1) hue-rotate(180deg)!important;background-color:#fff}" +
            "$MEDIA{filter:invert(1) hue-rotate(180deg)!important}" +
            "picture img,picture video{filter:none!important}"

    private const val INVERT_GRAY_CSS =
        "html{filter:invert(1) grayscale(1)!important;background-color:#fff}" +
            "$MEDIA{filter:invert(1)!important}" +
            "picture img,picture video{filter:none!important}"

    private fun cssFor(mode: Int): String? = when (mode) {
        RENDERING_INVERT -> INVERT_CSS
        RENDERING_INVERT_GRAY -> INVERT_GRAY_CSS
        else -> null
    }

    /**
     * 表示の色モードが変わったとき。次に開く文書と、今の文書の両方に効かせる。
     * 前に入れたスクリプトの持ち札 [installed] を渡し、新しい持ち札を返す（WebView が自分で持つ）。
     */
    fun onModeChanged(webView: WebView, oldMode: Int, newMode: Int, installed: ScriptHandler?): ScriptHandler? {
        val css = cssFor(newMode)
        if (css == cssFor(oldMode)) return installed
        installed?.remove()
        val handler = if (css != null && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(webView, script(css), setOf("*"))
        } else {
            null
        }
        webView.evaluateJavascript(script(css), null)
        return handler
    }

    /**
     * 読み込みが終わったとき。文書の始めに入れる機能がない古い WebView のための保険
     * （入っていれば何もしない）。
     */
    fun reapply(webView: WebView, mode: Int) {
        val css = cssFor(mode) ?: return
        webView.evaluateJavascript(script(css), null)
    }

    /** css が null なら外す。何度流しても同じ結果になる */
    private fun script(css: String?): String {
        val cssLiteral = if (css == null) "null" else "'" + css.replace("\\", "\\\\").replace("'", "\\'") + "'"
        return "(function(){if(window.top!==window)return;var id='$STYLE_ID',css=$cssLiteral;" +
            "function run(){var s=document.getElementById(id);" +
            "if(css===null){if(s)s.remove();return;}" +
            "if(!s){s=document.createElement('style');s.id=id;(document.head||document.documentElement).appendChild(s);}" +
            "if(s.textContent!==css)s.textContent=css;}" +
            "if(document.documentElement){run();return;}" +
            // まだ html の要素が無ければ、できた瞬間に入れる（読み込み中に白く光らないように）
            "var o=new MutationObserver(function(){if(document.documentElement){o.disconnect();run();}});" +
            "o.observe(document,{childList:true});})();"
    }
}
