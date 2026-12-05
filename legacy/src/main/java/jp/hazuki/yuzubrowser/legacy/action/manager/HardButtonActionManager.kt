package jp.hazuki.yuzubrowser.legacy.action.manager

import android.content.Context
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.SingleActionManager

class HardButtonActionManager : SingleActionManager() {

    @JvmField
    val back_press = SingleActionFile(FOLDER_NAME, BUTTON_BACK_PRESS)
    @JvmField
    val back_lpress = SingleActionFile(FOLDER_NAME, BUTTON_BACK_LPRESS)
    @JvmField
    val search_press = SingleActionFile(FOLDER_NAME, BUTTON_SEARCH_PRESS)
    @JvmField
    val volume_up = SingleActionFile(FOLDER_NAME, BUTTON_VOLUME_UP)
    @JvmField
    val volume_down = SingleActionFile(FOLDER_NAME, BUTTON_VOLUME_DOWN)
    @JvmField
    val camera_press = SingleActionFile(FOLDER_NAME, BUTTON_CAMERA_PRESS)

    override fun getAction(id: Int): Action {
        return when (id) {
            BUTTON_BACK_PRESS -> back_press.action
            BUTTON_BACK_LPRESS -> back_lpress.action
            BUTTON_SEARCH_PRESS -> search_press.action
            BUTTON_VOLUME_UP -> volume_up.action
            BUTTON_VOLUME_DOWN -> volume_down.action
            BUTTON_CAMERA_PRESS -> camera_press.action
            else -> throw IllegalArgumentException("Unknown id:$id")
        }
    }

    companion object {
        private const val FOLDER_NAME = "action1_hbtn"

        //the same in attrs.xml
        private const val BUTTON_BACK_PRESS = 0x01000000
        private const val BUTTON_BACK_LPRESS = 0x02000000
        private const val BUTTON_SEARCH_PRESS = 0x03000000
        private const val BUTTON_VOLUME_UP = 0x04000000
        private const val BUTTON_VOLUME_DOWN = 0x05000000
        private const val BUTTON_CAMERA_PRESS = 0x06000000

        private var sInstance: HardButtonActionManager? = null

        @JvmStatic
        fun getInstance(context: Context): HardButtonActionManager {
            return sInstance ?: HardButtonActionManager().also {
                sInstance = it
                it.load(context)
            }
        }
    }
}
