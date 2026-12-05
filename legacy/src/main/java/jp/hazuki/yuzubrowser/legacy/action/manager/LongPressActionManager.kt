package jp.hazuki.yuzubrowser.legacy.action.manager

import android.content.Context
import android.content.SharedPreferences
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.SingleAction
import jp.hazuki.yuzubrowser.legacy.action.SingleActionManager
import jp.hazuki.yuzubrowser.legacy.action.item.CustomMenuSingleAction

class LongPressActionManager : SingleActionManager() {

    @JvmField
    val others = SingleActionFile(FOLDER_NAME, TYPE_OTHERS)
    @JvmField
    val link = SingleActionFile(FOLDER_NAME, TYPE_LINK)
    @JvmField
    val image = SingleActionFile(FOLDER_NAME, TYPE_IMAGE)
    @JvmField
    val image_link = SingleActionFile(FOLDER_NAME, TYPE_IMAGE_LINK)

    override fun getAction(id: Int): Action {
        return when (id) {
            TYPE_OTHERS -> others.action
            TYPE_LINK -> link.action
            TYPE_IMAGE -> image.action
            TYPE_IMAGE_LINK -> image_link.action
            else -> throw IllegalArgumentException("Unknown id:$id")
        }
    }

    companion object {
        private const val FOLDER_NAME = "action1_lpress"

        //the same in attrs.xml
        const val TYPE_OTHERS = 0x0001
        const val TYPE_LINK = 0x0002
        const val TYPE_IMAGE = 0x0003
        const val TYPE_IMAGE_LINK = 0x0004

        private fun customMenu(vararg ids: Int): CustomMenuSingleAction {
            val action = SingleAction.makeInstance(SingleAction.CUSTOM_MENU) as CustomMenuSingleAction
            val list = action.actionList
            for (id in ids) {
                list.add(SingleAction.makeInstance(id))
            }
            return action
        }

        @JvmStatic
        fun compat(context: Context, shared_preference: SharedPreferences) {
            val manager = getInstance(context)
            when (shared_preference.getInt("lpress_link", 1)) {
                1 -> manager.link.action.add(customMenu(
                    SingleAction.LPRESS_OPEN,
                    SingleAction.LPRESS_OPEN_NEW,
                    SingleAction.LPRESS_OPEN_BG,
                    SingleAction.LPRESS_SHARE,
                    SingleAction.LPRESS_OPEN_OTHERS,
                    SingleAction.LPRESS_COPY_URL,
                    SingleAction.LPRESS_COPY_LINK_TEXT,
                    SingleAction.LPRESS_SAVE_PAGE_AS,
                    SingleAction.LPRESS_PATTERN_MATCH))
                100 -> manager.link.action.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_NEW))
                101 -> manager.link.action.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_BG))
            }
            when (shared_preference.getInt("lpress_image", 1)) {
                1 -> manager.image.action.add(customMenu(
                    SingleAction.LPRESS_OPEN_IMAGE,
                    SingleAction.LPRESS_OPEN_IMAGE_NEW,
                    SingleAction.LPRESS_OPEN_IMAGE_BG,
                    SingleAction.LPRESS_SHARE_IMAGE_URL,
                    SingleAction.LPRESS_OPEN_IMAGE_OTHERS,
                    SingleAction.LPRESS_COPY_IMAGE_URL,
                    SingleAction.LPRESS_SAVE_IMAGE_AS,
                    SingleAction.LPRESS_GOOGLE_IMAGE_SEARCH,
                    SingleAction.LPRESS_IMAGE_RES_BLOCK,
                    SingleAction.LPRESS_PATTERN_MATCH))
                200 -> manager.image.action.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_IMAGE))
                201 -> manager.image.action.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_IMAGE_NEW))
                202 -> manager.image.action.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_IMAGE_BG))
                210 -> manager.image.action.add(SingleAction.makeInstance(SingleAction.LPRESS_SAVE_IMAGE_AS))
            }
            when (shared_preference.getInt("lpress_linkimage", 1)) {
                1 -> manager.image_link.action.add(customMenu(
                    SingleAction.LPRESS_OPEN,
                    SingleAction.LPRESS_OPEN_NEW,
                    SingleAction.LPRESS_OPEN_BG,
                    SingleAction.LPRESS_SHARE,
                    SingleAction.LPRESS_OPEN_OTHERS,
                    SingleAction.LPRESS_COPY_URL,
                    SingleAction.LPRESS_SAVE_PAGE_AS,
                    SingleAction.LPRESS_OPEN_IMAGE,
                    SingleAction.LPRESS_OPEN_IMAGE_NEW,
                    SingleAction.LPRESS_OPEN_IMAGE_BG,
                    SingleAction.LPRESS_SHARE_IMAGE_URL,
                    SingleAction.LPRESS_OPEN_IMAGE_OTHERS,
                    SingleAction.LPRESS_COPY_IMAGE_URL,
                    SingleAction.LPRESS_SAVE_IMAGE_AS,
                    SingleAction.LPRESS_GOOGLE_IMAGE_SEARCH,
                    SingleAction.LPRESS_IMAGE_RES_BLOCK,
                    SingleAction.LPRESS_PATTERN_MATCH))
                100 -> manager.image_link.action.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_NEW))
                101 -> manager.image_link.action.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_BG))
                200 -> manager.image_link.action.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_IMAGE))
                201 -> manager.image_link.action.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_IMAGE_NEW))
                202 -> manager.image_link.action.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_IMAGE_BG))
                210 -> manager.image_link.action.add(SingleAction.makeInstance(SingleAction.LPRESS_SAVE_IMAGE_AS))
            }
            manager.save(context)
        }

        private var sInstance: LongPressActionManager? = null

        @JvmStatic
        fun getInstance(context: Context): LongPressActionManager {
            return sInstance ?: LongPressActionManager().also {
                sInstance = it
                it.load(context)
            }
        }
    }
}
