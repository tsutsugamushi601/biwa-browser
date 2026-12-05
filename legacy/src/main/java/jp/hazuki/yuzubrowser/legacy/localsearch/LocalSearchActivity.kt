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
import org.biwa.core.ffi.SearchHit

/** 端末内メモ検索: 「後で読む」で保存したページを、言葉（と設定があれば意味）で探す。 */
class LocalSearchActivity : ThemeActivity() {

    private lateinit var queryEditText: EditText
    private lateinit var statusTextView: TextView
    private val adapter = HitAdapter { openHit(it) }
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
        showIndexState()
    }

    private fun showIndexState() {
        lifecycleScope.launch {
            try {
                val stats = BiwaCore.get(this@LocalSearchActivity).ragStats()
                if (stats.documents == 0uL) statusTextView.setText(R.string.local_search_empty_index)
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
                adapter.submit(r.hits)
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

    private fun openHit(hit: SearchHit) {
        val time = LocalSearchIndex.readItLaterTime(hit.docId)
        val data = if (time != null) {
            (applicationContext as BrowserApplication).providerManager.readItLaterProvider.getReadUri(time)
        } else {
            Uri.parse(hit.url)
        }
        startActivity(Intent().apply {
            setClassName(this@LocalSearchActivity, Constants.activity.MAIN_BROWSER)
            action = Constants.intent.ACTION_OPEN_DEFAULT
            this.data = data
        })
        finish()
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
        }
        return super.onOptionsItemSelected(item)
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

    private class HitAdapter(private val onClick: (SearchHit) -> Unit) : RecyclerView.Adapter<HitAdapter.Holder>() {
        private var hits: List<SearchHit> = emptyList()

        @android.annotation.SuppressLint("NotifyDataSetChanged")
        fun submit(list: List<SearchHit>) {
            hits = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.local_search_item, parent, false))

        override fun getItemCount() = hits.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val hit = hits[position]
            holder.title.text = if (hit.heading.isNotEmpty()) "${hit.title} › ${hit.heading}" else hit.title
            holder.snippet.text = hit.snippet
            holder.url.text = hit.url.decodePunyCodeUrlHost()
            holder.itemView.setOnClickListener { onClick(hit) }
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
