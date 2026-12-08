/*
 * Copyright (C) 2017-2019 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.reader

import android.webkit.WebSettings
import android.webkit.CookieManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.AttrRes
import androidx.fragment.app.Fragment
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import dagger.hilt.android.AndroidEntryPoint
import jp.hazuki.yuzubrowser.core.utility.utils.ui
import jp.hazuki.yuzubrowser.legacy.Constants
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.localsearch.PageHtmlHolder
import jp.hazuki.yuzubrowser.ui.extensions.decodePunyCodeUrlHost
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import okhttp3.OkHttpClient
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import javax.inject.Inject

/**
 * リーダー。Rust で取り出した本文を、読みやすい組み方の WebView で見せる。
 *
 * 前は本文を文字の欄（Html.fromHtml）に流していたので、表・コード・引用が崩れ、写真を全部読み終えるまで何も出なかった。
 * 今は WebView に任せるので、そのままの形で出て、写真は見えたところから読む。
 * 本文は信用しない物として扱う: JavaScript は切り、元のサイトではない仮の場所（biwa-reader.invalid）で開き、
 * CSP で写真・動画と文字の組み方の他は読ませない。リンクを押したらブラウザで開く。
 */
@AndroidEntryPoint
class ReaderFragment : Fragment() {

    @Inject
    internal lateinit var okHttp: OkHttpClient

    private var webView: WebView? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_reader, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val activity = activity ?: return
        val arguments = arguments ?: throw IllegalArgumentException()

        val web = view.findViewById<WebView>(R.id.readerWebView)
        val progress = view.findViewById<View>(R.id.readerProgress)
        webView = web
        setUpWebView(web)

        val url = arguments.getString(ARG_URL)
        if (url.isNullOrBlank()) {
            progress.visibility = View.GONE
            showFailed(web, null)
            return
        }

        activity.title = url.decodePunyCodeUrlHost()

        // 表示中のページの HTML（ブラウザ画面から預かった物）。無ければ通信で取り直す
        val html = PageHtmlHolder.take(arguments.getString(ARG_HTML_TOKEN))
        ui {
            val result = okHttp.loadReaderData(activity.applicationContext, url, arguments.getString(ARG_UA), html)
            if (!isAdded || webView == null) return@ui
            progress.visibility = View.GONE
            when (result) {
                is ReaderResult.Success -> show(web, result.data)
                is ReaderResult.Failure -> showFailed(web, result.message)
            }
        }
    }

    override fun onDestroyView() {
        webView?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            it.destroy()
        }
        webView = null
        super.onDestroyView()
    }

    private fun setUpWebView(web: WebView) {
        web.settings.apply {
            javaScriptEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            builtInZoomControls = true
            displayZoomControls = false
            // 文字の大きさは CSS で決める（端末の文字の大きさの設定は下で掛ける）
            textZoom = 100
            mediaPlaybackRequiresUserGesture = true
            // プライベートモードでは、読んだ記事の写真を通信の保存（キャッシュ）に残さない
            if (AppPrefs.private_mode.get()) cacheMode = WebSettings.LOAD_NO_CACHE
        }
        // 写真はどれも本文の外のサイトの物。Cookie を送らない（追跡されない・ログイン情報を出さない）
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            // 色は自分で決めるので、WebView に暗くさせない
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(web.settings, false)
        }
        web.setBackgroundColor(themeColor(android.R.attr.colorBackground))
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                openInBrowser(request.url)
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (request.url.toString() != FONT_URL) return null
                val stream = openFont() ?: return WebResourceResponse("text/plain", null, 404, "Not Found", null, null)
                return WebResourceResponse("font/ttf", null, stream)
            }
        }
    }

    private fun show(web: WebView, data: ReaderData) {
        val body = buildString {
            append("<h1 class=\"biwa-title\">").append(TextUtils.htmlEncode(data.title)).append("</h1>")
            if (!data.subtitle.isNullOrEmpty()) {
                append("<p class=\"biwa-sub\">").append(TextUtils.htmlEncode(data.subtitle)).append("</p>")
            }
            // 写真は画面に近づいてから読む
            append(data.html.replace("<img ", "<img loading=\"lazy\" "))
        }
        web.loadDataWithBaseURL(BASE_URL, page(body), "text/html", "utf-8", null)
    }

    private fun showFailed(web: WebView, message: String?) {
        val body = "<h1 class=\"biwa-title\">" + TextUtils.htmlEncode(getString(R.string.untitled)) + "</h1><p>" +
            TextUtils.htmlEncode(message ?: getString(R.string.loading_failed)) + "</p>"
        web.loadDataWithBaseURL(BASE_URL, page(body), "text/html", "utf-8", null)
    }

    private fun page(body: String): String {
        val fontScale = resources.configuration.fontScale
        val size = AppPrefs.reader_text_size.get() * fontScale
        val fg = css(themeColor(android.R.attr.textColorPrimary))
        val sub = css(themeColor(android.R.attr.textColorSecondary))
        val bg = css(themeColor(android.R.attr.colorBackground))
        val link = css(themeColor(android.R.attr.colorAccent))
        val dark = isDark(themeColor(android.R.attr.colorBackground))
        val customFont = AppPrefs.reader_text_font.get().isNotEmpty()
        val fontFace = if (customFont) "@font-face{font-family:'biwa-reader';src:url('$FONT_URL')}" else ""
        val family = if (customFont) "'biwa-reader',sans-serif" else "sans-serif"
        return """<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src http: https: data:; media-src http: https:; style-src 'unsafe-inline'; font-src $BASE_URL">
<style>
$fontFace
:root{color-scheme:${if (dark) "dark" else "light"}}
body{margin:0;padding:16px 20px 64px;background:$bg;color:$fg;font-family:$family;font-size:${size}px;line-height:1.75;overflow-wrap:break-word}
body>*{max-width:40em;margin-left:auto;margin-right:auto}
.biwa-title{font-size:1.45em;line-height:1.35;margin-top:.3em;margin-bottom:.3em}
.biwa-sub{color:$sub;font-size:.85em;margin-top:0;margin-bottom:1.6em}
a{color:$link}
img,video,svg,figure{max-width:100%;height:auto}
figure{margin:1.2em auto}
figcaption{color:$sub;font-size:.85em}
pre{overflow-x:auto;padding:.8em;border-radius:6px;background:rgba(127,127,127,.15);font-size:.85em;line-height:1.5}
code{font-family:monospace;font-size:.92em}
blockquote{margin:1em 0;padding-left:1em;border-left:3px solid $sub;color:$sub}
table{border-collapse:collapse;display:block;overflow-x:auto;max-width:100%}
td,th{border:1px solid rgba(127,127,127,.4);padding:.3em .6em}
hr{border:0;border-top:1px solid rgba(127,127,127,.4)}
</style></head><body>$body</body></html>"""
    }

    /** 設定のフォント（端末の中のファイル）を開く。WebView の裏のスレッドから呼ばれる */
    private fun openFont(): InputStream? {
        val path = AppPrefs.reader_text_font.get()
        if (path.isEmpty()) return null
        val context = context?.applicationContext ?: return null
        return try {
            when {
                path.startsWith("content") -> context.contentResolver.openInputStream(Uri.parse(path))
                path.startsWith('/') -> FileInputStream(File(path))
                else -> Uri.parse(path).path?.let { FileInputStream(File(it)) }
            }
        } catch (e: Exception) {
            // 消えたファイル・許可が切れた物は、ふつうの字で出す
            null
        }
    }

    private fun openInBrowser(uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return
        val activity = activity ?: return
        startActivity(Intent().apply {
            setClassName(activity, Constants.activity.MAIN_BROWSER)
            action = Constants.intent.ACTION_OPEN_DEFAULT
            data = uri
        })
    }

    private fun themeColor(@AttrRes attr: Int): Int {
        val value = TypedValue()
        val theme = requireContext().theme
        if (!theme.resolveAttribute(attr, value, true)) return 0
        return if (value.resourceId != 0) {
            try {
                requireContext().getColorStateList(value.resourceId).defaultColor
            } catch (e: Exception) {
                value.data
            }
        } else {
            value.data
        }
    }

    private fun css(color: Int): String =
        "rgba(${(color shr 16) and 0xff},${(color shr 8) and 0xff},${color and 0xff},${((color ushr 24) and 0xff) / 255f})"

    private fun isDark(color: Int): Boolean {
        val r = (color shr 16) and 0xff
        val g = (color shr 8) and 0xff
        val b = color and 0xff
        return (r * 299 + g * 587 + b * 114) / 1000 < 128
    }

    companion object {
        private const val ARG_URL = "url"
        private const val ARG_UA = "ua"
        private const val ARG_HTML_TOKEN = "html_token"

        /** 本文を開く仮の場所（どのサイトの持ち主にもならない） */
        private const val BASE_URL = "https://biwa-reader.invalid/"
        private const val FONT_URL = BASE_URL + "font"

        operator fun invoke(url: String?, userAgent: String?, htmlToken: String? = null): ReaderFragment {
            return ReaderFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_URL, url)
                    putString(ARG_UA, userAgent)
                    putString(ARG_HTML_TOKEN, htmlToken)
                }
            }
        }
    }
}
