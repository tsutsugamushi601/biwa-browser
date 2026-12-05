package jp.hazuki.yuzubrowser.legacy.action.manager

import android.content.Context
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.SingleActionManager

class SoftButtonActionManager : SingleActionManager() {

    @JvmField
    val btn_url_center = SoftButtonActionFile(FOLDER_NAME, BUTTON_CENTER)

    override fun getAction(id: Int): Action {
        return when (id and FIELD_BUTTON_TYPE) {
            BUTTON_CENTER -> btn_url_center.getAction(id)
            else -> throw IllegalArgumentException("Unknown id:$id")
        }
    }

    companion object {
        private const val FOLDER_NAME = "action1_btn"

        //the same in attrs.xml
        const val FIELD_BUTTON_TYPE = 0xFFF0
        const val BUTTON_CENTER = 0x0040

        private var sInstance: SoftButtonActionManager? = null

        @JvmStatic
        fun getInstance(context: Context): SoftButtonActionManager {
            return sInstance ?: SoftButtonActionManager().also {
                sInstance = it
                it.load(context)
            }
        }
    }
}
