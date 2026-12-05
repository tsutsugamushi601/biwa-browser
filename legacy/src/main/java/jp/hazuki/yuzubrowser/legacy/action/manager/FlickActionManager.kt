package jp.hazuki.yuzubrowser.legacy.action.manager

import android.content.Context
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.SingleActionManager

class FlickActionManager : SingleActionManager() {

    @JvmField
    val flick_left = SingleActionFile(FOLDER_NAME, FLICK_LEFT)
    @JvmField
    val flick_right = SingleActionFile(FOLDER_NAME, FLICK_RIGHT)

    override fun getAction(id: Int): Action {
        return when (id) {
            FLICK_LEFT -> flick_left.action
            FLICK_RIGHT -> flick_right.action
            else -> throw IllegalArgumentException("Unknown id:$id")
        }
    }

    companion object {
        private const val FOLDER_NAME = "action1_flick"
        const val FLICK_LEFT = 0x01
        const val FLICK_RIGHT = 0x02
        //the same in attrs.xml

        private var sInstance: FlickActionManager? = null

        @JvmStatic
        fun getInstance(context: Context): FlickActionManager {
            return sInstance ?: FlickActionManager().also {
                sInstance = it
                it.load(context)
            }
        }
    }
}
