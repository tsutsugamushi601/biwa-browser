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

package jp.hazuki.yuzubrowser.legacy.userjs

import android.os.Parcel
import android.os.Parcelable
import jp.hazuki.yuzubrowser.core.utility.log.Logger
import org.biwa.core.ffi.UserScriptMeta
import org.biwa.core.ffi.UserScriptRunAt

/**
 * ユーザースクリプト1本。見出し（`// ==UserScript==`）の読み取りと、どのページで動かすかの判定は
 * Rust コア（biwa-url の userscript）。
 */
class UserScript : Parcelable {

    val info: UserScriptInfo

    var name: String? = null
    var version: String? = null
    var author: String? = null
    var description: String? = null
    /** 読めた `@include` / `@match`（作った正規表現。一覧の表示用）。 */
    var include: List<String> = emptyList()
        private set
    var exclude: List<String> = emptyList()
        private set
    var isUnwrap: Boolean = false
        private set
    var runAt: RunAt = RunAt.END

    private var meta: UserScriptMeta? = null

    var id: Long
        get() = info.id
        set(id) {
            info.id = id
        }

    var data: String
        get() = info.data
        set(data) {
            info.data = data
            loadHeaderData()
        }

    val runnable: String
        get() = if (isUnwrap) {
            info.data
        } else {
            "(function() {\n${info.data}\n})()"
        }

    var isEnabled: Boolean
        get() = info.isEnabled
        set(enabled) {
            info.isEnabled = enabled
        }

    constructor() {
        info = UserScriptInfo()
    }

    constructor(id: Long, data: String, enabled: Boolean) {
        info = UserScriptInfo(id, data, enabled)
        loadHeaderData()
    }

    constructor(data: String) {
        info = UserScriptInfo(data)
        loadHeaderData()
    }

    constructor(info: UserScriptInfo) {
        this.info = info
        loadHeaderData()
    }

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeLong(info.id)
        dest.writeString(info.data)
        dest.writeInt(if (info.isEnabled) 1 else 0)
    }

    constructor(source: Parcel) {
        val id = source.readLong()
        val data = source.readString()!!
        val enabled = source.readInt() == 1
        info = UserScriptInfo(id, data, enabled)
        loadHeaderData()
    }

    /** このページで動かすか（`@exclude` に合えば動かさない。`@include` / `@match` に合えば動かす）。 */
    fun matches(url: String): Boolean = meta?.matches(url) == true

    private fun loadHeaderData() {
        meta?.close()
        val m = UserScriptMeta.parse(info.data)
        meta = m
        name = m.name()
        version = m.version()
        author = m.author()
        description = m.description()
        include = m.include()
        exclude = m.exclude()
        isUnwrap = m.unwrap()
        runAt = when (m.runAt()) {
            UserScriptRunAt.START -> RunAt.START
            UserScriptRunAt.IDLE -> RunAt.IDLE
            UserScriptRunAt.END -> RunAt.END
        }
        m.warnings().forEach { Logger.w(TAG, it) }
    }

    enum class RunAt {
        START,
        END,
        IDLE
    }

    companion object {
        private const val TAG = "UserScript"

        @JvmField
        val CREATOR: Parcelable.Creator<UserScript> = object : Parcelable.Creator<UserScript> {
            override fun createFromParcel(source: Parcel): UserScript = UserScript(source)

            override fun newArray(size: Int): Array<UserScript?> = arrayOfNulls(size)
        }
    }
}
