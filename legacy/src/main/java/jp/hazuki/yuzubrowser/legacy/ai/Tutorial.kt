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

import android.content.DialogInterface
import android.graphics.Typeface
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import jp.hazuki.yuzubrowser.legacy.R

/**
 * 使い方の案内。1ページずつ「戻る・次へ」でめくる。どこでも「閉じる」で終われる。
 * - 簡単: 毎日使う操作だけ（5ページ）
 * - 詳しい: ひととおりの機能（9ページ）
 * - AI: AI の使い方（8ページ）。AI を使う構成を選んだときと、設定の「AI とツール」から出す
 * 簡単・詳しいでは AI の話をしない（AI を使わない人を迷わせないため。2026-12-09 ユーザー決定）。
 * 文は languages の strings_tutorial.xml（題と本文の配列）。絵は下の並びと同じ順。
 */
object Tutorial {

    enum class Kind { SIMPLE, DETAILED, AI }

    private val SIMPLE_ICONS = listOf(
        R.drawable.ic_help_outline_white_24dp,
        R.drawable.ic_list_white_24dp,
        R.drawable.ic_swap_horiz_white_24dp,
        R.drawable.ic_tab_white_24dp,
        R.drawable.ic_settings_white_24dp,
    )

    private val DETAILED_ICONS = listOf(
        R.drawable.ic_help_outline_white_24dp,
        R.drawable.ic_list_white_24dp,
        R.drawable.ic_swap_horiz_white_24dp,
        R.drawable.ic_pie_chart_outlined_white_24px,
        R.drawable.ic_gesture_white_24dp,
        R.drawable.ic_tab_white_24dp,
        R.drawable.ic_chrome_reader_mode_white_24dp,
        R.drawable.ic_ad_block_enable_white_24dp,
        R.drawable.ic_settings_white_24dp,
    )

    private val AI_ICONS = listOf(
        R.drawable.ic_ai_white_24dp,
        R.drawable.ic_ai_summarize_white_24dp,
        R.drawable.ic_ai_lightbulb_white_24dp,
        R.drawable.ic_ai_bolt_white_24dp,
        R.drawable.ic_ai_edit_white_24dp,
        R.drawable.ic_ai_send_white_24dp,
        R.drawable.ic_ai_manage_search_white_24dp,
        R.drawable.ic_settings_white_24dp,
    )

    /** 案内を出す。閉じたら（最後まで見ても、途中で閉じても）`onDone`。 */
    fun show(activity: AppCompatActivity, kind: Kind, onDone: () -> Unit = {}) {
        val (titlesRes, bodiesRes, icons) = when (kind) {
            Kind.SIMPLE -> Triple(R.array.tutorial_simple_titles, R.array.tutorial_simple_bodies, SIMPLE_ICONS)
            Kind.DETAILED -> Triple(R.array.tutorial_detailed_titles, R.array.tutorial_detailed_bodies, DETAILED_ICONS)
            Kind.AI -> Triple(R.array.tutorial_ai_titles, R.array.tutorial_ai_bodies, AI_ICONS)
        }
        val titles = activity.resources.getStringArray(titlesRes)
        val bodies = activity.resources.getStringArray(bodiesRes)
        val count = minOf(titles.size, bodies.size)
        if (count == 0 || activity.isFinishing || activity.isDestroyed) return onDone()

        val d = activity.resources.displayMetrics.density
        val pad = (24 * d).toInt()
        val icon = ImageView(activity).apply {
            setColorFilter(accentColor(activity))
        }
        val title = TextView(activity).apply {
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, (12 * d).toInt(), 0, (8 * d).toInt())
        }
        val body = TextView(activity).apply {
            textSize = 15f
            setLineSpacing(0f, 1.25f)
        }
        val counter = TextView(activity).apply {
            textSize = 13f
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, (16 * d).toInt(), 0, 0)
            alpha = 0.6f
        }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, (8 * d).toInt())
            addView(icon, LinearLayout.LayoutParams((56 * d).toInt(), (56 * d).toInt()).apply { gravity = Gravity.CENTER_HORIZONTAL })
            addView(title)
            addView(body)
            addView(counter)
        }
        val scroll = ScrollView(activity).apply { addView(column) }

        var page = 0
        val dialog = AlertDialog.Builder(activity)
            .setView(scroll)
            .setPositiveButton(R.string.tutorial_next, null)
            .setNeutralButton(R.string.ai_back, null)
            .setNegativeButton(R.string.tutorial_close, null)
            .setCancelable(false)
            .create()

        fun render() {
            icon.setImageResource(icons.getOrElse(page) { R.drawable.ic_help_outline_white_24dp })
            title.text = titles[page]
            body.text = bodies[page]
            counter.text = activity.getString(R.string.tutorial_page, page + 1, count)
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.isEnabled = page > 0
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setText(if (page == count - 1) R.string.tutorial_finish else R.string.tutorial_next)
            scroll.scrollTo(0, 0)
        }

        dialog.setOnShowListener {
            // ボタンを押してもダイアログを閉じず、ページだけ替える
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                if (page < count - 1) {
                    page++
                    render()
                } else {
                    dialog.dismiss()
                }
            }
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
                if (page > 0) {
                    page--
                    render()
                }
            }
            render()
        }
        dialog.setOnDismissListener { onDone() }
        dialog.show()
    }

    private fun accentColor(activity: AppCompatActivity): Int {
        val a = activity.obtainStyledAttributes(intArrayOf(androidx.appcompat.R.attr.colorAccent))
        val c = a.getColor(0, 0xFF0D87C6.toInt())
        a.recycle()
        return c
    }
}
