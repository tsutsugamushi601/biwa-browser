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


package org.biwa.core

import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.SecureRandom

/** 暗号文の置き場（DataStore）。ファイルは files/datastore/biwa_secrets.preferences_pb */
private val Context.secretStore: DataStore<Preferences> by preferencesDataStore(name = "biwa_secrets")

/**
 * API キー・MCP トークン・DB 鍵などの秘密を、端末の中だけで暗号化して保存する。
 *
 * - 暗号: Google Tink の AEAD（AES256_GCM）。Tink の鍵束は Android Keystore の鍵（端末外へ出せない）で包んで
 *   SharedPreferences「biwa_vault_keyset」に置く。
 * - 置き場: Jetpack DataStore。中身は暗号文だけ。参照名（secret_ref）を関連データに入れるので、暗号文を
 *   別の参照名へ付け替えても復号できない。
 * - 鍵束と暗号文はバックアップの対象から外している（app の backup_settings / data_extraction_rules）。
 * - 端末の初期化・別端末への復元などで Keystore の鍵が失われたら、古い暗号文は読めないので全部消して作り直す
 *   （利用者には「もう一度入力してください」と案内する）。
 * - 値はログに出さない。設定の書き出しには参照名だけを出す（中身は出さない）。
 */
class SecretVault private constructor(private val app: Context) {

    private val aeadLock = Mutex()
    private val keyLock = Mutex()  // aeadLock とは別（getOrCreateKey の中で aead() を呼ぶため）
    @Volatile
    private var aead: Aead? = null

    /** 秘密を保存する（同じ参照名があれば上書き）。 */
    suspend fun put(ref: String, value: String) {
        val key = prefKey(ref)
        val cipher = aead().encrypt(value.toByteArray(Charsets.UTF_8), associatedData(ref))
        app.secretStore.edit { it[key] = Base64.encodeToString(cipher, Base64.NO_WRAP) }
    }

    /** 秘密を読む。無い・読めない（鍵が替わった等）ときは null。読めなかった物は消す。 */
    suspend fun get(ref: String): String? {
        val key = prefKey(ref)
        val stored = app.secretStore.data.first()[key] ?: return null
        val aead = aead()
        return try {
            val plain = aead.decrypt(Base64.decode(stored, Base64.NO_WRAP), associatedData(ref))
            String(plain, Charsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "secret '$ref' could not be decrypted; removing it")
            removeIfUnchanged(key, stored)
            null
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "secret '$ref' is corrupted; removing it")
            removeIfUnchanged(key, stored)
            null
        }
    }

    /** 読めなかった暗号文を消す。その間に put で新しい値が入っていたら消さない。 */
    private suspend fun removeIfUnchanged(key: Preferences.Key<String>, stored: String) {
        app.secretStore.edit { if (it[key] == stored) it.remove(key) }
    }

    suspend fun contains(ref: String): Boolean = app.secretStore.data.first().contains(prefKey(ref))

    suspend fun remove(ref: String) {
        val key = prefKey(ref)
        app.secretStore.edit { it.remove(key) }
    }

    /** 保存されている参照名の一覧（中身は返さない）。 */
    suspend fun refs(): Set<String> =
        app.secretStore.data.first().asMap().keys
            .map { it.name }
            .filter { it.startsWith(PREFIX) }
            .map { it.removePrefix(PREFIX) }
            .toSet()

    /**
     * 乱数の鍵（DB の暗号化など用）を取り出す。無ければ作って保存する。
     * 同じ [ref] なら毎回同じ鍵が返る（Keystore の鍵が失われたときだけ作り直しになる）。
     */
    suspend fun getOrCreateKey(ref: String, sizeBytes: Int = 32): ByteArray = keyLock.withLock {
        require(sizeBytes in 16..64) { "sizeBytes must be 16..64" }
        get(ref)?.let { encoded ->
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            if (bytes.size == sizeBytes) return@withLock bytes
        }
        val fresh = ByteArray(sizeBytes).also { SecureRandom().nextBytes(it) }
        put(ref, Base64.encodeToString(fresh, Base64.NO_WRAP))
        fresh
    }

    private suspend fun aead(): Aead {
        aead?.let { return it }
        return aeadLock.withLock {
            aead ?: withContext(Dispatchers.IO) { openAead() }.also { aead = it }
        }
    }

    private suspend fun openAead(): Aead {
        AeadConfig.register()
        return try {
            buildAead()
        } catch (e: GeneralSecurityException) {
            resetAfterKeyLoss(e)
        } catch (e: java.io.IOException) {
            resetAfterKeyLoss(e)
        }
    }

    private suspend fun resetAfterKeyLoss(cause: Exception): Aead {
        Log.w(TAG, "vault key is unusable (${cause.javaClass.simpleName}); resetting stored secrets")
        // ファイルの削除に失敗しても壊れた鍵束が残らないよう、先に中身を空にする
        app.getSharedPreferences(KEYSET_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        app.deleteSharedPreferences(KEYSET_PREFS)
        app.secretStore.edit { it.clear() }
        return buildAead()
    }

    private fun buildAead(): Aead =
        AndroidKeysetManager.Builder()
            .withSharedPref(app, KEYSET_NAME, KEYSET_PREFS)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()
            .keysetHandle
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)

    companion object {
        private const val TAG = "SecretVault"
        private const val PREFIX = "s."
        private const val KEYSET_NAME = "biwa_vault_keyset"
        private const val KEYSET_PREFS = "biwa_vault_keyset"
        private const val MASTER_KEY_URI = "android-keystore://biwa_vault_master"

        /** 参照名は英小文字・数字・「. _ -」だけ、64字まで（例: "ai.openai.api_key", "db.rag"）。 */
        private val REF_PATTERN = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")

        /** 端末内検索（RAG）の DB 鍵の参照名。 */
        const val REF_RAG_DB_KEY = "db.rag"

        @Volatile
        private var instance: SecretVault? = null

        @JvmStatic
        fun get(context: Context): SecretVault =
            instance ?: synchronized(this) {
                instance ?: SecretVault(context.applicationContext).also { instance = it }
            }

        fun isValidRef(ref: String): Boolean = REF_PATTERN.matches(ref)

        private fun prefKey(ref: String): Preferences.Key<String> {
            require(isValidRef(ref)) { "invalid secret ref" }
            return stringPreferencesKey(PREFIX + ref)
        }

        private fun associatedData(ref: String): ByteArray = "biwa-secret:v1:$ref".toByteArray(Charsets.UTF_8)
    }
}
