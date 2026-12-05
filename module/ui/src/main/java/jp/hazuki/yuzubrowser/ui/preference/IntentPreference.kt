package jp.hazuki.yuzubrowser.ui.preference

import android.content.Context
import android.content.Intent
import android.util.AttributeSet
import androidx.preference.Preference
import jp.hazuki.yuzubrowser.ui.R

class IntentPreference(context: Context, attrs: AttributeSet?) : Preference(context, attrs) {
    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.IntentPreference)
        val intent = Intent()
        intent.setClassName(getContext(), a.getString(R.styleable.IntentPreference_intent)!!)
        setIntent(intent)
        a.recycle()
    }
}
