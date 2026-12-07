/*
 * Copyright (C) 2026 Biwa Browser contributors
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

package jp.hazuki.yuzubrowser.download.pdf

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Menu
import android.view.MenuItem
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.content.IntentCompat
import dagger.hilt.android.AndroidEntryPoint
import jp.hazuki.asyncpermissions.AsyncPermissions
import jp.hazuki.asyncpermissions.PermissionResult
import jp.hazuki.yuzubrowser.core.utility.utils.ui
import jp.hazuki.yuzubrowser.download.R
import jp.hazuki.yuzubrowser.download.createFileOpenIntent
import jp.hazuki.yuzubrowser.download.ui.fragment.DownloadDialog
import jp.hazuki.yuzubrowser.ui.app.ThemeActivity
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import jp.hazuki.yuzubrowser.ui.utils.checkStoragePermission
import jp.hazuki.yuzubrowser.ui.utils.openRequestPermissionSettings
import okhttp3.OkHttpClient
import javax.inject.Inject

/**
 * アプリの中の PDF ビューア。中身は PDF.js（アプリに同梱）。
 *
 * この画面自体は外に出していない（exported=false）。ほかのアプリからは別名
 * [EXTERNAL_ALIAS] を通して開かれ、その時は Intent の data だけを使う（extras は読まない）。
 */
@AndroidEntryPoint
class PdfViewerActivity : ThemeActivity() {

    @Inject
    lateinit var okHttpClient: OkHttpClient

    private lateinit var source: PdfSource
    private var webView: WebView? = null
    private var requestHandler: PdfRequestHandler? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val src = readSource(intent)
        if (src == null) {
            Toast.makeText(applicationContext, R.string.pdf_cannot_open, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        source = src
        title = src.name
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        if (!PdfViewer.isWebViewSupported()) {
            Toast.makeText(applicationContext, R.string.pdf_webview_too_old, Toast.LENGTH_LONG).show()
            openInOtherApp()
            finish()
            return
        }

        val web = try {
            WebView(this)
        } catch (e: RuntimeException) {
            // WebView の更新中などで作れない時
            Toast.makeText(applicationContext, R.string.pdf_cannot_open, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        webView = web
        setContentView(web)
        // 前回アプリが強制終了されて onDestroy が来なかった時の残りも、開く前に消しておく
        clearStorageIfPrivate()
        val handler = PdfRequestHandler(this, okHttpClient, src)
        requestHandler = handler
        setUpWebView(web, handler)
        web.loadUrl(viewerUrl(src))
    }

    private fun clearStorageIfPrivate() {
        if (AppPrefs.private_mode.get()) {
            // シークレットモードでは、PDF.js が覚えた読みかけの位置も残さない
            WebStorage.getInstance().deleteOrigin("https://${PdfRequestHandler.HOST}")
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setUpWebView(web: WebView, handler: PdfRequestHandler) {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                handler.handle(request)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (uri.scheme == "https" && uri.host == PdfRequestHandler.HOST) {
                    // ビューアの画面そのもの（読み直し）だけ通す。PDF の中のリンクで内部の場所へは行かせない
                    return uri.path != VIEWER_PATH
                }
                if (request.isForMainFrame) openLink(uri)
                return true
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // ビューアの描く役が落ちても、アプリごと落とさない
                if (webView === view) {
                    webView = null
                    (view.parent as? android.view.ViewGroup)?.removeView(view)
                    view.destroy()
                    Toast.makeText(applicationContext, R.string.pdf_cannot_open, Toast.LENGTH_SHORT).show()
                    finish()
                }
                return true
            }
        }
    }

    /** PDF の中のリンク。ウェブは Biwa の新しいタブ、メール・電話は対応するアプリで開く。 */
    private fun openLink(uri: Uri) {
        val intent = when (uri.scheme?.lowercase()) {
            "http", "https" -> Intent(Intent.ACTION_VIEW, uri)
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .setPackage(packageName)
            "mailto", "tel" -> Intent(Intent.ACTION_VIEW, uri)
            else -> return
        }
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(applicationContext, R.string.app_notfound, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.pdf_viewer, menu)
        menu.findItem(R.id.pdf_save)?.isVisible = ::source.isInitialized && source is PdfSource.Remote
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> finish()
            R.id.pdf_save -> save()
            R.id.pdf_open_other_app -> openInOtherApp()
            R.id.pdf_share -> share()
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    private fun save() {
        val src = source as? PdfSource.Remote ?: return
        ui {
            if (!checkStoragePermission() && !requestStoragePermission(AsyncPermissions(this@PdfViewerActivity))) {
                return@ui
            }
            DownloadDialog(src.url, src.userAgent, src.contentDisposition, src.mimeType, src.contentLength, src.referrer)
                .show(supportFragmentManager, "download")
        }
    }

    private suspend fun requestStoragePermission(permissions: AsyncPermissions): Boolean {
        return handlePermission(permissions.request(android.Manifest.permission.WRITE_EXTERNAL_STORAGE))
    }

    private suspend fun handlePermission(result: PermissionResult): Boolean = when (result) {
        is PermissionResult.Granted -> true
        is PermissionResult.ShouldShowRationale -> handlePermission(result.proceed())
        is PermissionResult.NeverAskAgain -> {
            openRequestPermissionSettings(getString(R.string.request_permission_storage_setting))
            false
        }
        else -> false
    }

    private fun openInOtherApp() {
        val intent = when (val src = source) {
            is PdfSource.Remote -> Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(src.url), PDF_MIME)
            is PdfSource.Local -> if (src.downloaded) {
                createFileOpenIntent(this, src.uri, PDF_MIME, src.name)
            } else {
                Intent(Intent.ACTION_VIEW).setDataAndType(src.uri, PDF_MIME)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        startChooser(intent, getString(R.string.open_other_app))
    }

    private fun share() {
        val intent = when (val src = source) {
            is PdfSource.Remote -> Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, src.url)
            is PdfSource.Local -> {
                val uri = if (src.downloaded) createFileOpenIntent(this, src.uri, PDF_MIME, src.name).data else src.uri
                uri ?: return
                Intent(Intent.ACTION_SEND)
                    .setType(PDF_MIME)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .also { it.clipData = ClipData.newRawUri(src.name, uri) }
            }
        }
        startChooser(intent, getString(R.string.share))
    }

    /** 選ぶ画面を出す。この PDF ビューア自身は候補から外す。 */
    private fun startChooser(intent: Intent, title: String) {
        intent.flags = intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()
        val chooser = Intent.createChooser(intent, title).apply {
            putExtra(
                Intent.EXTRA_EXCLUDE_COMPONENTS,
                arrayOf(
                    ComponentName(this@PdfViewerActivity, PdfViewerActivity::class.java),
                    ComponentName(packageName, EXTERNAL_ALIAS),
                ),
            )
            if (intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0) {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        try {
            startActivity(chooser)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(applicationContext, R.string.app_notfound, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onStart() {
        super.onStart()
        PdfViewer.onViewerStarted()
        // 下のブラウザが裏に回る時に pauseTimers()（アプリの中の全 WebView に効く）を呼んでいると、
        // このビューアも PDF.js の読み込みの途中で止まる。前に出たら必ず動かし直す
        webView?.resumeTimers()
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
    }

    override fun onPause() {
        // pauseTimers は全部の WebView に効くので使わない
        webView?.onPause()
        super.onPause()
    }

    override fun onStop() {
        PdfViewer.onViewerStopped()
        super.onStop()
    }

    override fun onDestroy() {
        webView?.let {
            (it.parent as? android.view.ViewGroup)?.removeView(it)
            it.destroy()
        }
        webView = null
        // 読み込み途中のネットの PDF の通信を止める
        requestHandler?.close()
        requestHandler = null
        clearStorageIfPrivate()
        super.onDestroy()
    }

    /** Intent から開く物を決める。ほかのアプリからの時は data だけを見る。 */
    private fun readSource(intent: Intent?): PdfSource? {
        intent ?: return null
        val external = intent.component?.className != PdfViewerActivity::class.java.name
        if (!external) {
            return IntentCompat.getParcelableExtra(intent, EXTRA_SOURCE, PdfSource::class.java)
        }
        if (intent.action != Intent.ACTION_VIEW) return null
        val uri = intent.data ?: return null
        // content:// だけ受ける。file:// は他のアプリへ渡し直すと落ちる（FileUriExposedException）うえ、
        // 今のアプリは送ってこない
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        // アプリ自身の受け渡し口（ダウンロード済みのファイルなど）を、外から指させない。
        // 「0@…」のような利用者番号付きの書き方でもすり抜けないよう、持ち主のアプリで確かめる
        if (uri.userInfo != null) return null
        val authority = uri.host ?: return null
        if (isOwnProvider(authority)) return null
        return PdfSource.Local(uri = uri, name = queryName(uri), mimeType = PDF_MIME, downloaded = false)
    }

    private fun isOwnProvider(authority: String): Boolean {
        if (authority.startsWith(packageName)) return true
        val owner = try {
            packageManager.resolveContentProvider(authority, 0)?.packageName
        } catch (e: RuntimeException) {
            null
        }
        return owner == packageName
    }

    private fun queryName(uri: Uri): String {
        if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            try {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        c.getString(0)?.takeIf { it.isNotBlank() }?.let { return it }
                    }
                }
            } catch (e: RuntimeException) {
                // 名前が取れなくても開ける
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "document.pdf"
    }

    private fun viewerUrl(src: PdfSource): String {
        val builder = Uri.Builder()
            .scheme("https")
            .authority(PdfRequestHandler.HOST)
            .path(VIEWER_PATH)
            .appendQueryParameter("file", PdfRequestHandler.DOCUMENT_PATH)
        if (src is PdfSource.Remote) builder.appendQueryParameter("base", src.url)
        return builder.build().toString()
    }

    companion object {
        private const val EXTRA_SOURCE = "jp.hazuki.yuzubrowser.download.pdf.SOURCE"
        private const val PDF_MIME = "application/pdf"
        private const val VIEWER_PATH = "/pdfjs/web/viewer.html"

        /** ほかのアプリから PDF を受け取る別名（AndroidManifest.xml の activity-alias）。 */
        const val EXTERNAL_ALIAS = "jp.hazuki.yuzubrowser.download.pdf.PdfViewerExternal"

        internal fun intent(context: Context, source: PdfSource): Intent =
            Intent(context, PdfViewerActivity::class.java).putExtra(EXTRA_SOURCE, source).apply {
                if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}
