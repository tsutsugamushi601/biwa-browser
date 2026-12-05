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

package jp.hazuki.yuzubrowser.search.presentation.widget

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.appcompat.widget.AppCompatImageButton
import jp.hazuki.yuzubrowser.search.R
import jp.hazuki.yuzubrowser.ui.widget.swipebutton.SwipeController

class SearchButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : AppCompatImageButton(context, attrs), SwipeController.OnChangeListener {

    private val mSwipeController = SwipeController(context)
    private var mCallback: Callback? = null

    init {
        mSwipeController.setOnChangeListener(this)
    }

    interface Callback {
        fun forceOpenUrl()

        fun forceSearchWord()

        fun autoSearch()

        fun recognizeSpeech()
    }

    fun setActionCallback(callback: Callback?) {
        mCallback = callback
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        mSwipeController.onTouchEvent(event)
        return super.onTouchEvent(event)
    }

    override fun onEventOutSide(): Boolean {
        setImageResource(R.drawable.ic_search_white_24dp)
        return false
    }

    override fun onEventCancel(): Boolean {
        setImageResource(R.drawable.ic_search_white_24dp)
        return false
    }

    override fun onEventActionUp(whatNo: Int): Boolean {
        setImageResource(R.drawable.ic_search_white_24dp)

        when (whatNo) {
            SwipeController.SWIPE_LEFT -> mCallback!!.forceOpenUrl()
            SwipeController.SWIPE_DOWN -> mCallback!!.forceSearchWord()
            SwipeController.SWIPE_PRESS -> mCallback!!.autoSearch()
        }
        return false
    }

    override fun onEventActionDown(): Boolean = false

    override fun onChangeState(whatNo: Int) {
        when (whatNo) {
            SwipeController.SWIPE_LEFT -> setImageResource(R.drawable.ic_public_white_24dp)
            SwipeController.SWIPE_DOWN -> setImageResource(R.drawable.ic_mode_edit_white_24dp)
            else -> setImageResource(R.drawable.ic_search_white_24dp)
        }
    }

    override fun onLongPress() {
        mCallback!!.recognizeSpeech()
    }

    fun setSense(sense: Int) {
        mSwipeController.setSense(sense)
    }
}
