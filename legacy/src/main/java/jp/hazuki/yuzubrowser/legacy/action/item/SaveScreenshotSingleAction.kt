/*
 * Copyright (C) 2017-2021 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.action.item

import android.os.Parcel
import android.os.Parcelable
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import jp.hazuki.yuzubrowser.legacy.action.SingleAction
import jp.hazuki.yuzubrowser.legacy.action.view.ActionActivity
import jp.hazuki.yuzubrowser.ui.app.StartActivityInfo
import java.io.IOException

class SaveScreenshotSingleAction : SingleAction, Parcelable {
    private var mSsType = SS_TYPE_PART
    private var mFormat = FORMAT_PNG
    private var mPreview = true

    /** [SS_TYPE_ALL] (whole page) or [SS_TYPE_PART] (visible screen). */
    val type: Int
        get() = mSsType

    /** [FORMAT_PNG] or [FORMAT_JPEG]. */
    val format: Int
        get() = mFormat

    /** Show the preview screen (crop, save, share, edit) before the image leaves the browser. */
    val showPreview: Boolean
        get() = mPreview

    @Throws(IOException::class)
    constructor(id: Int, reader: JsonReader?) : super(id) {
        if (reader != null) {
            if (reader.peek() != JsonReader.Token.BEGIN_OBJECT) return
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.peek() != JsonReader.Token.NAME) return
                when (reader.nextName()) {
                    ScreenshotOptions.FIELD_TYPE ->
                        ScreenshotOptions.readInt(reader)?.let { mSsType = it } ?: reader.skipValue()
                    FIELD_NAME_SAVE_FOLDER -> {
                        // 保存先の指定は今は使わない（保存先は端末の写真フォルダ）。値を読み飛ばさないと、この後の設定が読めなくなる
                        reader.skipValue()
                    }
                    ScreenshotOptions.FIELD_FORMAT ->
                        ScreenshotOptions.readInt(reader)?.let { mFormat = it } ?: reader.skipValue()
                    ScreenshotOptions.FIELD_PREVIEW ->
                        ScreenshotOptions.readBoolean(reader)?.let { mPreview = it } ?: reader.skipValue()
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
    }

    @Throws(IOException::class)
    override fun writeIdAndData(writer: JsonWriter) {
        writer.value(id)
        writer.beginObject()
        ScreenshotOptions.write(writer, mSsType, mFormat, mPreview)
        writer.endObject()
    }

    override fun describeContents(): Int {
        return 0
    }

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(id)
        dest.writeInt(mSsType)
        dest.writeInt(mFormat)
        dest.writeInt(if (mPreview) 1 else 0)
    }

    private constructor(source: Parcel) : super(source.readInt()) {
        mSsType = source.readInt()
        mFormat = source.readInt()
        mPreview = source.readInt() != 0
    }

    override fun showSubPreference(context: ActionActivity): StartActivityInfo? {
        ScreenshotOptions.showDialog(context, mSsType == SS_TYPE_ALL, mFormat == FORMAT_JPEG, mPreview) { all, jpeg, preview ->
            mSsType = if (all) SS_TYPE_ALL else SS_TYPE_PART
            mFormat = if (jpeg) FORMAT_JPEG else FORMAT_PNG
            mPreview = preview
        }
        return null
    }

    companion object {
        private const val FIELD_NAME_SAVE_FOLDER = "1"
        const val SS_TYPE_ALL = 0
        const val SS_TYPE_PART = 1
        const val FORMAT_PNG = 0
        const val FORMAT_JPEG = 1

        @JvmField
        val CREATOR: Parcelable.Creator<SaveScreenshotSingleAction> = object : Parcelable.Creator<SaveScreenshotSingleAction> {
            override fun createFromParcel(source: Parcel): SaveScreenshotSingleAction {
                return SaveScreenshotSingleAction(source)
            }

            override fun newArray(size: Int): Array<SaveScreenshotSingleAction?> {
                return arrayOfNulls(size)
            }
        }
    }
}
