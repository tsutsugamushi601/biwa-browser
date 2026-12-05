package jp.hazuki.yuzubrowser.ui.preference

import android.content.Context
import android.content.res.TypedArray
import android.util.AttributeSet
import androidx.appcompat.app.AlertDialog
import androidx.preference.DialogPreference
import androidx.preference.Preference
import jp.hazuki.yuzubrowser.ui.R

class SeekbarPreference(context: Context, attrs: AttributeSet?) : DialogPreference(context, attrs) {
    private val mController = SeekBarPreferenceController(getContext())

    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.SeekbarPreference)
        mController.setSeekMin(a.getInt(R.styleable.SeekbarPreference_seekMin, 0))
        mController.setSeekMax(a.getInt(R.styleable.SeekbarPreference_seekMax, 100))
        mController.setComment(a.getString(R.styleable.SeekbarPreference_comment))
        a.recycle()
    }

    fun setValue(value: Int) {
        mController.value = value
        persistInt(value)
    }

    override fun onGetDefaultValue(a: TypedArray, index: Int): Any = a.getInt(index, -1)

    @Deprecated("Deprecated in Java")
    override fun onSetInitialValue(restoreValue: Boolean, defaultValue: Any?) {
        setValue(if (restoreValue) getPersistedInt(mController.value) else defaultValue as Int)
    }

    class PreferenceDialog : YuzuPreferenceDialog() {

        override fun onPrepareDialogBuilder(builder: AlertDialog.Builder) {
            getParentPreference<SeekbarPreference>().mController.onPrepareDialogBuilder(builder)
        }

        override fun onDialogClosed(positiveResult: Boolean) {
            val pref = getParentPreference<SeekbarPreference>()
            if (positiveResult) {
                val value = pref.mController.currentValue
                if (pref.callChangeListener(value)) {
                    pref.setValue(value)
                }
            }
        }

        companion object {
            @JvmStatic
            fun newInstance(preference: Preference): YuzuPreferenceDialog = newInstance(PreferenceDialog(), preference)
        }
    }
}
