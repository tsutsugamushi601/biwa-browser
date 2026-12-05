package jp.hazuki.yuzubrowser.legacy.action.manager

import android.content.Context
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.SingleActionManager

class TabActionManager : SingleActionManager() {

    @JvmField
    val tab_up = SingleActionFile(FOLDER_NAME, TAB_UP)
    @JvmField
    val tab_down = SingleActionFile(FOLDER_NAME, TAB_DOWN)
    @JvmField
    val tab_press = SingleActionFile(FOLDER_NAME, TAB_PRESS)
    @JvmField
    val tab_lpress = SingleActionFile(FOLDER_NAME, TAB_LPRESS)

    override fun getAction(id: Int): Action {
        return when (id) {
            TAB_UP -> tab_up.action
            TAB_DOWN -> tab_down.action
            TAB_PRESS -> tab_press.action
            TAB_LPRESS -> tab_lpress.action
            else -> throw IllegalArgumentException("Unknown id:$id")
        }
    }

    companion object {
        private const val FOLDER_NAME = "action1_tab"

        //the same in attrs.xml
        const val TAB_UP = 0x0001
        const val TAB_DOWN = 0x0002
        const val TAB_PRESS = 0x0003
        const val TAB_LPRESS = 0x0004

        private var sInstance: TabActionManager? = null

        @JvmStatic
        fun getInstance(context: Context): TabActionManager {
            return sInstance ?: TabActionManager().also {
                sInstance = it
                it.load(context)
            }
        }
    }
}
