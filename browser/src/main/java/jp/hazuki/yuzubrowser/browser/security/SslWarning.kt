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

package jp.hazuki.yuzubrowser.browser.security

import android.app.Activity
import android.app.Dialog
import android.content.res.Configuration
import android.graphics.Paint
import android.net.Uri
import android.net.http.SslError
import android.view.View
import android.view.ViewGroup
import android.webkit.SslErrorHandler
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import jp.hazuki.yuzubrowser.legacy.R

/**
 * 証明書に問題があるときの全画面の警告。
 *
 * 怖がらせすぎないよう、ふだんの画面に近い地の色に控えめな黄色の印にする。
 * 安全な方（戻る）を大きなボタンにし、進む方は「詳細」を開いた奥に小さく置く。
 * 同じサイトの警告が続けて来たら1枚にまとめ、選んだ答えをすべてに返す。
 * 別のサイトの警告が重なったら、そちらは安全側（止める）で返す。
 */
class SslWarning(private val activity: Activity) {

    private var dialog: Dialog? = null
    private var host: String? = null
    private val handlers = ArrayList<SslErrorHandler>()

    /** 警告を見たうえで「進む」を選んだサイト。ページ情報で「証明書に問題があります」と出すのに使う */
    val bypassedHosts: MutableSet<String> = HashSet()

    fun show(error: SslError, handler: SslErrorHandler, details: String) {
        val errorHost = Uri.parse(error.url).host.orEmpty()
        if (dialog != null) {
            // 名前の取れない物は同じサイトとみなさない（別の警告をまとめて「進む」にしない）
            if (errorHost.isNotEmpty() && errorHost == host) handlers.add(handler) else handler.cancel()
            return
        }
        if (activity.isFinishing || activity.isDestroyed) {
            handler.cancel()
            return
        }
        host = errorHost
        handlers.add(handler)

        val view = activity.layoutInflater.inflate(R.layout.ssl_warning, null)
        val shownHost = errorHost.ifEmpty { error.url }
        view.findViewById<TextView>(R.id.sslWarningMessage).text =
            activity.getString(R.string.ssl_warning_message, shownHost)
        view.findViewById<TextView>(R.id.sslWarningErrors).text = details.trimEnd()
        val proceed = view.findViewById<TextView>(R.id.sslWarningProceed)
        proceed.text = activity.getString(R.string.ssl_warning_proceed, shownHost)
        proceed.paintFlags = proceed.paintFlags or Paint.UNDERLINE_TEXT_FLAG
        val detailsView = view.findViewById<View>(R.id.sslWarningDetails)
        view.findViewById<View>(R.id.sslWarningDetailsToggle).setOnClickListener {
            detailsView.visibility = if (detailsView.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        // 画面の端（状態バー・ナビゲーションバー）に文字が重ならないように
        val content = (view as ViewGroup).getChildAt(0)
        val top = content.paddingTop
        val bottom = content.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            content.updatePadding(top = top + bars.top, bottom = bottom + bars.bottom)
            insets
        }

        // 地の色はふだんの画面に合わせる（夜の表示なら暗く）。上下の帯も同じ色にする
        val night = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val d = Dialog(
            activity,
            if (night) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar,
        )
        d.setContentView(view)
        d.window?.let { w ->
            val bg = ContextCompat.getColor(activity, R.color.ssl_warning_background)
            @Suppress("DEPRECATION")
            w.statusBarColor = bg
            @Suppress("DEPRECATION")
            w.navigationBarColor = bg
            WindowCompat.getInsetsController(w, w.decorView).apply {
                isAppearanceLightStatusBars = !night
                isAppearanceLightNavigationBars = !night
            }
        }
        d.setOnDismissListener { decide(false) }
        view.findViewById<View>(R.id.sslWarningBack).setOnClickListener {
            decide(false)
            d.dismiss()
        }
        proceed.setOnClickListener {
            decide(true)
            d.dismiss()
        }
        dialog = d
        d.show()
    }

    /** アクティビティを閉じるとき。答えていない警告は止める側で返す */
    fun dismiss() {
        dialog?.dismiss()
        decide(false)
    }

    private fun decide(proceed: Boolean) {
        val list = handlers.toList()
        handlers.clear()
        if (proceed) {
            host?.let { if (it.isNotEmpty()) bypassedHosts.add(it) }
            list.forEach { it.proceed() }
        } else {
            list.forEach { it.cancel() }
        }
        host = null
        dialog = null
    }
}
