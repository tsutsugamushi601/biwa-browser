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

package jp.hazuki.yuzubrowser.browser.view

import android.content.Context
import android.gesture.GestureOverlayView
import android.util.AttributeSet
import android.view.MotionEvent

class CustomGestureOverlayView : GestureOverlayView {

    private var listener: OnTouchListener? = null

    constructor(context: Context) : super(context)

    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)

    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : super(context, attrs, defStyleAttr)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = false

    internal fun preDispatchTouchEvent(event: MotionEvent): Boolean {
        val l = listener ?: return super.dispatchTouchEvent(event)
        var result = false
        if (l.onTouch(this, event)) {
            event.action = MotionEvent.ACTION_CANCEL
            result = true
        }
        result = result or super.dispatchTouchEvent(event)
        return result
    }

    override fun setOnTouchListener(l: OnTouchListener?) {
        listener = l
    }
}
