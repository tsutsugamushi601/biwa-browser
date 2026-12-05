/*
 * Copyright (C) 2017-2019 Hazuki
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package jp.hazuki.yuzubrowser.legacy.tab.manager

import android.content.Context
import android.os.Bundle
import android.os.Parcel
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport
import jp.hazuki.yuzubrowser.core.utility.utils.IOUtils
import jp.hazuki.yuzubrowser.webview.WebViewFactory
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException

class BundleDataBaseConverter(private val mFile: File, private val webViewFactory: WebViewFactory) {

    fun clear() {
        mFile.delete()
    }

    fun readList(context: Context): Boolean {
        if (!mFile.exists() || mFile.isDirectory)
            return true

        try {
            BufferedInputStream(FileInputStream(mFile)).use { input ->
                val parcel = Parcel.obtain()
                val b = IOUtils.readByte(input)
                parcel.unmarshall(b, 0, b.size)
                parcel.setDataPosition(0)
                val bundle = parcel.readBundle(Bundle::class.java.classLoader)
                    ?: throw NullPointerException()
                restoreInstanceState(context, bundle)
                parcel.recycle()
                return true
            }
        } catch (e: IOException) {
            ErrorReport.printAndWriteLog(e)
        }
        return false
    }

    @Suppress("DEPRECATION")
    private fun restoreInstanceState(context: Context, bundle: Bundle) {
        val currentNo = bundle.getInt(EXTRA_CURRENT_NO)
        val listCount = bundle.getInt(EXTRA_LIST_COUNT)
        val tabType = bundle.getSerializable(EXTRA_TAB_TYPE) as IntArray? ?: IntArray(listCount)
        val ids = bundle.getSerializable(EXTRA_TAB_ID) as LongArray? ?: LongArray(listCount)
        val parents = bundle.getSerializable(EXTRA_TAB_PARENT) as LongArray? ?: LongArray(listCount)

        val fileData = TabStorage(context, webViewFactory)
        for (i in 0 until listCount) {
            val webBundle = bundle.getBundle("TAB.W$i")
            fileData.addIndexData(TabIndexData("", "", tabType[i], ids[i], parents[i]))
            fileData.saveBundle(ids[i], webBundle)
        }
        fileData.saveIndexData()
        fileData.saveCurrentTab(currentNo)
    }

    companion object {
        private const val EXTRA_CURRENT_NO = "TAB.E0"
        private const val EXTRA_LIST_COUNT = "TAB.E1"
        private const val EXTRA_TAB_TYPE = "TAB.E2"
        private const val EXTRA_TAB_ID = "TAB.E3"
        private const val EXTRA_TAB_PARENT = "TAB.E4"
    }
}
