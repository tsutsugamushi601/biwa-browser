package jp.hazuki.yuzubrowser.ui.preference

import android.content.Context
import android.util.AttributeSet
import androidx.preference.DialogPreference
import androidx.preference.Preference

class AlertDialogPreference : DialogPreference {
    private var mPositiveButtonListener: OnButtonClickListener? = null

    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs) {
        setPositiveButtonText(android.R.string.ok)
        setNegativeButtonText(android.R.string.cancel)
    }

    constructor(context: Context, attrs: AttributeSet?, defStyle: Int) : super(context, attrs, defStyle) {
        setPositiveButtonText(android.R.string.ok)
        setNegativeButtonText(android.R.string.cancel)
    }

    fun interface OnButtonClickListener {
        fun onPositiveButtonClick()
    }

    fun setOnPositiveButtonListener(l: OnButtonClickListener?) {
        mPositiveButtonListener = l
    }

    class PreferenceDialog : YuzuPreferenceDialog() {

        override fun onDialogClosed(positiveResult: Boolean) {
            val listener = getParentPreference<AlertDialogPreference>().mPositiveButtonListener
            if (listener != null && positiveResult) {
                listener.onPositiveButtonClick()
            }
        }

        companion object {
            @JvmStatic
            fun newInstance(preference: Preference): YuzuPreferenceDialog = newInstance(PreferenceDialog(), preference)
        }
    }
}
