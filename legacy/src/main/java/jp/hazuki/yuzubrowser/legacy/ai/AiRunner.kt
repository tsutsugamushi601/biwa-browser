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

package jp.hazuki.yuzubrowser.legacy.ai

import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.agent.AgentActivity
import jp.hazuki.yuzubrowser.legacy.localsearch.LocalSearchActivity
import jp.hazuki.yuzubrowser.legacy.browser.BrowserController
import jp.hazuki.yuzubrowser.legacy.localsearch.LocalSearchPrefs
import jp.hazuki.yuzubrowser.legacy.localsearch.awaitOuterHtml
import jp.hazuki.yuzubrowser.legacy.localsearch.decodeJsString
import jp.hazuki.yuzubrowser.legacy.tab.manager.MainTabData
import jp.hazuki.yuzubrowser.webview.CustomWebView
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.biwa.core.BiwaCore
import org.biwa.core.ffi.AgentActionRisk
import org.biwa.core.ffi.AiActionInfo
import org.biwa.core.ffi.AiApprovalDecision
import org.biwa.core.ffi.AiApprovalRequest
import org.biwa.core.ffi.AiRunInput
import org.biwa.core.ffi.AiRunResult
import org.biwa.core.ffi.AiTabInput
import org.biwa.core.CoreException
import org.biwa.core.ffi.StreamEventSink
import org.biwa.core.UserFriendlyErrorCode
import java.util.WeakHashMap
import kotlin.coroutines.resume

/**
 * ボタン・ジェスチャーから AI のアクションを動かす（ブラウザ画面に1つ）。
 * 材料（選んだ文字・本文・タブ）を集め → Rust で動かし → 結果をカード・シート・トーストで出す。
 * 送る前の確認は Rust から届き、ここでダイアログを出して答えを返す。
 */
class AiRunner private constructor(private val controller: BrowserController) {

    private val activity: AppCompatActivity get() = controller.activity
    private val core get() = BiwaCore.get(activity)
    private val main = Handler(Looper.getMainLooper())

    private var job: Job? = null
    private var taskId: String? = null
    private var panel: AiResultPanel? = null
    private var approvalDialog: AlertDialog? = null
    private var lastActionId: String? = null
    private var lastTarget: Int = 0
    private var lastToastMode = false
    /** 続けて質問するときの元の作業。 */
    private var conversationTaskId: String? = null

    /**
     * `actionId` を `target` のタブで動かす。
     * [selection] を渡すと、ページから読み直さずにそれを選んだ文字として使う（文字を選んだメニューから）。
     */
    fun run(actionId: String, target: Int, selection: String? = null) {
        val info = try {
            core.aiActionInfo(actionId)
        } catch (e: Exception) {
            Log.e(AI_TAG, "aiActionInfo", e)
            null
        }
        if (info == null) {
            Toast.makeText(activity, R.string.ai_action_missing, Toast.LENGTH_LONG).show()
            return
        }
        val tab = controller.getTabOrNull(target) ?: return
        stop(closePanel = true)
        lastActionId = actionId
        lastTarget = target
        conversationTaskId = null
        lastToastMode = info.outputMode == "toast"
        if (lastToastMode) {
            showToast(activity.getString(R.string.ai_running_toast, info.label), Toast.LENGTH_SHORT)
        } else {
            openPanel(info).apply {
                setRunning(true)
                setStatus(activity.getString(R.string.ai_status_reading))
            }
        }
        val id = newTaskId()
        job = activity.lifecycleScope.launch { execute(info, tab, id, selection) }
    }

    private fun openPanel(info: AiActionInfo): AiResultPanel {
        panel?.close()
        return AiResultPanel(
            controller.superFrameLayoutInfo,
            sheet = info.outputMode == "bottom_sheet",
            initialState = info.initialState,
            title = info.label,
            listener = panelListener,
            bottomObstruction = ::bottomBarsHeight,
        ).also { panel = it }
    }

    /** 画面の下に出ているツールバーの高さ（カードで AI ボタンを隠さないため）。 */
    private fun bottomBarsHeight(): Int {
        val host = controller.superFrameLayoutInfo
        val hostLoc = IntArray(2).also { host.getLocationOnScreen(it) }
        val hostBottom = hostLoc[1] + host.height
        val tm = controller.toolbarManager
        val bars = listOf<android.view.View>(tm.tabBar, tm.urlBar, tm.progressBar, tm.customBar, tm.bottomToolbarAlwaysLayout)
        var top = hostBottom
        for (v in bars) {
            if (!v.isShown || v.height == 0) continue
            val loc = IntArray(2).also { v.getLocationOnScreen(it) }
            // 画面の下半分にある物だけ（上のツールバーは関係ない）
            if (loc[1] > hostLoc[1] + host.height / 2) top = minOf(top, loc[1])
        }
        return (hostBottom - top).coerceAtLeast(0)
    }

    private suspend fun execute(info: AiActionInfo, tab: MainTabData, id: String, givenSelection: String?) {
        val core = core
        try {
            val web = tab.mWebView
            val selection = if (info.usesSelection) givenSelection ?: web.awaitSelection() else null
            val page = if (info.usesPage) extractMarkdown(web, tab.url ?: "", PAGE_MAX_CHARS) else ""
            val tabs = if (info.tabsMax > 0u) collectTabs(info.tabsMax.toInt()) else emptyList()
            val secrets = loadSecrets(activity, core.aiRequiredSecretRefs(info.id))
            val embedding = if (info.usesLocalRag) LocalSearchPrefs.settings(activity) else null
            panel?.setStatus(activity.getString(R.string.ai_status_asking))
            val input = AiRunInput(
                actionId = info.id,
                pageUrl = tab.url ?: "",
                pageTitle = tab.title ?: web.getTitle() ?: "",
                selection = selection,
                pageMarkdown = page,
                tabs = tabs,
                secrets = secrets,
                embedding = embedding,
            )
            val result = core.runActionStream(id, input, Sink(id))
            // 止めた・別の作業に替わったあとの終わりは捨てる
            if (taskId == id) onDone(info, id, result)
        } catch (e: CoreException) {
            if (taskId == id) onProblem(info, e)
        }
    }

    private fun onDone(info: AiActionInfo, id: String, r: AiRunResult) {
        taskId = null
        if (r.outputMode == "toast" || lastToastMode) {
            val text = r.successText ?: r.text.take(120)
            showToast(text, Toast.LENGTH_LONG)
            return
        }
        val p = panel ?: return
        if (p.isClosed) return
        if (r.followupReady) conversationTaskId = id
        p.setText(r.text)
        p.showDone(followup = r.followupReady && info.allowFollowup)
    }

    private fun onProblem(info: AiActionInfo, e: CoreException) {
        taskId = null
        val problem = e.toProblem() ?: return // 取り消し
        val p = panel?.takeUnless { it.isClosed } ?: openPanel(info)
        p.showProblem(problem.message, problem.action)
    }

    /** 前の結果に続けて質問する。 */
    private fun followup(question: String) {
        val parent = conversationTaskId ?: return
        val actionId = lastActionId ?: return
        val p = panel ?: return
        p.setRunning(true)
        val id = newTaskId()
        job = activity.lifecycleScope.launch {
            val core = core
            try {
                val secrets = loadSecrets(activity, core.aiRequiredSecretRefs(actionId))
                core.runFollowupStream(id, parent, question, secrets, Sink(id))
                // 途中で別の作業が始まっていたら、こちらの終わりで状態を上書きしない
                if (taskId != id) return@launch
                taskId = null
                conversationTaskId = id
                p.showDone(followup = true)
            } catch (e: CoreException) {
                if (taskId != id) return@launch
                taskId = null
                e.toProblem()?.let { p.showProblem(it.message, it.action) }
            }
        }
    }

    private fun newTaskId(): String = "ai-${System.nanoTime()}".also { taskId = it }

    /** 動いている作業を止める。 */
    fun stop(closePanel: Boolean) {
        taskId?.let { runCatching { core.cancelTask(it) } }
        taskId = null
        job?.cancel()
        job = null
        approvalDialog?.dismiss()
        approvalDialog = null
        if (closePanel) {
            panel?.close()
            panel = null
        } else {
            panel?.showDone(followup = false)
        }
    }

    private val panelListener = object : AiResultPanel.Listener {
        override fun onPanelClosed() {
            panel = null
            taskId?.let { runCatching { core.cancelTask(it) } }
            taskId = null
            job?.cancel()
            job = null
            approvalDialog?.dismiss()
            approvalDialog = null
        }

        override fun onStop() = stop(closePanel = false)

        override fun onFix(action: String) {
            when (action) {
                AiResultPanel.ACTION_SETTINGS -> openSettings()
                AiResultPanel.ACTION_RETRY -> lastActionId?.let { run(it, lastTarget) }
                AiResultPanel.ACTION_EXTERNAL -> controller.getTabOrNull(lastTarget)?.url?.let { url ->
                    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                }
            }
        }

        override fun onFollowup(question: String) = followup(question)
    }

    // トーストは前の物を消してから出す（途中経過が並ぶと終わりの知らせが遅れる）
    private var toast: Toast? = null

    private fun showToast(text: String, length: Int) {
        toast?.cancel()
        toast = Toast.makeText(activity, text, length).also { it.show() }
    }

    fun openSettings() {
        val intent = Intent(activity, AiSettingsActivity::class.java)
        controller.startActivity(intent, BrowserController.REQUEST_SETTING)
    }

    /** 今のプリセットで使えるアクションの一覧から選んで動かす。 */
    fun showMenu(target: Int) {
        val summary = try {
            core.aiSummary()
        } catch (e: Exception) {
            Log.e(AI_TAG, "aiSummary", e)
            Toast.makeText(activity, R.string.ai_error_generic, Toast.LENGTH_SHORT).show()
            return
        }
        val actions = summary.actions.filter { it.enabled }
        val rows = actions.map { AiIcons.drawableFor(it.id) to (if (it.ready) it.label else activity.getString(R.string.ai_menu_not_ready, it.label)) } +
            (R.drawable.ic_ai_white_24dp to activity.getString(R.string.agent_title)) +
            (R.drawable.ic_ai_edit_white_24dp to activity.getString(R.string.customize_title)) +
            (R.drawable.ic_search_white_24dp to activity.getString(R.string.local_search)) +
            (R.drawable.ic_settings_white_24dp to activity.getString(R.string.ai_settings_title))
        AlertDialog.Builder(activity)
            .setTitle(R.string.action_ai_menu)
            .setAdapter(IconListAdapter(activity, rows)) { _, which ->
                when {
                    which < actions.size -> run(actions[which].id, target)
                    which == actions.size -> openAgent(target)
                    which == actions.size + 1 -> openCustomize(target)
                    which == actions.size + 2 -> activity.startActivity(Intent(activity, LocalSearchActivity::class.java))
                    else -> openSettings()
                }
            }
            .show()
    }

    /** AI でカスタマイズ（今のページの情報を添える）。戻ったら設定を読み直す。 */
    fun openCustomize(target: Int) {
        val tab = controller.getTabOrNull(target)
        val intent = AiCustomizeActivity.intent(activity, tab?.url, tab?.title)
        controller.startActivity(intent, BrowserController.REQUEST_SETTING)
    }

    /** 今のタブのページから Web エージェントを始める（別の隔離した画面で動く）。 */
    fun openAgent(target: Int) {
        val url = controller.getTabOrNull(target)?.url
        if (!AgentActivity.isWeb(url)) {
            Toast.makeText(activity, R.string.agent_only_web, Toast.LENGTH_LONG).show()
            return
        }
        activity.startActivity(AgentActivity.intent(activity, url!!))
    }

    // ---- 材料集め ----

    private suspend fun extractMarkdown(web: CustomWebView, url: String, maxChars: Long): String {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return ""
        val html = web.awaitOuterHtml() ?: return ""
        return try {
            core.extractArticleMarkdown(html, url, maxChars.toULong(), 0uL).markdown
        } catch (e: CoreException) {
            ""
        }
    }

    /** 開いている（読み込み済みの）タブの本文。今のタブが先頭。 */
    private suspend fun collectTabs(max: Int): List<AiTabInput> {
        val current = controller.currentTabData
        val loaded = controller.tabManager.loadedData
        val ordered = listOfNotNull(current) + loaded.filter { it !== current }
        val out = ArrayList<AiTabInput>()
        for (t in ordered) {
            if (out.size >= max) break
            val url = t.url ?: continue
            val md = extractMarkdown(t.mWebView, url, TAB_MAX_CHARS)
            if (md.isBlank()) continue
            out += AiTabInput(title = t.title ?: url, url = url, markdown = md)
        }
        return out
    }

    // ---- Rust からの知らせ（Rust のスレッドから来るので画面のスレッドへ移す）----

    private inner class Sink(private val id: String) : StreamEventSink {
        override fun onToken(taskId: String, delta: String) {
            main.post { if (this@AiRunner.taskId == id) panel?.append(delta) }
        }

        override fun onToolCall(taskId: String, toolName: String, risk: AgentActionRisk) {
            main.post {
                if (this@AiRunner.taskId == id) panel?.setStatus(activity.getString(R.string.ai_status_tool, toolName))
            }
        }

        override fun onComplete(taskId: String, finalText: String) = Unit

        override fun onError(taskId: String, code: UserFriendlyErrorCode, message: String, suggestedAction: String) = Unit

        override fun onStatus(taskId: String, text: String) {
            main.post {
                if (this@AiRunner.taskId != id) return@post
                val p = panel
                if (p != null) p.setStatus(text) else showToast(text, Toast.LENGTH_SHORT)
            }
        }

        override fun onApprovalRequest(taskId: String, request: AiApprovalRequest) {
            main.post { showApproval(id, request) }
        }
    }

    /** 送る前の確認（許可 / 今回だけ許可 / キャンセル）。 */
    private fun showApproval(id: String, req: AiApprovalRequest) {
        val core = core
        if (activity.isFinishing || activity.isDestroyed || taskId != id) {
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
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val text = TextView(activity).apply {
            setPadding(pad, pad / 2, pad, 0)
            setTextIsSelectable(true)
            text = buildString {
                append(req.message)
                append("\n\n")
                append(activity.getString(R.string.ai_approval_target, req.target))
                if (req.details.isNotBlank()) {
                    append("\n\n")
                    append(req.details)
                }
            }
        }
        val scroll = ScrollView(activity).apply { addView(text) }
        approvalDialog = try {
            AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.ai_approval_title, req.title))
                .setView(scroll)
                .setPositiveButton(R.string.ai_allow_once) { _, _ -> answer(AiApprovalDecision.ALLOW_ONCE) }
                .setNeutralButton(R.string.ai_allow_always) { _, _ -> answer(AiApprovalDecision.ALLOW) }
                .setNegativeButton(R.string.ai_cancel) { _, _ -> answer(AiApprovalDecision.CANCEL) }
                .setOnCancelListener { answer(AiApprovalDecision.CANCEL) }
                .setOnDismissListener { answer(AiApprovalDecision.CANCEL) }
                .show()
        } catch (e: RuntimeException) {
            // 画面が無くなりかけていて出せない: 答えを返さないと Rust が待ち続ける
            Log.w(AI_TAG, "approval dialog", e)
            answer(AiApprovalDecision.CANCEL)
            return
        }
        panel?.setStatus(activity.getString(R.string.ai_status_waiting_approval))
    }

    companion object {
        private const val PAGE_MAX_CHARS = 60_000L
        private const val TAB_MAX_CHARS = 20_000L
        private val runners = WeakHashMap<AppCompatActivity, AiRunner>()

        @JvmStatic
        fun of(controller: BrowserController): AiRunner {
            val activity = controller.activity
            runners[activity]?.let { return it }
            val runner = AiRunner(controller)
            runners[activity] = runner
            // 画面が無くなったら作業を止めて手放す（AiRunner が画面を持ち続けないように）
            activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    runner.stop(closePanel = true)
                    runners.remove(activity)
                }
            })
            return runner
        }
    }
}

/** 選んでいる文字（無ければ null）。 */
private suspend fun CustomWebView.awaitSelection(): String? = suspendCancellableCoroutine { cont ->
    try {
        evaluateJavascript(SELECTION_JS) { r -> if (cont.isActive) cont.resume(decodeJsString(r)?.trim()?.takeIf { it.isNotEmpty() }) }
    } catch (e: RuntimeException) {
        if (cont.isActive) cont.resume(null)
    }
}

private const val SELECTION_JS =
    "(function(){var s=window.getSelection&&window.getSelection();return s?s.toString():'';})()"
