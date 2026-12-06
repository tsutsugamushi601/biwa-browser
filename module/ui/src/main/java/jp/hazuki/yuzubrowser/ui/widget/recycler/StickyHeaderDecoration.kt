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

package jp.hazuki.yuzubrowser.ui.widget.recycler

import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.max

/** 見出し（日付など）を持つ一覧のアダプター。同じ見出し ID が続く行は1つの見出しの下にまとめる。 */
interface StickyHeaderAdapter<T : RecyclerView.ViewHolder> {
    /** その行の見出しの ID。見出しが無ければ [StickyHeaderDecoration.NO_HEADER_ID]。 */
    fun getHeaderId(position: Int): Long

    fun onCreateHeaderViewHolder(parent: ViewGroup): T

    fun onBindHeaderViewHolder(viewHolder: T, position: Int)
}

/**
 * 区切りの最初の行の上に見出しを描き、いちばん上の見出しは画面の上に貼り付ける（次の見出しが来たら押し出される）。
 * 縦の [androidx.recyclerview.widget.LinearLayoutManager] 用。中身が変わったら [clearHeaderCache] を呼ぶ。
 * （以前使っていた header-decor は古い support ライブラリに依存していたので、同じ使い方で作り直した）
 */
class StickyHeaderDecoration(private val adapter: StickyHeaderAdapter<*>) : RecyclerView.ItemDecoration() {

    private val cache = HashMap<Long, RecyclerView.ViewHolder>()

    fun clearHeaderCache() = cache.clear()

    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        val position = parent.getChildAdapterPosition(view)
        outRect.set(0, 0, 0, 0)
        if (position != RecyclerView.NO_POSITION && startsSection(position)) {
            outRect.top = header(parent, position).itemView.height
        }
    }

    override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        var lastDrawn: Long? = null
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            val position = parent.getChildAdapterPosition(child)
            if (position == RecyclerView.NO_POSITION) continue
            val id = adapter.getHeaderId(position)
            if (id == NO_HEADER_ID || id == lastDrawn) continue
            // いちばん上に見えている行の見出し（貼り付け）か、新しい区切りの見出しだけ描く
            if (i != 0 && !startsSection(position)) continue
            val headerView = header(parent, position).itemView
            val top = if (i == 0) stickyTop(parent, child, headerView, id) else child.top - headerView.height
            c.save()
            c.translate(child.left.toFloat(), top.toFloat())
            headerView.draw(c)
            c.restore()
            lastDrawn = id
        }
    }

    private fun startsSection(position: Int): Boolean {
        val id = adapter.getHeaderId(position)
        return id != NO_HEADER_ID && (position == 0 || adapter.getHeaderId(position - 1) != id)
    }

    /** 上に貼り付ける見出しの位置。次の区切りの見出しが近づいたら、その分だけ上へ押し出す。 */
    private fun stickyTop(parent: RecyclerView, child: View, headerView: View, id: Long): Int {
        val height = headerView.height
        var top = max(parent.paddingTop, child.top - height)
        for (i in 1 until parent.childCount) {
            val next = parent.getChildAt(i)
            val position = parent.getChildAdapterPosition(next)
            if (position == RecyclerView.NO_POSITION || adapter.getHeaderId(position) == id) continue
            val nextHeaderTop = next.top - header(parent, position).itemView.height
            if (nextHeaderTop < top + height) top = nextHeaderTop - height
            break
        }
        return top
    }

    @Suppress("UNCHECKED_CAST")
    private fun header(parent: RecyclerView, position: Int): RecyclerView.ViewHolder {
        val id = adapter.getHeaderId(position)
        cache[id]?.let { return it }
        val a = adapter as StickyHeaderAdapter<RecyclerView.ViewHolder>
        val holder = a.onCreateHeaderViewHolder(parent)
        a.onBindHeaderViewHolder(holder, position)
        val view = holder.itemView
        val lp = view.layoutParams ?: ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        val widthSpec = View.MeasureSpec.makeMeasureSpec(parent.width, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(parent.height, View.MeasureSpec.UNSPECIFIED)
        view.measure(
            ViewGroup.getChildMeasureSpec(widthSpec, parent.paddingLeft + parent.paddingRight, lp.width),
            ViewGroup.getChildMeasureSpec(heightSpec, parent.paddingTop + parent.paddingBottom, lp.height),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        cache[id] = holder
        return holder
    }

    companion object {
        const val NO_HEADER_ID = -1L
    }
}
