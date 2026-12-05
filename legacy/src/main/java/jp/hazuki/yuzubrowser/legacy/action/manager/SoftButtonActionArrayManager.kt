package jp.hazuki.yuzubrowser.legacy.action.manager

import android.content.Context
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.SoftButtonActionArrayManagerBase

class SoftButtonActionArrayManager : SoftButtonActionArrayManagerBase() {

    @JvmField
    val btn_tab_left = SoftButtonActionArrayFile(FOLDER_NAME, BUTTON_TAB_LEFT)
    @JvmField
    val btn_tab_right = SoftButtonActionArrayFile(FOLDER_NAME, BUTTON_TAB_RIGHT)
    @JvmField
    val btn_url_left = SoftButtonActionArrayFile(FOLDER_NAME, BUTTON_URL_LEFT)
    @JvmField
    val btn_url_right = SoftButtonActionArrayFile(FOLDER_NAME, BUTTON_URL_RIGHT)

    override fun getAction(id: Int): Action {
        return getActionArrayFile(id).getActionList((id and FIELD_NO) shr FIELD_NO_SHIFT).getAction(id)
    }

    override fun getActionArrayFile(id: Int): SoftButtonActionArrayFile {
        return when (id and FIELD_ID) {
            BUTTON_TAB_LEFT -> btn_tab_left
            BUTTON_TAB_RIGHT -> btn_tab_right
            BUTTON_URL_LEFT -> btn_url_left
            BUTTON_URL_RIGHT -> btn_url_right
            else -> throw IllegalArgumentException("Unknown id:$id")
        }
    }

    override fun makeActionIdFromPosition(id: Int, position: Int): Int {
        return id or (position shl FIELD_NO_SHIFT)
    }

    companion object {
        private const val FOLDER_NAME = "action1_sbtn_ary"

        //the same in attrs.xml
        const val FIELD_ID = 0xFFFF0000.toInt()
        const val FIELD_NO = 0x0000FFF0
        const val FIELD_ID_SHIFT = 5 * 4
        const val FIELD_NO_SHIFT = 2 * 4

        const val BUTTON_TAB_LEFT = 0x00010000
        const val BUTTON_TAB_RIGHT = 0x00020000
        const val BUTTON_URL_LEFT = 0x00030000
        const val BUTTON_URL_RIGHT = 0x00040000

        private var sInstance: SoftButtonActionArrayManager? = null

        @JvmStatic
        fun getInstance(context: Context): SoftButtonActionArrayManager {
            return sInstance ?: SoftButtonActionArrayManager().also {
                sInstance = it
                it.load(context)
            }
        }
    }
}
