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

package jp.hazuki.yuzubrowser.legacy.localsearch

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import jp.hazuki.yuzubrowser.legacy.Constants
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.ui.BrowserApplication
import jp.hazuki.yuzubrowser.ui.app.ThemeActivity
import jp.hazuki.yuzubrowser.ui.extensions.decodePunyCodeUrlHost
import jp.hazuki.yuzubrowser.ui.widget.recycler.DividerItemDecoration
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.biwa.core.BiwaCore
import org.biwa.core.SecretVault
import org.biwa.core.ffi.CoreException
import org.biwa.core.ffi.RagDocument
import org.biwa.core.ffi.SearchHit
import java.util.Date

/**
 * 端末内メモ検索: 「後で読む」で保存したページを、言葉（と設定があれば意味）で探す。
 * 何も探していないときは保存したページの一覧を出し、長押しで検索から外せる。
 */
class LocalSearchActivity : ThemeActivity() {

    private lateinit var queryEditText: EditText
    private lateinit var statusTextView: TextView
    private val adapter = RowAdapter(onClick = { openRow(it) }, onLongClick = { confirmRemove(it) })
    private var searchJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_local_search)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        setTitle(R.string.local_search)

        queryEditText = findViewById(R.id.queryEditText)
        statusTextView = findViewById(R.id.statusTextView)
        findViewById<RecyclerView>(R.id.recyclerView).apply {
            layoutManager = LinearLayoutManager(this@LocalSearchActivity)
            addItemDecoration(DividerItemDecoration(this@LocalSearchActivity))
            adapter = this@LocalSearchActivity.adapter
        }
        queryEditText.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                search(queryEditText.text.toString())
                true
            } else {
                false
            }
        }
        // 検索の語を消したら、保存したページの一覧に戻る
        queryEditText.doAfterTextChanged { if (it.isNullOrBlank()) showDocuments() }
        showDocuments()
    }

    /** 保存したページの一覧と、索引の状態を出す。 */
    private fun showDocuments() {
        searchJob?.cancel()
        searchJob = lifecycleScope.launch {
            try {
                val core = BiwaCore.get(this@LocalSearchActivity)
                val stats = core.ragStats()
                val docs = core.ragDocuments()
                adapter.submit(docs.map { Row.Doc(it) })
                statusTextView.text = if (stats.documents == 0uL) {
                    getString(R.string.local_search_empty_index)
                } else {
                    getString(
                        R.string.local_search_saved_pages,
                        stats.documents.toInt(), stats.embeddedChunks.toInt(), stats.chunks.toInt(),
                    )
                }
            } catch (e: CoreException) {
                statusTextView.text = (e as? CoreException.UserFacing)?.userMessage ?: ""
            }
        }
    }

    private fun search(query: String) {
        if (query.isBlank()) return
        hideKeyboard()
        searchJob?.cancel()
        statusTextView.setText(R.string.local_search_searching)
        searchJob = lifecycleScope.launch {
            try {
                val settings = LocalSearchPrefs.settings(this@LocalSearchActivity)
                val r = BiwaCore.get(this@LocalSearchActivity).hybridSearch(query, null, settings, 30u, 0f)
                adapter.submit(r.hits.map { Row.Hit(it) })
                val summary = if (r.hits.isEmpty()) {
                    getString(R.string.local_search_no_results)
                } else {
                    val mode = getString(if (r.usedVector) R.string.local_search_mode_hybrid else R.string.local_search_mode_keyword)
                    getString(R.string.local_search_results, r.hits.size, mode)
                }
                statusTextView.text = r.notice?.let { "$summary\n$it" } ?: summary
            } catch (e: CoreException) {
                // 取り消し（次の検索に置き換わった）なら何も出さない
                if (e is CoreException.UserFacing) statusTextView.text = e.userMessage
            }
        }
    }

    private fun openRow(row: Row) {
        val time = LocalSearchIndex.readItLaterTime(row.docId)
        val data = if (time != null) {
            (applicationContext as BrowserApplication).providerManager.readItLaterProvider.getReadUri(time)
        } else {
            Uri.parse(row.url)
        }
        startActivity(Intent().apply {
            setClassName(this@LocalSearchActivity, Constants.activity.MAIN_BROWSER)
            action = Constants.intent.ACTION_OPEN_DEFAULT
            this.data = data
        })
        finish()
    }

    /** 長押し: 開くか、検索から外すか（「後で読む」の保存は残す）。 */
    private fun confirmRemove(row: Row) {
        AlertDialog.Builder(this)
            .setTitle(row.title)
            .setItems(arrayOf(getString(R.string.local_search_open), getString(R.string.local_search_remove))) { _, which ->
                if (which == 0) {
                    openRow(row)
                } else {
                    AlertDialog.Builder(this)
                        .setMessage(getString(R.string.local_search_remove_confirm, row.title))
                        .setPositiveButton(R.string.local_search_remove) { _, _ -> remove(row) }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            }
            .show()
    }

    private fun remove(row: Row) {
        lifecycleScope.launch {
            try {
                BiwaCore.get(this@LocalSearchActivity).ragDeleteDocument(row.docId)
                adapter.remove(row.docId)
                Toast.makeText(this@LocalSearchActivity, R.string.local_search_removed, Toast.LENGTH_SHORT).show()
                if (queryEditText.text.isNullOrBlank()) showDocuments()
            } catch (e: CoreException) {
                showError(e)
            }
        }
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(queryEditText.windowToken, 0)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.local_search, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> {
                finish()
                return true
            }
            R.id.embeddingSettings -> {
                showEmbeddingSettings()
                return true
            }
            R.id.synonyms -> {
                showSynonyms()
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    // ---- 言い換え（同義語）----

    private fun showSynonyms() {
        lifecycleScope.launch {
            val core = BiwaCore.get(this@LocalSearchActivity)
            val current = try {
                core.ragSynonymsText()
            } catch (e: CoreException) {
                showError(e)
                return@launch
            }
            if (isFinishing || isDestroyed) return@launch
            val view = layoutInflater.inflate(R.layout.dialog_local_search_synonyms, null)
            val edit = view.findViewById<EditText>(R.id.synonymsEditText)
            edit.setText(current)
            val dialog = AlertDialog.Builder(this@LocalSearchActivity)
                .setTitle(R.string.local_search_synonyms)
                .setView(view)
                .setPositiveButton(android.R.string.ok) { _, _ -> saveSynonyms(edit.text.toString()) }
                .setNeutralButton(R.string.local_search_synonyms_reset, null)
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            // 「初めの内容」は欄を書き換えるだけ（保存は OK を押したとき）
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                edit.setText(core.ragDefaultSynonymsText())
            }
        }
    }

    private fun saveSynonyms(text: String) {
        lifecycleScope.launch {
            try {
                val r = BiwaCore.get(this@LocalSearchActivity).ragSetSynonymsText(text)
                val saved = getString(R.string.local_search_synonyms_saved, r.groups.toInt())
                if (r.skipped.isEmpty()) {
                    Toast.makeText(this@LocalSearchActivity, saved, Toast.LENGTH_SHORT).show()
                } else if (!isFinishing && !isDestroyed) {
                    AlertDialog.Builder(this@LocalSearchActivity)
                        .setTitle(saved)
                        .setMessage(getString(R.string.local_search_synonyms_skipped, r.skipped.joinToString("\n")))
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            } catch (e: CoreException) {
                showError(e)
            }
        }
    }

    // ---- 意味でも探す設定 ----

    private fun showEmbeddingSettings() {
        val view = layoutInflater.inflate(R.layout.dialog_embedding_settings, null)
        val enabled = view.findViewById<SwitchCompat>(R.id.enabledSwitch)
        val endpoint = view.findViewById<EditText>(R.id.endpointEditText)
        val model = view.findViewById<EditText>(R.id.modelEditText)
        val dims = view.findViewById<EditText>(R.id.dimensionsEditText)
        val apiKey = view.findViewById<EditText>(R.id.apiKeyEditText)
        val queryPrefix = view.findViewById<EditText>(R.id.queryPrefixEditText)
        val docPrefix = view.findViewById<EditText>(R.id.documentPrefixEditText)

        val cur = LocalSearchPrefs.load(this)
        enabled.isChecked = cur.enabled
        endpoint.setText(cur.endpoint)
        model.setText(cur.model)
        dims.setText(cur.dimensions.toString())
        queryPrefix.setText(cur.queryPrefix)
        docPrefix.setText(cur.documentPrefix)

        AlertDialog.Builder(this)
            .setTitle(R.string.local_search_embedding_settings)
            .setView(view)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val next = LocalSearchPrefs.Embedding(
                    enabled = enabled.isChecked,
                    endpoint = endpoint.text.toString().trim(),
                    model = model.text.toString().trim(),
                    dimensions = dims.text.toString().trim().toIntOrNull()?.takeIf { it > 0 }
                        ?: LocalSearchPrefs.DEFAULT_DIMENSIONS,
                    queryPrefix = queryPrefix.text.toString(),
                    documentPrefix = docPrefix.text.toString(),
                )
                val key = apiKey.text.toString().trim()
                LocalSearchPrefs.save(this, next)
                lifecycleScope.launch {
                    try {
                        if (key.isNotEmpty()) SecretVault.get(this@LocalSearchActivity).put(LocalSearchPrefs.SECRET_API_KEY, key)
                    } catch (e: Exception) {
                        // 鍵の保存に失敗しても、鍵の要らない接続先なら続けられる
                        android.util.Log.w("LocalSearch", "api key not saved", e)
                    }
                    if (next.usable) prepareEmbeddings(next)
                }
            }
            .setNeutralButton(R.string.local_search_embedding_delete_key) { _, _ ->
                lifecycleScope.launch {
                    val done = try {
                        SecretVault.get(this@LocalSearchActivity).remove(LocalSearchPrefs.SECRET_API_KEY)
                        true
                    } catch (e: Exception) {
                        android.util.Log.w("LocalSearch", "api key not deleted", e)
                        false
                    }
                    Toast.makeText(
                        this@LocalSearchActivity,
                        if (done) R.string.local_search_key_deleted else R.string.failed,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 保存済みのページに埋め込みを付ける。モデルが前と違えば、作り直すか尋ねる。 */
    private suspend fun prepareEmbeddings(e: LocalSearchPrefs.Embedding) {
        val core = BiwaCore.get(this)
        try {
            val stored = core.ragStats().vectorModel
            val current = LocalSearchPrefs.settings(this)?.let { core.embeddingModelKey(it) }
            if (isFinishing || isDestroyed) return
            if (stored != null && current != null && stored != current) {
                AlertDialog.Builder(this)
                    .setMessage(R.string.local_search_embedding_model_changed)
                    .setPositiveButton(R.string.local_search_rebuild) { _, _ ->
                        lifecycleScope.launch {
                            try {
                                core.ragResetVectors()
                                embedAll()
                            } catch (ex: CoreException) {
                                showError(ex)
                            }
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                return
            }
            embedAll()
        } catch (ex: CoreException) {
            showError(ex)
        }
    }

    private fun showError(e: CoreException) {
        if (e is CoreException.UserFacing) statusTextView.text = e.userMessage
    }

    private suspend fun embedAll() {
        val settings = LocalSearchPrefs.settings(this) ?: return
        statusTextView.setText(R.string.local_search_embedding_preparing)
        val n = BiwaCore.get(this).ragEmbedMissing(settings, MAX_EMBED_PER_RUN)
        statusTextView.text = getString(R.string.local_search_embedding_prepared, n.toInt())
    }

    /** 一覧の1行: 検索の当たりか、保存したページ。 */
    private sealed class Row {
        abstract val docId: String
        abstract val url: String
        abstract val title: String

        class Hit(val hit: SearchHit) : Row() {
            override val docId get() = hit.docId
            override val url get() = hit.url
            override val title get() = hit.title
        }

        class Doc(val doc: RagDocument) : Row() {
            override val docId get() = doc.docId
            override val url get() = doc.url
            override val title get() = doc.title.ifEmpty { doc.url }
        }
    }

    private class RowAdapter(
        private val onClick: (Row) -> Unit,
        private val onLongClick: (Row) -> Unit,
    ) : RecyclerView.Adapter<RowAdapter.Holder>() {
        private var rows: List<Row> = emptyList()

        @android.annotation.SuppressLint("NotifyDataSetChanged")
        fun submit(list: List<Row>) {
            rows = list
            notifyDataSetChanged()
        }

        fun remove(docId: String) {
            val i = rows.indexOfFirst { it.docId == docId }
            if (i < 0) return
            rows = rows.filterNot { it.docId == docId }
            notifyItemRemoved(i)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.local_search_item, parent, false))

        override fun getItemCount() = rows.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = rows[position]
            when (row) {
                is Row.Hit -> {
                    val hit = row.hit
                    holder.title.text = if (hit.heading.isNotEmpty()) "${hit.title} › ${hit.heading}" else hit.title
                    holder.snippet.text = hit.snippet
                }
                is Row.Doc -> {
                    val context = holder.itemView.context
                    val date = DateFormat.getMediumDateFormat(context).format(Date(row.doc.updatedAtMs))
                    holder.title.text = row.title
                    holder.snippet.text = context.getString(R.string.local_search_saved_page_info, date, row.doc.chars.toInt())
                }
            }
            holder.url.text = row.url.decodePunyCodeUrlHost()
            holder.itemView.setOnClickListener { onClick(row) }
            holder.itemView.setOnLongClickListener {
                onLongClick(row)
                true
            }
        }

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val title: TextView = view.findViewById(R.id.titleTextView)
            val snippet: TextView = view.findViewById(R.id.snippetTextView)
            val url: TextView = view.findViewById(R.id.urlTextView)
        }
    }

    companion object {
        /** 1回の準備で埋め込む上限（多すぎると通信が長くなる）。 */
        private const val MAX_EMBED_PER_RUN = 5000u
    }
}
