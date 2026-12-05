package jp.hazuki.yuzubrowser.legacy.action.manager

import android.content.Context
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.ActionList
import jp.hazuki.yuzubrowser.legacy.action.ListActionManager

class QuickControlActionManager : ListActionManager() {

    @JvmField
    val level1 = ActionArrayFile(FOLDER_NAME, LEVEL1)
    @JvmField
    val level2 = ActionArrayFile(FOLDER_NAME, LEVEL2)
    @JvmField
    val level3 = ActionArrayFile(FOLDER_NAME, LEVEL3)

    override fun addAction(id: Int, action: Action) {
        getActionList(id).add(action)
    }

    override fun getActionList(id: Int): ActionList {
        return when (id) {
            LEVEL1 -> level1.list
            LEVEL2 -> level2.list
            LEVEL3 -> level3.list
            else -> throw IllegalArgumentException("Unknown id:$id")
        }
    }

    companion object {
        private const val FOLDER_NAME = "action1_qc"

        private const val LEVEL1 = 0x011
        private const val LEVEL2 = 0x012
        private const val LEVEL3 = 0x013

        @JvmStatic
        fun getInstance(context: Context): QuickControlActionManager {
            val manager = QuickControlActionManager()
            manager.load(context)
            return manager
        }
    }
}
