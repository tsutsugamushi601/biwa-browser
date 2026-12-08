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

package jp.hazuki.yuzubrowser

import jp.hazuki.yuzubrowser.core.probe.BiwaProbe
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import androidx.webkit.ProcessGlobalConfig
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.squareup.moshi.Moshi
import dagger.hilt.android.HiltAndroidApp
import jp.hazuki.yuzubrowser.adblock.registerAdBlockNotification
import jp.hazuki.yuzubrowser.adblock.repository.abp.AbpDatabase
import jp.hazuki.yuzubrowser.core.InternalUrlMigration
import jp.hazuki.yuzubrowser.core.utility.log.Logger
import jp.hazuki.yuzubrowser.core.utility.utils.createLanguageConfig
import jp.hazuki.yuzubrowser.download.registerDownloadNotification
import jp.hazuki.yuzubrowser.legacy.settings.data.AppData
import jp.hazuki.yuzubrowser.provider.ProviderManager
import jp.hazuki.yuzubrowser.ui.BrowserApplication
import jp.hazuki.yuzubrowser.ui.app.EdgeToEdgeSupport
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import jp.hazuki.yuzubrowser.webview.WebViewWarmup
import org.biwa.core.BiwaCore
import java.util.concurrent.Executors
import javax.inject.Inject

@HiltAndroidApp
class YuzuBrowserApplication : Application(), BrowserApplication {

    override val applicationId = BuildConfig.APPLICATION_ID
    override val permissionAppSignature = PERMISSION_MYAPP_SIGNATURE
    override val browserState = BrowserStateImpl()
    override val providerManager = ProviderManager()
    override val context: Context
        get() = this

    @Inject
    override lateinit var moshi: Moshi

    @Inject
    lateinit var abpDatabase: AbpDatabase

    override fun onCreate() {
        // 実機テスト・速度の調査用の記録係（デバッグ版で log.tag.BiwaProbe=DEBUG のときだけ）
        BiwaProbe.startIfRequested(BuildConfig.DEBUG)
        val probeStart = System.nanoTime()
        // WebView の API を1つでも呼ぶ前に（ここより前に WebView に触らないこと）
        configureWebViewProcess()
        // WebView の読み込みの1回目（画面のスレッドを使わない分）。最初のタブが WebView を作る前に
        // 終わっていてほしいので、ほかの準備より先に裏で始める。残りは BrowserActivity が最初の画面の後に流す
        WebViewWarmup.beforeFirstFrame(this)
        // 元の Yuzu の内部アドレス yuzu: を biwa: に移す（Room などがデータベースを開く前に）
        InternalUrlMigration.runIfNeeded(this)
        super.onCreate()
        EdgeToEdgeSupport.register(this)
        registerDownloadNotification()
        registerAdBlockNotification()

        Logger.d(TAG, "onCreate()")
        browserState.isNeedLoad = false
        ErrorReportServer.initialize(this)
        AppData.init(this, moshi, abpDatabase)
        ErrorReportServer.setDetailedLog(AppPrefs.detailed_log.get())
        Logger.isDebug = BuildConfig.DEBUG
        startUpInBackground()
        BiwaProbe.record("app.onCreate", System.nanoTime() - probeStart)
    }

    /**
     * WebView の初期化のうち画面のスレッドで要る分を、1つの長い塊ではなく短い塊に分けて流してもらう
     * （設計資料「WebView・Kotlin・Rust 高速化」5.1。画面が固まる時間と ANR の恐れを減らす。
     * 全体の時間はわずかに延びるが、[startUpInBackground] で裏で先に始めて隠す）。
     * 対応していない WebView・すでに WebView が読み込まれた後では何もしない。
     */
    @OptIn(WebViewCompat.ExperimentalAsyncStartUp::class)
    private fun configureWebViewProcess() {
        try {
            if (!WebViewFeature.isStartupFeatureSupported(
                    this, WebViewFeature.STARTUP_FEATURE_SET_UI_THREAD_STARTUP_MODE_V2)) return
            ProcessGlobalConfig.apply(ProcessGlobalConfig().setUiThreadStartupModeV2(
                this, ProcessGlobalConfig.UI_THREAD_STARTUP_MODE_ASYNC_WITHOUT_MULTI_PROCESS_STARTUP))
        } catch (e: RuntimeException) {
            // 2回目の呼び出し・読み込み済みなど。ふつうの起動のまま続ける
            Log.w(TAG, "WebView startup mode not applied", e)
        }
    }

    /**
     * 最初の画面を出すまでの待ちを減らすため、重い準備を裏のスレッドで先に始める。
     * - Rust コア（広告ブロックのエンジンの読み込みを含む）
     * （WebView 本体の読み込みは onCreate の始めに [WebViewWarmup] が別に始める）
     */
    private fun startUpInBackground() {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "biwa-startup") }
        executor.execute {
            try {
                BiwaCore.get(this)
            } catch (e: Throwable) {
                Log.e(TAG, "core warm-up failed", e)
            }
        }
        executor.shutdown()
    }

    override fun attachBaseContext(base: Context) {
        val lang = AppPrefs.language.get()
        val context = if (lang != "") {
            val config = base.createLanguageConfig(lang)
            ContextCompat(base.createConfigurationContext(config), base)
        } else {
            base
        }

        super.attachBaseContext(context)
    }

    private class ContextCompat(
        configContext: Context,
        private val baseActivityContext: Context
    ) : ContextWrapper(configContext) {

        override fun getSystemService(name: String): Any? {
            return baseActivityContext.getSystemService(name)
        }

        override fun getSystemServiceName(serviceClass: Class<*>): String? {
            return baseActivityContext.getSystemServiceName(serviceClass)
        }
    }

    companion object {
        private const val TAG = "YuzuBrowserApplication"
        const val PERMISSION_MYAPP_SIGNATURE = BuildConfig.APPLICATION_ID + ".permission.myapp.signature"
        lateinit var instance: YuzuBrowserApplication

        init {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        }
    }
}
