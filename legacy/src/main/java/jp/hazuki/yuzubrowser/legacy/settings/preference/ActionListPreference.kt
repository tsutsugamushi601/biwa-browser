package jp.hazuki.yuzubrowser.legacy.settings.preference

import android.content.Context
import android.content.Intent
import android.util.AttributeSet
import androidx.preference.Preference
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.action.ActionManager
import jp.hazuki.yuzubrowser.legacy.action.view.ActionListManagerActivity

class ActionListPreference(context: Context, attrs: AttributeSet?) : Preference(context, attrs) {
    private val mActionId: Int
    private val mActionType: Int
    private val mTitle: String?

    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.ActionListPreference)
        mActionType = a.getInt(R.styleable.ActionListPreference_actionGroup, 0)
        mActionId = a.getInt(R.styleable.ActionListPreference_actionId, 0)
        mTitle = a.getString(R.styleable.ActionListPreference_android_title)

        if (mActionType == 0)
            throw IllegalArgumentException("mActionType is zero")
        if (mActionId == 0)
            throw IllegalArgumentException("actionId is zero")

        a.recycle()
    }

    override fun onClick() {
        super.onClick()
        val context = context
        val intent = Intent(context.applicationContext, ActionListManagerActivity::class.java)
        if (mTitle != null) intent.putExtra(Intent.EXTRA_TITLE, mTitle)
        intent.putExtra(ActionManager.INTENT_EXTRA_ACTION_TYPE, mActionType)
        intent.putExtra(ActionManager.INTENT_EXTRA_ACTION_ID, mActionId)
        context.startActivity(intent)
    }
}
