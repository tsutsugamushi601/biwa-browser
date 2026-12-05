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

package jp.hazuki.yuzubrowser.ui.app

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.activity.OnBackPressedCallback

/**
 * 戻るボタンの「押す」と「長押し」を別の動作に割り当てるための画面の土台。
 *
 * - Android 15 以前などで戻るボタンがキーとして届くときは、dispatchKeyEvent で押した長さを測る。
 * - Android 16 以降（targetSdk 36）は「予測型の戻る」によりキーが届かず onBackPressed も呼ばれないため、
 *   OnBackPressedDispatcher の受け口で onBackKeyPressed を呼ぶ。この場合、長押しは OS が区別しないので使えない。
 * キーとして届いたときは UP で消費するので、受け口と二重に動くことはない。
 */
@SuppressLint("Registered")
open class LongPressFixActivity : ThemeActivity() {
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout()
    private val handler = Handler(Looper.getMainLooper())

    private var time: Long = 0
    private var waiting: Boolean = false

    private val longPress = Runnable { onBackKeyLongPressed() }

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            onBackKeyPressed()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, backCallback)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> if (!waiting) {
                    waiting = true
                    time = System.currentTimeMillis()
                    handler.postDelayed(longPress, longPressTimeout.toLong())
                }
                KeyEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPress)
                    waiting = false
                    if (System.currentTimeMillis() - time < longPressTimeout) {
                        onBackKeyPressed()
                    }
                    return true
                }
                else -> {
                    handler.removeCallbacks(longPress)
                    waiting = false
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    fun onDestroyActionMode() {
        handler.removeCallbacks(longPress)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {}

    /**
     * 戻るの既定の動作。自分の受け口を一時的に外して、画面内の他の受け口（フラグメントなど）か
     * OS の既定（画面を閉じる）に任せる。
     */
    open fun onBackKeyPressed() {
        backCallback.isEnabled = false
        try {
            onBackPressedDispatcher.onBackPressed()
        } finally {
            backCallback.isEnabled = true
        }
    }

    open fun onBackKeyLongPressed() {

    }
}
