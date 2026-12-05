/*
 * Copyright (C) 2026 Biwa Browser contributors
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
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.action.ActionNameArray
import jp.hazuki.yuzubrowser.legacy.action.SingleAction
import jp.hazuki.yuzubrowser.legacy.action.view.ActionActivity
import jp.hazuki.yuzubrowser.ui.app.StartActivityInfo
import org.biwa.core.BiwaCore
import java.io.IOException

/**
 * AI のアクション（設定 JSON の actions の1つ）を動かす操作。ボタン・ジェスチャー・メニューに割り当てられる。
 * 保存するのはアクション ID だけ（名前は設定から引く）。
 */
class AiSingleAction : SingleAction, Parcelable {

    var actionId: String = ""
        private set

    constructor(actionId: String) : super(AI_ACTION) {
        this.actionId = actionId
    }

    @Throws(IOException::class)
    constructor(id: Int, reader: JsonReader?) : super(id) {
        if (reader != null) {
            if (reader.peek() != JsonReader.Token.BEGIN_OBJECT) {
                reader.skipValue()
                return
            }
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    FIELD_ACTION_ID -> {
                        if (reader.peek() == JsonReader.Token.STRING) actionId = reader.nextString() else reader.skipValue()
                    }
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
        writer.name(FIELD_ACTION_ID)
        writer.value(actionId)
        writer.endObject()
    }

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(id)
        dest.writeString(actionId)
    }

    private constructor(source: Parcel) : super(source.readInt()) {
        actionId = source.readString() ?: ""
    }

    override fun showMainPreference(context: ActionActivity): StartActivityInfo? = showSubPreference(context)

    /** どの AI アクションを動かすか選ぶ。 */
    override fun showSubPreference(context: ActionActivity): StartActivityInfo? {
        val actions = try {
            BiwaCore.get(context).aiSummary().actions
        } catch (e: Exception) {
            Toast.makeText(context, R.string.ai_error_generic, Toast.LENGTH_SHORT).show()
            return null
        }
        if (actions.isEmpty()) return null
        val labels = actions.map { it.label }.toTypedArray()
        val checked = actions.indexOfFirst { it.id == actionId }
        AlertDialog.Builder(context)
            .setTitle(R.string.ai_choose_action)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                actionId = actions[which].id
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        return null
    }

    override fun toString(nameArray: ActionNameArray): String? {
        val base = super.toString(nameArray) ?: return null
        val label = labelOrNull() ?: return base
        return "$base: $label"
    }

    private fun labelOrNull(): String? {
        if (actionId.isEmpty()) return null
        // 設定はアプリ全体で1つ。作り済みのときだけ引く（ここで初期化を走らせない）
        val core = BiwaCore.peek() ?: return actionId
        return try {
            core.aiActionInfo(actionId)?.label ?: actionId
        } catch (e: Exception) {
            actionId
        }
    }

    companion object {
        private const val FIELD_ACTION_ID = "0"

        @JvmField
        val CREATOR: Parcelable.Creator<AiSingleAction> = object : Parcelable.Creator<AiSingleAction> {
            override fun createFromParcel(source: Parcel): AiSingleAction = AiSingleAction(source)

            override fun newArray(size: Int): Array<AiSingleAction?> = arrayOfNulls(size)
        }
    }
}
