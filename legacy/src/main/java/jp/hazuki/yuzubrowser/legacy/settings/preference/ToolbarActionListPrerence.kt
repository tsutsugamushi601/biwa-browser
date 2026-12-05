package jp.hazuki.yuzubrowser.legacy.settings.preference

import android.content.Context
import android.content.Intent
import android.util.AttributeSet
import androidx.preference.Preference
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.action.ActionManager
import jp.hazuki.yuzubrowser.legacy.action.view.SoftButtonActionActivity

class ToolbarActionListPrerence(context: Context, attrs: AttributeSet?) : Preference(context, attrs) {
    private val mActionId: Int
    private val mActionType: Int
    private val mTitle: String?

    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.ToolbarActionListPrerence)
        mActionId = a.getInt(R.styleable.ToolbarActionListPrerence_actionId, 0)
        mActionType = a.getInt(R.styleable.ToolbarActionListPrerence_actionGroup, 0)
        mTitle = a.getString(R.styleable.ToolbarActionListPrerence_android_title)

        if (mActionId == 0)
            throw IllegalArgumentException("mToolbarId is zero")
        if (mActionType == 0)
            throw IllegalArgumentException("mActionType is zero")

        a.recycle()
    }

    override fun onClick() {
        super.onClick()
        val context = context
        val intent = Intent(context, SoftButtonActionActivity::class.java)
        if (mTitle != null) intent.putExtra(Intent.EXTRA_TITLE, mTitle)
        intent.putExtra(ActionManager.INTENT_EXTRA_ACTION_ID, mActionId)
        intent.putExtra(ActionManager.INTENT_EXTRA_ACTION_TYPE, mActionType)
        context.startActivity(intent)
    }
}
