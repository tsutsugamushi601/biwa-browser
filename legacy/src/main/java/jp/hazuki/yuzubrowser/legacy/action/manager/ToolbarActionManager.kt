package jp.hazuki.yuzubrowser.legacy.action.manager

import android.content.Context
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.SoftButtonActionArrayManagerBase

class ToolbarActionManager : SoftButtonActionArrayManagerBase() {

    @JvmField
    val custombar1 = SoftButtonActionArrayFile(FOLDER_NAME, CUSTOMBAR_1)

    override fun getAction(id: Int): Action {
        return getActionArrayFile(id).getActionList((id and FIELD_NO) shr FIELD_NO_SHIFT).getAction(id)
    }

    override fun getActionArrayFile(id: Int): SoftButtonActionArrayFile {
        return when (id and FIELD_ID) {
            CUSTOMBAR_1 -> custombar1
            else -> throw IllegalArgumentException("Unknown id:$id")
        }
    }

    override fun makeActionIdFromPosition(id: Int, position: Int): Int {
        return id or (position shl FIELD_NO_SHIFT)
    }

    companion object {
        private const val FOLDER_NAME = "action1_custombar"

        //the same in attrs.xml
        const val FIELD_ID = 0xFF000000.toInt()
        const val FIELD_NO = 0x00FF0000
        const val FIELD_ID_SHIFT = 6 * 4
        const val FIELD_NO_SHIFT = 4 * 4

        const val CUSTOMBAR_1 = 0x01000000

        private var sInstance: ToolbarActionManager? = null

        @JvmStatic
        fun getInstance(context: Context): ToolbarActionManager {
            return sInstance ?: ToolbarActionManager().also {
                sInstance = it
                it.load(context)
            }
        }
    }
}
