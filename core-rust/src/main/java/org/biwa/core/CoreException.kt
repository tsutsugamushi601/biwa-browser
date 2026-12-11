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

/**
 * Rust コアが返すエラーの種類（画面での案内の出し分けに使う）。
 * 並び（ordinal）は Rust の `biwa-ffi/src/bridge/fail.rs` の `code_index` と同じにする。
 */
enum class UserFriendlyErrorCode {
    MISSING_API_KEY,
    NETWORK_OFFLINE,
    /** 証明書が正しくない・期限切れなど、安全な接続を確かめられなかった。 */
    INSECURE_CONNECTION,
    /** アドレスの形が正しくない。 */
    INVALID_URL,
    RATE_LIMITED_OR_QUOTA,
    MODEL_TIMEOUT_OR_ERROR,
    INVALID_CONFIG_JSON,
    /** ページから本文を取り出せなかった（リーダーモード・保存）。 */
    CONTENT_NOT_READABLE,
    UNSAFE_AGENT_ACTION_BLOCKED,
    /** 利用者が書いた URL パターン・正規表現が読めない。 */
    INVALID_PATTERN,
    INTERNAL_ERROR,
}

/**
 * 手書き JNI の Rust コアが投げる例外。技術的な詳しさではなく「何が起きたか」と「次に押すボタン」を持つ。
 * （UniFFI の `org.biwa.core.ffi.CoreException` と同じ形。移し終えたらこちらだけになる）
 */
sealed class CoreException(message: String) : Exception(message) {
    /** 利用者に見せるエラー。 */
    class UserFacing(
        val code: UserFriendlyErrorCode,
        val userMessage: String,
        val suggestedAction: String,
    ) : CoreException(userMessage)

    /** 取り消しで止まった。案内は出さない。 */
    class Cancelled : CoreException("cancelled")

    companion object {
        /** Rust から呼ばれる（名前と引数を変えるときは Rust の fail.rs も合わせる）。code が負なら取り消し。 */
        @JvmStatic
        fun fromNative(code: Int, message: String, action: String): CoreException =
            if (code < 0) {
                Cancelled()
            } else {
                val c = UserFriendlyErrorCode.entries.getOrElse(code) { UserFriendlyErrorCode.INTERNAL_ERROR }
                UserFacing(c, message, action)
            }
    }
}
