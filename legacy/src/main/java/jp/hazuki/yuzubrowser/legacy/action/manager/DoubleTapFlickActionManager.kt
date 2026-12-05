package jp.hazuki.yuzubrowser.legacy.action.manager

import android.content.Context
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.SingleActionManager

class DoubleTapFlickActionManager : SingleActionManager() {

    @JvmField
    val flick_left = SingleActionFile(FOLDER_NAME, FLICK_LEFT)
    @JvmField
    val flick_right = SingleActionFile(FOLDER_NAME, FLICK_RIGHT)
    @JvmField
    val flick_up = SingleActionFile(FOLDER_NAME, FLICK_UP)
    @JvmField
    val flick_down = SingleActionFile(FOLDER_NAME, FLICK_DOWN)

    override fun getAction(id: Int): Action {
        return when (id) {
            FLICK_LEFT -> flick_left.action
            FLICK_RIGHT -> flick_right.action
            FLICK_UP -> flick_up.action
            FLICK_DOWN -> flick_down.action
            else -> throw IllegalArgumentException("Unknown id:$id")
        }
    }

    companion object {
        private const val FOLDER_NAME = "action1_double_flick"
        const val FLICK_LEFT = 0x01
        const val FLICK_RIGHT = 0x02
        const val FLICK_UP = 0x03
        const val FLICK_DOWN = 0x04
        //the same in attrs.xml

        private var sInstance: DoubleTapFlickActionManager? = null

        @JvmStatic
        fun getInstance(context: Context): DoubleTapFlickActionManager {
            return sInstance ?: DoubleTapFlickActionManager().also {
                sInstance = it
                it.load(context)
            }
        }
    }
}
