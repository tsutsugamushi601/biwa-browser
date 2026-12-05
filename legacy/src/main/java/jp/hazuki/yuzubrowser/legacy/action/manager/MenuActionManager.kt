package jp.hazuki.yuzubrowser.legacy.action.manager

import android.content.Context
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.ActionList
import jp.hazuki.yuzubrowser.legacy.action.ListActionManager

class MenuActionManager : ListActionManager() {

    @JvmField
    val browser_activity = ActionArrayFile(FOLDER_NAME, MENU_BROWSER_ACTIVITY)

    override fun addAction(id: Int, action: Action) {
        getActionList(id).add(action)
    }

    override fun getActionList(id: Int): ActionList {
        return when (id) {
            MENU_BROWSER_ACTIVITY -> browser_activity.list
            else -> throw IllegalArgumentException("Unknown id:$id")
        }
    }

    companion object {
        private const val FOLDER_NAME = "action1_menu"

        //the same in attrs.xml
        //private const val FIELD_ID = 0xFF000000
        //private const val FIELD_NO = 0x00FFFFFF
        private const val MENU_BROWSER_ACTIVITY = 0x01000000

        @JvmStatic
        fun getInstance(context: Context): MenuActionManager {
            val manager = MenuActionManager()
            manager.load(context)
            return manager
        }
    }
}
