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

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import org.biwa.core.SecretVault
import org.biwa.core.ffi.EmbeddingSettings

/**
 * 端末内メモ検索の「意味でも探す」設定（外部の埋め込み API。OpenAI 互換）。
 * API キーは SecretVault に入れ、ここには置かない。
 */
object LocalSearchPrefs {
    private const val PREFS = "biwa_local_search"
    private const val KEY_ENABLED = "embedding_enabled"
    private const val KEY_ENDPOINT = "embedding_endpoint"
    private const val KEY_MODEL = "embedding_model"
    private const val KEY_DIMENSIONS = "embedding_dimensions"
    private const val KEY_QUERY_PREFIX = "embedding_query_prefix"
    private const val KEY_DOC_PREFIX = "embedding_document_prefix"

    /** SecretVault の参照名。 */
    const val SECRET_API_KEY = "rag.embedding.api_key"

    const val DEFAULT_DIMENSIONS = 256

    data class Embedding(
        val enabled: Boolean,
        val endpoint: String,
        val model: String,
        val dimensions: Int,
        val queryPrefix: String,
        val documentPrefix: String,
    ) {
        val usable: Boolean get() = enabled && endpoint.isNotBlank() && model.isNotBlank() && dimensions > 0
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): Embedding {
        val p = prefs(context)
        return Embedding(
            enabled = p.getBoolean(KEY_ENABLED, false),
            endpoint = p.getString(KEY_ENDPOINT, "") ?: "",
            model = p.getString(KEY_MODEL, "") ?: "",
            dimensions = p.getInt(KEY_DIMENSIONS, DEFAULT_DIMENSIONS),
            queryPrefix = p.getString(KEY_QUERY_PREFIX, "") ?: "",
            documentPrefix = p.getString(KEY_DOC_PREFIX, "") ?: "",
        )
    }

    fun save(context: Context, e: Embedding) {
        prefs(context).edit {
            putBoolean(KEY_ENABLED, e.enabled)
            putString(KEY_ENDPOINT, e.endpoint.trim())
            putString(KEY_MODEL, e.model.trim())
            putInt(KEY_DIMENSIONS, e.dimensions)
            putString(KEY_QUERY_PREFIX, e.queryPrefix)
            putString(KEY_DOC_PREFIX, e.documentPrefix)
        }
    }

    /** 使える設定なら Rust に渡す形にする（鍵は SecretVault から）。使わない設定なら null。 */
    suspend fun settings(context: Context): EmbeddingSettings? {
        val e = load(context)
        if (!e.usable) return null
        val key = try {
            SecretVault.get(context).get(SECRET_API_KEY)
        } catch (ex: Exception) {
            // 鍵の保管庫が読めなくても、鍵の要らない接続先なら続けられる（要る所なら 401 で知らせが出る）
            Log.w("LocalSearch", "api key not readable", ex)
            null
        }
        return EmbeddingSettings(
            endpoint = e.endpoint,
            model = e.model,
            dimensions = e.dimensions.toUInt(),
            apiKey = key,
            queryPrefix = e.queryPrefix,
            documentPrefix = e.documentPrefix,
        )
    }
}
