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

import jp.hazuki.yuzubrowser.ui.extensions.asSensitive
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import jp.hazuki.yuzubrowser.legacy.R

/**
 * AI の結果を画面の下に重ねて出す（閲覧を止めない）。
 * - floating_card: 小さめのカード（本文は画面の 4 割まで、残りはスクロール）
 * - bottom_sheet: 引き上げ・引き下げできるシート（下へ払うと閉じる）
 */
internal class AiResultPanel(
    private val host: CoordinatorLayout,
    sheet: Boolean,
    initialState: String?,
    title: String,
    private val listener: Listener,
    /** 画面の下で隠してはいけない高さ（下のツールバー）。 */
    private val bottomObstruction: () -> Int = { 0 },
) {
    interface Listener {
        fun onPanelClosed()
        fun onStop()
        fun onFix(action: String)
        fun onFollowup(question: String)
    }

    private val context: Context = host.context
    private val root: View = LayoutInflater.from(context).inflate(R.layout.ai_result_panel, host, false)
    private val titleView: TextView = root.findViewById(R.id.aiPanelTitle)
    private val statusView: TextView = root.findViewById(R.id.aiPanelStatus)
    private val textView: TextView = root.findViewById(R.id.aiPanelText)
    private val scroll: NestedScrollView = root.findViewById(R.id.aiPanelScroll)
    private val progress: ProgressBar = root.findViewById(R.id.aiPanelProgress)
    private val stopButton: Button = root.findViewById(R.id.aiPanelStop)
    private val copyButton: Button = root.findViewById(R.id.aiPanelCopy)
    private val fixButton: Button = root.findViewById(R.id.aiPanelFix)
    private val followupRow: LinearLayout = root.findViewById(R.id.aiPanelFollowupRow)
    private val followupEdit: EditText = root.findViewById(R.id.aiPanelFollowup)
    private val raw = StringBuilder()
    private var renderPosted = false
    private var closed = false
    private val behavior: BottomSheetBehavior<View>?
    private val maxTextHeight: Int

    init {
        val dm = context.resources.displayMetrics
        maxTextHeight = (dm.heightPixels * if (sheet) 0.6f else 0.4f).toInt()
        titleView.text = title
        val margin = if (sheet) 0 else (8 * dm.density).toInt()
        // シートは画面の高さにして半分だけ見せる（中身の高さに合わせると、空のうちに「隠れた」扱いになって閉じてしまう）
        val height = if (sheet) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
        val lp = CoordinatorLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height).apply {
            gravity = Gravity.BOTTOM
            setMargins(margin, 0, margin, margin)
        }
        behavior = if (sheet) {
            BottomSheetBehavior<View>().apply {
                isHideable = true
                isFitToContents = false
                halfExpandedRatio = 0.5f
                expandedOffset = (dm.heightPixels * 0.08f).toInt()
                peekHeight = (dm.heightPixels * 0.25f).toInt()
                // 閉じるのは下へ払ったときと × だけ（中身が増えても勝手に閉じない）
                skipCollapsed = false
                state = when (initialState) {
                    "expanded" -> BottomSheetBehavior.STATE_EXPANDED
                    "collapsed" -> BottomSheetBehavior.STATE_COLLAPSED
                    else -> BottomSheetBehavior.STATE_HALF_EXPANDED
                }
                addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
                    override fun onStateChanged(bottomSheet: View, newState: Int) {
                        if (newState == BottomSheetBehavior.STATE_HIDDEN) close()
                    }

                    override fun onSlide(bottomSheet: View, slideOffset: Float) = Unit
                })
            }.also { lp.behavior = it }
        } else {
            root.findViewById<View>(R.id.aiPanelHandle).visibility = View.GONE
            null
        }
        // 画面の下のバー・キーボードに隠れないように
        // キーボードが出ていればその上、なければ下のツールバー（とナビゲーションバー）の上
        fun placeAboveBars(ime: Int, bars: Int) {
            val b = if (ime > 0) ime else maxOf(bars, bottomObstruction())
            if ((root.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin != margin + b) {
                root.updateLayoutParams<ViewGroup.MarginLayoutParams> { bottomMargin = margin + b }
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            placeAboveBars(
                insets.getInsets(WindowInsetsCompat.Type.ime()).bottom,
                insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom,
            )
            insets
        }
        root.findViewById<ImageButton>(R.id.aiPanelClose).setOnClickListener { close() }
        stopButton.setOnClickListener { listener.onStop() }
        copyButton.setOnClickListener { copy() }
        followupEdit.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEND || enter) {
                sendFollowup()
                true
            } else {
                false
            }
        }
        root.findViewById<Button>(R.id.aiPanelFollowupSend).setOnClickListener { sendFollowup() }
        host.addView(root, lp)
        ViewCompat.requestApplyInsets(root)
        // 包む画面が余白の知らせを子へ回さないこともあるので、置いたあとにも合わせる
        root.post {
            val insets = ViewCompat.getRootWindowInsets(root)
            placeAboveBars(
                insets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0,
                insets?.getInsets(WindowInsetsCompat.Type.systemBars())?.bottom ?: 0,
            )
        }
    }

    val isClosed: Boolean get() = closed

    fun setStatus(text: String?) {
        statusView.text = text
        statusView.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    fun setRunning(running: Boolean) {
        progress.visibility = if (running) View.VISIBLE else View.GONE
        stopButton.visibility = if (running) View.VISIBLE else View.GONE
        if (running) {
            fixButton.visibility = View.GONE
            followupRow.visibility = View.GONE
        }
    }

    /** 届いた文字を足す（描き直しは少し待ってまとめる。長い文で毎フレーム作り直さない）。 */
    fun append(delta: String) {
        raw.append(delta)
        if (!renderPosted) {
            renderPosted = true
            root.postDelayed({
                renderPosted = false
                render()
            }, if (raw.length > LONG_TEXT) 250L else 60L)
        }
    }

    fun setText(text: String) {
        raw.setLength(0)
        raw.append(text)
        render()
    }

    private fun render() {
        if (closed) return
        textView.text = markdownToSpanned(raw.toString(), context)
        textView.post {
            if (closed) return@post
            if (textView.height > maxTextHeight && scroll.layoutParams.height != maxTextHeight) {
                scroll.updateLayoutParams<ViewGroup.LayoutParams> { height = maxTextHeight }
            }
            if (progress.visibility == View.VISIBLE) scroll.fullScroll(View.FOCUS_DOWN)
        }
    }

    fun showDone(followup: Boolean) {
        setRunning(false)
        setStatus(null)
        copyButton.visibility = if (raw.isNotBlank()) View.VISIBLE else View.GONE
        followupRow.visibility = if (followup) View.VISIBLE else View.GONE
    }

    /** 何が起きたかと、次に押すボタン。 */
    fun showProblem(message: String, action: String) {
        setRunning(false)
        setStatus(null)
        if (raw.isNotBlank()) raw.append("\n\n")
        raw.append("⚠ ").append(message)
        render()
        val label = fixLabel(action)
        if (label != null) {
            fixButton.text = label
            fixButton.visibility = View.VISIBLE
            fixButton.setOnClickListener { listener.onFix(action) }
        } else {
            fixButton.visibility = View.GONE
        }
    }

    private fun fixLabel(action: String): String? = when (action) {
        ACTION_SETTINGS -> context.getString(R.string.ai_fix_settings)
        ACTION_RETRY -> context.getString(R.string.ai_fix_retry)
        ACTION_EXTERNAL -> context.getString(R.string.ai_fix_external)
        else -> null
    }

    private fun sendFollowup() {
        val q = followupEdit.text.toString().trim()
        if (q.isEmpty()) return
        followupEdit.setText("")
        append("\n\n**▶ $q**\n\n")
        listener.onFollowup(q)
    }

    private fun copy() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(titleView.text, raw.toString()).asSensitive())
        Toast.makeText(context, R.string.ai_copied, Toast.LENGTH_SHORT).show()
    }

    fun close() {
        if (closed) return
        closed = true
        host.removeView(root)
        listener.onPanelClosed()
    }

    companion object {
        /** Rust の suggested_action の値。 */
        const val ACTION_SETTINGS = "設定を開く"
        const val ACTION_RETRY = "再試行"
        const val ACTION_EXTERNAL = "外部ブラウザで開く"

        /** これより長い文は描き直しを間引く。 */
        private const val LONG_TEXT = 8_000
    }
}
