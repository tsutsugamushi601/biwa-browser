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

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.tab.manager.TabIndexData
import jp.hazuki.yuzubrowser.legacy.tab.manager.TabManager

abstract class TabListRecyclerBaseAdapter internal constructor(
    context: Context,
    protected val tabManager: TabManager,
    private val mListener: OnRecyclerListener
) : RecyclerView.Adapter<TabListRecyclerBaseAdapter.ViewHolder>() {

    private val closeIcon: Drawable? = context.getDrawable(R.drawable.ic_close_black_24dp)
    private val pinIcon: Drawable? = context.getDrawable(R.drawable.ic_pin_24dp)
    private val mInflater: LayoutInflater = LayoutInflater.from(context)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        return onCreateViewHolder(mInflater, parent, viewType)
    }

    protected abstract fun onCreateViewHolder(inflater: LayoutInflater, parent: ViewGroup, viewType: Int): ViewHolder

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        // データ表示
        val indexData = getItem(holder.adapterPosition)
        if (indexData != null) {
            holder.indexData = indexData
            val thumbNail = indexData.thumbnail
            if (thumbNail != null) {
                holder.thumbNail.setImageBitmap(thumbNail)
            } else {
                holder.thumbNail.setImageResource(R.drawable.empty_thumbnail)
                // 保存したサムネイルは、ここで初めて裏で読む。届いた時に同じタブを出していれば差し替える
                tabManager.loadThumbnail(indexData) { bitmap ->
                    if (holder.indexData === indexData) holder.thumbNail.setImageBitmap(bitmap)
                }
            }

            holder.titleTextView.text = indexData.title

            if (indexData.isPinning) {
                holder.closeButton.setImageDrawable(pinIcon)
                holder.closeButton.isEnabled = false
            } else {
                holder.closeButton.setImageDrawable(closeIcon)
                holder.closeButton.isEnabled = true
            }
        }

        onBindViewHolder(holder, indexData!!)
    }

    private fun onItemClicked(v: View, position: Int, data: TabIndexData?) {
        val pos = searchPosition(position, data)
        if (pos < 0) return
        mListener.onRecyclerItemClicked(v, pos)
    }

    private fun onCloseClicked(v: View, position: Int, data: TabIndexData?) {
        val pos = searchPosition(position, data)
        if (pos < 0) return
        mListener.onCloseButtonClicked(v, pos)
    }

    private fun onHistoryClicked(v: View, position: Int, data: TabIndexData?) {
        val pos = searchPosition(position, data)
        if (pos < 0) return
        mListener.onHistoryButtonClicked(v, pos)
    }

    @SuppressLint("NotifyDataSetChanged")
    protected fun searchPosition(position: Int, item: TabIndexData?): Int {
        if (position < 0 || position >= itemCount || getItem(position)!! != item) {
            if (position > 0 && getItem(position - 1)!! == item)
                return position - 1

            val newPosition = tabManager.indexOf(item!!.id)
            if (newPosition < 0) notifyDataSetChanged()
            return newPosition
        }
        return position
    }

    protected abstract fun onBindViewHolder(holder: ViewHolder, indexData: TabIndexData)

    override fun getItemCount(): Int {
        return tabManager.size()
    }

    fun getItem(pos: Int): TabIndexData? {
        return tabManager.getIndexData(pos)
    }

    interface OnRecyclerListener {
        fun onRecyclerItemClicked(v: View, position: Int)

        fun onCloseButtonClicked(v: View, position: Int)

        fun onHistoryButtonClicked(v: View, position: Int)
    }

    @SuppressLint("ClickableViewAccessibility")
    class ViewHolder(itemView: View, adapter: TabListRecyclerBaseAdapter) : RecyclerView.ViewHolder(itemView) {
        var indexData: TabIndexData? = null
        internal val thumbNail: ImageView = itemView.findViewById(R.id.thumbNailImageView)
        internal val titleTextView: TextView = itemView.findViewById(R.id.titleTextView)
        internal val urlTextView: TextView = itemView.findViewById(R.id.urlTextView)
        internal val disable: View = itemView.findViewById(R.id.disable)
        internal val closeButton: ImageButton = itemView.findViewById(R.id.closeImageButton)
        internal val historyButton: View = itemView.findViewById(R.id.tabHistoryImageButton)

        init {
            itemView.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> thumbNail.colorFilter = IMAGE_FILTER
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> thumbNail.colorFilter = null
                }
                false
            }

            itemView.setOnClickListener { v -> adapter.onItemClicked(v, adapterPosition, indexData) }

            closeButton.setOnClickListener { v -> adapter.onCloseClicked(v, adapterPosition, indexData) }

            historyButton.setOnClickListener { v -> adapter.onHistoryClicked(v, adapterPosition, indexData) }
        }

        val title: CharSequence
            get() = if (TextUtils.isEmpty(titleTextView.text))
                urlTextView.text
            else
                titleTextView.text
    }

    companion object {
        private val IMAGE_FILTER = PorterDuffColorFilter(0x64FFFFFF, PorterDuff.Mode.SRC_ATOP)
    }
}
