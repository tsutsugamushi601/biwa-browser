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

/**
 * 手書きの JNI の入口（UniFFI・JNA を通さない）。
 * Rust 側は rust/crates/biwa-ffi/src/bridge/platform.rs（JNI_OnLoad でまとめて登録される）。
 */
internal object BiwaNative {
    init {
        System.loadLibrary("biwa_core")
    }

    /** OS の証明書検証器に JVM と Context を渡す。失敗すると RuntimeException。 */
    @JvmStatic
    external fun initPlatformVerifier(context: Context): Boolean
}
