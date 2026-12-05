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
import android.gesture.Gesture
import android.gesture.GestureOverlayView
import android.os.Bundle
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.action.ActionNameArray
import jp.hazuki.yuzubrowser.legacy.action.view.ActionActivity
import jp.hazuki.yuzubrowser.ui.app.ThemeActivity

class AddGestureActivity : ThemeActivity() {

    private var mActionNameArray: ActionNameArray? = null
    private lateinit var manager: GestureManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.gesture_activity)

        val intent = intent ?: throw IllegalStateException("intent is null")

        val title = intent.getStringExtra(Intent.EXTRA_TITLE)
        if (title != null)
            setTitle(title)

        @Suppress("DEPRECATION")
        mActionNameArray = intent.getParcelableExtra(ActionNameArray.INTENT_EXTRA)

        val gesture_id = intent.getIntExtra(GestureManager.INTENT_EXTRA_GESTURE_ID, -1)
        if (gesture_id < 0)
            throw IllegalStateException("Unknown intent id")

        manager = GestureManager.getInstance(applicationContext, gesture_id)

        val gestureOverlayView = findViewById<GestureOverlayView>(R.id.gestureOverlayView)
        gestureOverlayView.gestureStrokeType = manager.gestureStrokeType
        gestureOverlayView.addOnGesturePerformedListener { overlay, gesture ->
            overlay.clear(false)
            val bundle = Bundle()
            bundle.putParcelable(ITEM_GESTURE, gesture)
            val start = ActionActivity.Builder(this@AddGestureActivity)
                .setTitle(R.string.action_settings)
                .setActionNameArray(mActionNameArray)
                .setReturnData(bundle)
                .create()
            @Suppress("DEPRECATION")
            startActivityForResult(start, RESULT_REQUEST_ADD)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            RESULT_REQUEST_ADD -> if (resultCode == RESULT_OK && data != null) {
                val bundle = ActionActivity.getReturnData(data)!!
                @Suppress("DEPRECATION")
                val gesture = bundle.getParcelable<Gesture>(ITEM_GESTURE)!!
                val action = ActionActivity.getActionFromIntent(data)
                manager.add(gesture, action)
                setResult(RESULT_OK)
                finish()
            }
        }
    }

    companion object {
        private const val RESULT_REQUEST_ADD = 0
        private const val ITEM_GESTURE = "item"
    }
}
