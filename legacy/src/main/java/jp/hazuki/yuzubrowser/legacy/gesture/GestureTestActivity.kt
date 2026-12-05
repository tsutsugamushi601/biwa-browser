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

package jp.hazuki.yuzubrowser.legacy.gesture

import android.content.Intent
import android.gesture.GestureOverlayView
import android.os.Bundle
import android.widget.Toast
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.action.ActionNameArray
import jp.hazuki.yuzubrowser.ui.app.ThemeActivity

class GestureTestActivity : ThemeActivity() {
    private var mActionNameArray: ActionNameArray? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.gesture_activity)

        val intent = intent ?: throw IllegalStateException("intent is null")

        val title = intent.getStringExtra(Intent.EXTRA_TITLE)
        if (title != null)
            setTitle(title)

        val gesture_id = intent.getIntExtra(GestureManager.INTENT_EXTRA_GESTURE_ID, -1)
        if (gesture_id < 0)
            throw IllegalStateException("Unknown intent id")

        val manager = GestureManager.getInstance(applicationContext, gesture_id)

        val gestureOverlayView = findViewById<GestureOverlayView>(R.id.gestureOverlayView)
        gestureOverlayView.gestureStrokeType = manager.gestureStrokeType

        @Suppress("DEPRECATION")
        mActionNameArray = intent.getParcelableExtra(ActionNameArray.INTENT_EXTRA)
        if (mActionNameArray == null)
            mActionNameArray = ActionNameArray(this)

        gestureOverlayView.addOnGesturePerformedListener { overlay, gesture ->
            overlay.clear(false)
            if (gesture.strokesCount == 0)
                return@addOnGesturePerformedListener

            val score = manager.getScore(gesture)
            val action = score?.action ?: return@addOnGesturePerformedListener
            Toast.makeText(applicationContext, score.score.toString() + " : " + action.toString(mActionNameArray!!), Toast.LENGTH_SHORT).show()
        }
    }
}
