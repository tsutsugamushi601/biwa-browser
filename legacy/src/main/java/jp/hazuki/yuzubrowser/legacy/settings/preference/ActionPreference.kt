package jp.hazuki.yuzubrowser.legacy.settings.preference

import android.content.Context
import android.util.AttributeSet
import androidx.preference.Preference
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.action.ActionNameArray
import jp.hazuki.yuzubrowser.legacy.action.view.ActionActivity

class ActionPreference(context: Context, attrs: AttributeSet?) : Preference(context, attrs) {
    private val mActionId: Int
    private val mActionType: Int
    private val mAddActionList: Int
    private val mAddActionValues: Int
    private val mTitle: String?

    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.ActionListPreference)
        mActionType = a.getInt(R.styleable.ActionListPreference_actionGroup, 0)
        mActionId = a.getInt(R.styleable.ActionListPreference_actionId, 0)
        mTitle = a.getString(R.styleable.ActionListPreference_android_title)
        mAddActionList = a.getResourceId(R.styleable.ActionListPreference_android_entries, 0)
        mAddActionValues = a.getResourceId(R.styleable.ActionListPreference_android_entryValues, 0)

        if (mActionType == 0)
            throw IllegalArgumentException("mActionType is zero")
        if (mActionId == 0)
            throw IllegalArgumentException("actionId is zero")

        a.recycle()
    }

    override fun onClick() {
        super.onClick()
        val builder = ActionActivity.Builder(context)
            .setTitle(mTitle!!)
            .setActionManager(mActionType, mActionId)
        if (mAddActionList != 0 && mAddActionValues != 0)
            builder.setActionNameArray(ActionNameArray(context, mAddActionList, mAddActionValues))
        builder.show()
    }
}
