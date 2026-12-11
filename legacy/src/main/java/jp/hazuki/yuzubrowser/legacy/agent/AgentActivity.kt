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

package jp.hazuki.yuzubrowser.legacy.agent

import jp.hazuki.yuzubrowser.ui.extensions.asSensitive
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.ai.loadSecrets
import jp.hazuki.yuzubrowser.legacy.ai.markdownToSpanned
import jp.hazuki.yuzubrowser.legacy.ai.toProblem
import jp.hazuki.yuzubrowser.ui.app.ThemeActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.biwa.core.BiwaCore
import org.biwa.core.ffi.AgentActionRisk
import org.biwa.core.ffi.AgentStepResult
import org.biwa.core.ffi.AiApprovalDecision
import org.biwa.core.ffi.AiApprovalRequest
import org.biwa.core.CoreException
import org.biwa.core.ffi.StreamEventSink
import org.biwa.core.UserFriendlyErrorCode
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * Web エージェント（試験）。今のタブのページから始め、目的に向けて AI が1手ずつ操作する。
 *
 * - WebView は別のプロファイル（[PROFILE]）に隔離する。利用者のタブのログイン・Cookie は使わず、
 *   始めと終わりに中身を消す。プロファイルに対応しない WebView では動かさない。
 * - ページを読む・操作するのは assets/agent/agent.js。WebMCP の受け口は webmcp_shim.js（ページより先に入れる）。
 * - 次の1手と安全ゲートは Rust（`agentStep`）。危ない操作の確認は Rust から届き、ここでダイアログを出す。
 * - ページの alert/confirm/prompt は出さない（エージェントの確認画面のふりをさせないため）。
 */
class AgentActivity : ThemeActivity() {

    private val core get() = BiwaCore.get(this)
    private val main = Handler(Looper.getMainLooper())

    private lateinit var web: WebView
    private lateinit var goalInput: EditText
    private lateinit var startButton: Button
    private lateinit var statusView: TextView
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var agentJs: String

    private var startUrl = ""
    private var isolated = false
    /** WebMCP の受け口（webmcp_shim.js）をページより先に入れられたか。入れられないときはページの機能を使わない */
    private var webMcp = false
    private var job: Job? = null
    @Volatile private var taskId: String? = null
    private var approvalDialog: AlertDialog? = null
    private var answerDialog: AlertDialog? = null

    @Volatile private var loading = false
    @Volatile private var lastChange = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        setTitle(R.string.agent_title)
        startUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (!isWeb(startUrl)) {
            Toast.makeText(this, R.string.agent_only_web, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        agentJs = assets.open("agent/agent.js").bufferedReader().use { it.readText() }
        buildUi()
        isolated = setupWebView()
        if (isolated) {
            // 前の回の cookie が消え切ってから開く
            clearProfile(ProfileStore.getInstance().getOrCreateProfile(PROFILE)) {
                if (!isFinishing && !isDestroyed) web.loadUrl(startUrl)
            }
        } else {
            statusView.setText(R.string.agent_no_profile)
            startButton.isEnabled = false
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), 0)
        }
        goalInput = EditText(this).apply {
            setHint(R.string.agent_goal_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 4
        }
        startButton = Button(this).apply {
            setText(R.string.agent_start)
            setOnClickListener { if (job == null) startAgent() else stopAgent() }
        }
        row.addView(goalInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(startButton)
        statusView = TextView(this).apply {
            setPadding(dp(12), dp(2), dp(12), dp(4))
            textSize = 12f
            setText(R.string.agent_isolated_note)
        }
        web = WebView(this)
        logView = TextView(this).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            textSize = 13f
            setTextIsSelectable(true)
        }
        logScroll = ScrollView(this).apply { addView(logView) }
        root.addView(row)
        root.addView(statusView)
        root.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 2f))
        root.addView(logScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, 0, b.right, maxOf(b.bottom, ime.bottom))
            insets
        }
        setContentView(root)
    }

    /** 隔離したプロファイルの WebView にする。できなければ false（エージェントは動かさない）。 */
    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(): Boolean {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return false
        try {
            // setProfile は、この WebView で他の何かを呼ぶ前に済ませる決まり
            ProfileStore.getInstance().getOrCreateProfile(PROFILE)
            WebViewCompat.setProfile(web, PROFILE)
        } catch (e: RuntimeException) {
            Log.e(TAG, "agent profile", e)
            return false
        }
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
            // 前の回のキャッシュ（ETag など）で見分けられないよう、キャッシュを読まない
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            val shim = assets.open("agent/webmcp_shim.js").bufferedReader().use { it.readText() }
            WebViewCompat.addDocumentStartJavaScript(web, shim, setOf("*"))
            webMcp = true
        }
        web.setDownloadListener { _, _, _, _, _ -> log(getString(R.string.agent_download_blocked)) }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (isWeb(url)) return false
                // intent: や market: でほかのアプリを開かせない
                log(getString(R.string.agent_blocked_link, url.take(80)))
                return true
            }

            // 画像・スクリプトなどの部品も、http・https（と data・blob）以外は読ませない
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val scheme = request.url.scheme?.lowercase()
                if (scheme in ALLOWED_SUBRESOURCE_SCHEMES) return null
                return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                loading = true
                lastChange = SystemClock.uptimeMillis()
            }

            override fun onPageFinished(view: WebView, url: String?) {
                loading = false
                lastChange = SystemClock.uptimeMillis()
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                log(getString(R.string.agent_renderer_gone))
                stopAgent()
                finish()
                return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()

            override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback) =
                callback.invoke(origin, false, false)

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<android.net.Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean {
                // ファイルは渡さない（選ぶ画面も出さない）
                filePathCallback?.onReceiveValue(null)
                return true
            }

            override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult): Boolean {
                log(getString(R.string.agent_page_dialog, message.orEmpty().take(80)))
                result.confirm()
                return true
            }

            override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult): Boolean {
                log(getString(R.string.agent_page_dialog, message.orEmpty().take(80)))
                result.cancel()
                return true
            }

            override fun onJsPrompt(
                view: WebView?,
                url: String?,
                message: String?,
                defaultValue: String?,
                result: JsPromptResult,
            ): Boolean {
                log(getString(R.string.agent_page_dialog, message.orEmpty().take(80)))
                result.cancel()
                return true
            }

            override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: JsResult): Boolean {
                result.confirm()
                return true
            }
        }
        return true
    }

    /** 隔離プロファイルの cookie と保存データを消す。cookie は消し終わってから [then] を呼ぶ。 */
    private fun clearProfile(profile: androidx.webkit.Profile, then: (() -> Unit)? = null) {
        profile.webStorage.deleteAllData()
        profile.cookieManager.removeAllCookies { then?.invoke() }
    }

    // ---- 動かす ----

    private fun startAgent() {
        val goal = goalInput.text.toString().trim()
        if (goal.isEmpty()) {
            Toast.makeText(this, R.string.agent_need_goal, Toast.LENGTH_SHORT).show()
            return
        }
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(goalInput.windowToken, 0)
        logView.text = ""
        startButton.setText(R.string.agent_stop)
        goalInput.isEnabled = false
        job = lifecycleScope.launch { runAgent(goal) }
    }

    private fun stopAgent() {
        taskId?.let { runCatching { core.cancelTask(it) } }
        taskId = null
        job?.cancel()
        job = null
        approvalDialog?.dismiss()
        approvalDialog = null
        if (::startButton.isInitialized) {
            startButton.setText(R.string.agent_start)
            goalInput.isEnabled = true
        }
    }

    private suspend fun runAgent(goal: String) {
        val core = core
        val here = web.url?.takeIf { isWeb(it) } ?: startUrl
        val info = try {
            core.agentStart(goal, here)
        } catch (e: CoreException) {
            e.toProblem()?.let { log("⚠ ${it.message}") }
            runDone()
            return
        }
        pinnedLine = getString(R.string.agent_pinned, info.origin)
        sampleNote = if (info.sample) getString(R.string.agent_sample_note) else null
        renderStatus(null)
        try {
            val secrets = loadSecrets(this, info.secretRefs)
            val scope = kotlin.coroutines.coroutineContext
            while (scope.isActive) {
                awaitSettled()
                val snapshot = command(JSONObject().put("op", "snapshot"))
                if (snapshot == null) {
                    log(getString(R.string.agent_unreadable_page))
                    break
                }
                val id = "agent-${System.nanoTime()}"
                taskId = id
                val step = core.agentStep(id, info.sessionId, snapshot, secrets, Sink(id))
                taskId = null
                showStep(step)
                when (step.status) {
                    "execute" -> {
                        val (ok, msg) = execute(step)
                        log("   → $msg")
                        core.agentReport(info.sessionId, ok, msg)
                    }
                    "blocked" -> Unit
                    "finished" -> {
                        showAnswer(step.message)
                        break
                    }
                    else -> break
                }
            }
        } catch (e: CoreException) {
            e.toProblem()?.let { log("⚠ ${it.message}") }
        } finally {
            runCatching { core.agentEnd(info.sessionId) }
            runDone()
        }
    }

    private var pinnedLine = ""
    private var sampleNote: String? = null

    private fun renderStatus(step: String?) {
        statusView.text = buildString {
            append(pinnedLine)
            if (step != null) append("  ").append(step)
            sampleNote?.let { append('\n').append(it) }
        }
    }

    private fun runDone() {
        taskId = null
        job = null
        startButton.setText(R.string.agent_start)
        goalInput.isEnabled = true
    }

    private fun showStep(s: AgentStepResult) {
        if (s.stepIndex > 0u) renderStatus(getString(R.string.agent_step_status, s.stepIndex.toInt(), s.maxSteps.toInt()))
        when (s.status) {
            "execute" -> log("${s.stepIndex}. " + if (s.approvedRisk != null) getString(R.string.agent_step_confirmed, s.description) else s.description)
            "blocked" -> log("${s.stepIndex}. ⛔ ${s.description.ifEmpty { "—" }}: ${s.message}")
            "finished" -> log("✔ ${s.message.lines().first().take(80)}")
            else -> log("■ ${s.message}")
        }
    }

    /** 操作を実行する。(成功したか, 結果の文) */
    private suspend fun execute(s: AgentStepResult): Pair<Boolean, String> {
        lastChange = SystemClock.uptimeMillis()
        val id = s.elementId?.toInt()
        return when (s.kind) {
            "click" -> js(JSONObject().put("op", "click").put("id", id))
            "type" -> js(JSONObject().put("op", "type").put("id", id).put("text", s.text.orEmpty()).put("enter", s.enter))
            "select" -> js(JSONObject().put("op", "select").put("id", id).put("text", s.text.orEmpty()))
            "scroll" -> js(JSONObject().put("op", "scroll").put("down", s.scrollDown))
            "navigate" -> {
                val url = s.url.orEmpty()
                // Rust でも確かめているが、ここでも Web 以外は開かない
                if (!isWeb(url)) return false to getString(R.string.agent_only_web)
                web.loadUrl(url)
                true to getString(R.string.agent_res_opened)
            }
            "back" -> if (web.canGoBack()) {
                web.goBack()
                true to getString(R.string.agent_res_went_back)
            } else {
                false to getString(R.string.agent_res_no_back)
            }
            "call_tool" -> callTool(s.toolName.orEmpty(), s.toolArgsJson ?: "{}")
            else -> false to getString(R.string.agent_res_unknown_op)
        }
    }

    private suspend fun callTool(name: String, argsJson: String): Pair<Boolean, String> {
        val args = try {
            JSONObject(argsJson)
        } catch (e: JSONException) {
            return false to getString(R.string.agent_res_bad_args)
        }
        val started = command(JSONObject().put("op", "tool").put("name", name).put("args", args))?.let(::parse)
            ?: return false to getString(R.string.agent_unreadable_page)
        val token = started.optString("token")
        if (token.isEmpty()) return started.optBoolean("ok") to resultText(started)
        // ページの機能は Promise で返るので、終わるまで少しずつ見に行く
        repeat(TOOL_POLLS) {
            delay(300)
            val r = command(JSONObject().put("op", "tool_result").put("token", token))?.let(::parse)
            if (r != null && !r.optBoolean("pending")) return r.optBoolean("ok") to resultText(r).ifEmpty { getString(R.string.agent_res_done) }
        }
        return false to getString(R.string.agent_res_tool_no_reply)
    }

    private suspend fun js(cmd: JSONObject): Pair<Boolean, String> {
        val r = command(cmd)?.let(::parse) ?: return false to getString(R.string.agent_unreadable_page)
        return r.optBoolean("ok") to resultText(r)
    }

    /**
     * agent.js・webmcp_shim.js の返事を、端末の言語の文にする。
     * 返事は決まった記号（code）と差し込む値（arg）。ページの機能が返した文（msg）はそのまま使う。
     */
    private fun resultText(r: JSONObject): String {
        val arg = r.optString("arg")
        return when (r.optString("code")) {
            "scrolled" -> getString(R.string.agent_res_scrolled)
            "form_sent" -> getString(R.string.agent_res_form_sent, arg)
            "no_tools" -> getString(R.string.agent_res_no_tools)
            "tool_missing" -> getString(R.string.agent_res_tool_missing, arg)
            "element_missing" -> getString(R.string.agent_res_element_missing, arg)
            "clicked" -> getString(R.string.agent_res_clicked)
            "typed" -> getString(R.string.agent_res_typed)
            "typed_enter" -> getString(R.string.agent_res_typed_enter)
            "not_select" -> getString(R.string.agent_res_not_select)
            "option_missing" -> getString(R.string.agent_res_option_missing, arg)
            "selected" -> getString(R.string.agent_res_selected, arg)
            "unknown_op" -> getString(R.string.agent_res_unknown_op)
            "page_error" -> getString(R.string.agent_res_page_error, arg)
            else -> r.optString("msg")
        }
    }

    private fun parse(json: String): JSONObject? = try {
        JSONObject(json)
    } catch (e: JSONException) {
        null
    }

    /** agent.js に命令を渡して、返ってきた JSON の文字列を受け取る。 */
    private suspend fun command(cmd: JSONObject): String? = suspendCancellableCoroutine { cont ->
        try {
            cmd.put("webmcp", webMcp)
            web.evaluateJavascript(agentJs.replace("__BIWA_CMD__", cmd.toString())) { r ->
                if (!cont.isActive) return@evaluateJavascript
                val s = try {
                    JSONTokener(r ?: "null").nextValue() as? String
                } catch (e: JSONException) {
                    null
                }
                cont.resume(s?.takeIf { it.length <= MAX_RESULT_CHARS })
            }
        } catch (e: RuntimeException) {
            if (cont.isActive) cont.resume(null)
        }
    }

    /** 操作のあと、ページの読み込みと動きが落ち着くまで待つ。 */
    private suspend fun awaitSettled() {
        delay(SETTLE_MS)
        val until = SystemClock.uptimeMillis() + LOAD_TIMEOUT_MS
        while (loading && SystemClock.uptimeMillis() < until) delay(200)
        val sinceChange = SystemClock.uptimeMillis() - lastChange
        if (sinceChange < SETTLE_MS) delay(SETTLE_MS - sinceChange)
    }

    private fun log(line: String) {
        main.post {
            if (isFinishing || isDestroyed) return@post
            logView.append(if (logView.text.isEmpty()) line else "\n$line")
            logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun showAnswer(answer: String) {
        if (isFinishing || isDestroyed) return
        val pad = dp(20)
        val text = TextView(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            setTextIsSelectable(true)
            // 画像・リンクは開かない・読み込まない表示（Rust でも画像は文字に置き換え済み）
            setText(markdownToSpanned(answer, this@AgentActivity))
        }
        answerDialog = AlertDialog.Builder(this)
            .setTitle(R.string.agent_answer_title)
            .setView(ScrollView(this).apply { addView(text) })
            .setPositiveButton(R.string.agent_close, null)
            .setNeutralButton(R.string.agent_copy) { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("agent", answer).asSensitive())
                Toast.makeText(this, R.string.agent_copied, Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    // ---- Rust からの知らせ（Rust のスレッドから来る）----

    private inner class Sink(private val id: String) : StreamEventSink {
        override fun onToken(taskId: String, delta: String) = Unit

        override fun onToolCall(taskId: String, toolName: String, risk: AgentActionRisk) {
            if (risk is AgentActionRisk.RequiresHumanApproval) log("   … ${getString(R.string.agent_waiting_approval)}")
        }

        override fun onComplete(taskId: String, finalText: String) = Unit

        override fun onStatus(taskId: String, text: String) = Unit

        override fun onApprovalRequest(taskId: String, request: AiApprovalRequest) {
            main.post { showApproval(id, request) }
        }

        override fun onError(taskId: String, code: UserFriendlyErrorCode, message: String, suggestedAction: String) = Unit
    }

    /** 危ない操作の確認（今回だけ許可 / 止める）。「次から聞かない」は出さない。 */
    private fun showApproval(id: String, req: AiApprovalRequest) {
        val core = core
        if (isFinishing || isDestroyed || taskId != id) {
            core.resolveApproval(req.requestId, AiApprovalDecision.CANCEL)
            return
        }
        var answered = false
        fun answer(d: AiApprovalDecision) {
            if (answered) return
            answered = true
            approvalDialog = null
            core.resolveApproval(req.requestId, d)
        }
        val pad = dp(20)
        val danger = req.risk == "destructive"
        val text = TextView(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            setTextIsSelectable(true)
            text = buildString {
                append(req.message)
                append("\n\n")
                append(getString(R.string.agent_target, req.target))
                if (req.details.isNotBlank()) append("\n\n").append(req.details)
            }
        }
        approvalDialog = try {
            AlertDialog.Builder(this)
                .setTitle((if (danger) "⚠ " else "") + getString(R.string.agent_approval_title))
                .setView(ScrollView(this).apply { addView(text) })
                .setPositiveButton(R.string.agent_allow_once) { _, _ -> answer(AiApprovalDecision.ALLOW_ONCE) }
                .setNegativeButton(R.string.agent_deny) { _, _ -> answer(AiApprovalDecision.CANCEL) }
                .setOnDismissListener { answer(AiApprovalDecision.CANCEL) }
                .show()
                .also { d ->
                    if (danger) d.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.rgb(0xC6, 0x28, 0x28))
                }
        } catch (e: RuntimeException) {
            Log.w(TAG, "approval dialog", e)
            answer(AiApprovalDecision.CANCEL)
            null
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onDestroy() {
        stopAgent()
        answerDialog?.dismiss()
        if (::web.isInitialized) {
            web.stopLoading()
            web.destroy()
            if (isolated) {
                // 次の人・次の回に何も残さない
                runCatching { clearProfile(ProfileStore.getInstance().getOrCreateProfile(PROFILE)) }
            }
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "BiwaAgent"
        const val EXTRA_URL = "url"
        /** エージェント専用の WebView プロファイル（利用者のタブとは Cookie・保存領域が別）。 */
        const val PROFILE = "biwa-agent"
        /** ページの部品として読んでよい URL の種類（file・content・intent などは読ませない）。 */
        private val ALLOWED_SUBRESOURCE_SCHEMES = setOf("http", "https", "data", "blob", "about")
        private const val SETTLE_MS = 700L
        private const val LOAD_TIMEOUT_MS = 15_000L
        private const val TOOL_POLLS = 60
        private const val MAX_RESULT_CHARS = 4_000_000

        fun isWeb(url: String?) = url != null && (url.startsWith("https://") || url.startsWith("http://"))

        @JvmStatic
        fun intent(context: Context, url: String) = Intent(context, AgentActivity::class.java).putExtra(EXTRA_URL, url)
    }
}
