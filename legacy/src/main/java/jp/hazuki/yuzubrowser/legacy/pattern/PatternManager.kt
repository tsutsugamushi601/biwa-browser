package jp.hazuki.yuzubrowser.legacy.pattern

import android.content.Context
import jp.hazuki.yuzubrowser.legacy.utils.matcher.AbstractPatternManager
import java.io.File

abstract class PatternManager<T : PatternChecker>(context: Context, filename: String) :
    AbstractPatternManager<T>(context, File(context.getDir(FOLDER_NAME, Context.MODE_PRIVATE), filename)) {

    companion object {
        const val TYPE_URL = 1
        private const val FOLDER_NAME = "pattern1"
    }
}
