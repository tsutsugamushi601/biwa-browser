package jp.hazuki.yuzubrowser.legacy.action.manager

import android.content.Context
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.SingleActionManager

class WebSwipeActionManager : SingleActionManager() {

    @JvmField
    val double_up = SingleActionFile(FOLDER_NAME, SWIPE_UP)
    @JvmField
    val double_down = SingleActionFile(FOLDER_NAME, SWIPE_DOWN)
    @JvmField
    val double_left = SingleActionFile(FOLDER_NAME, SWIPE_LEFT)
    @JvmField
    val double_right = SingleActionFile(FOLDER_NAME, SWIPE_RIGHT)

    override fun getAction(id: Int): Action {
        return when (id) {
            SWIPE_UP -> double_up.action
            SWIPE_DOWN -> double_down.action
            SWIPE_LEFT -> double_left.action
            SWIPE_RIGHT -> double_right.action
            else -> throw IllegalArgumentException("Unknown id:$id")
        }
    }

    companion object {
        private const val FOLDER_NAME = "action1_webswipe"
        const val SWIPE_UP = 0x0003
        const val SWIPE_DOWN = 0x0004
        const val SWIPE_LEFT = 0x0005
        const val SWIPE_RIGHT = 0x0006
        //the same in attrs.xml

        private var sInstance: WebSwipeActionManager? = null

        @JvmStatic
        fun getInstance(context: Context): WebSwipeActionManager {
            return sInstance ?: WebSwipeActionManager().also {
                sInstance = it
                it.load(context)
            }
        }
    }
}
