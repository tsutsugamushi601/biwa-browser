package jp.hazuki.yuzubrowser.legacy.settings.preference

import android.content.Context
import android.content.Intent
import android.util.AttributeSet
import androidx.preference.Preference
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.gesture.GestureListActivity
import jp.hazuki.yuzubrowser.legacy.gesture.GestureManager

class GestureListPreference(context: Context, attrs: AttributeSet?) : Preference(context, attrs) {
    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.GestureListPreference)
        val title = a.getString(R.styleable.GestureListPreference_intentTitle)
        val gestureId = a.getInt(R.styleable.GestureListPreference_gestureId, -1)
        if (gestureId < 0)
            throw IllegalArgumentException("gestureId is empty or negative : $gestureId")

        val intent = Intent(getContext(), GestureListActivity::class.java)
        intent.putExtra(GestureManager.INTENT_EXTRA_GESTURE_ID, gestureId)
        intent.putExtra(Intent.EXTRA_TITLE, title)
        setIntent(intent)

        a.recycle()
    }
}
