/*
 * Copyright (C) 2017 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.tab.adapter

import android.content.Context
import jp.hazuki.yuzubrowser.legacy.tab.manager.TabManager

object TabListRecyclerAdapterFactory {
    @JvmStatic
    fun create(context: Context, list: TabManager, isHorizontal: Boolean, listener: TabListRecyclerBaseAdapter.OnRecyclerListener): TabListRecyclerBaseAdapter {
        return if (isHorizontal)
            HorizontalTabListAdapter(context, list, listener)
        else
            VerticalTabListAdapter(context, list, listener)
    }
}
