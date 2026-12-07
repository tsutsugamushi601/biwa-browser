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
import android.os.SystemClock
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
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
     * 最初の画面を出すまでの待ちを減らすため、重い準備を裏のスレッドで先に始める。
     * - Rust コア（広告ブロックのエンジンの読み込みを含む）
     * - WebView 本体の読み込み（androidx.webkit の startUpWebView。最初のタブを作るときに待たされにくくなる）
     */
    @OptIn(WebViewCompat.ExperimentalAsyncStartUp::class)
    private fun startUpInBackground() {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "biwa-startup") }
        executor.execute {
            try {
                BiwaCore.get(this)
            } catch (e: Throwable) {
                Log.e(TAG, "core warm-up failed", e)
            }
        }
        val started = SystemClock.elapsedRealtime()
        WebViewCompat.startUpWebView(this, WebViewStartUpConfig.Builder(executor).build(),
            object : WebViewCompat.WebViewStartUpCallback {
                override fun onSuccess(result: WebViewStartUpResult) {
                    Log.i(TAG, "WebView ready in ${SystemClock.elapsedRealtime() - started}ms " +
                        "(UI thread ${result.totalTimeInUiThreadMillis}ms)")
                    executor.shutdown()
                }
            })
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
