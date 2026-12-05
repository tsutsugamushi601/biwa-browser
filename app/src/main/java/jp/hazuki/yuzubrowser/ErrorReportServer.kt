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

import android.content.Context
import android.os.Build
import android.os.Environment
import android.util.Log
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport
import jp.hazuki.yuzubrowser.core.utility.log.IErrorReport
import jp.hazuki.yuzubrowser.core.utility.log.Logger
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.PrintWriter

class ErrorReportServer : Thread.UncaughtExceptionHandler, IErrorReport {

    private val sDefHandler: Thread.UncaughtExceptionHandler? = Thread.getDefaultUncaughtExceptionHandler()

    override fun setDetailedLogRemote(enable: Boolean) {
        setDetailedLog(enable)
    }

    override fun uncaughtException(thread: Thread, ex: Throwable) {
        if (detailedLog) writeErrorLog(ex, "UCE")
        sDefHandler!!.uncaughtException(thread, ex)
    }

    override fun printAndWriteLogRemote(e: Throwable): Boolean = printAndWriteLog(e)

    companion object {
        private const val TAG = "ErrorReportServer"
        private var detailedLog = true
        private var filesDir: File? = null

        @JvmStatic
        fun initialize(context: Context) {
            filesDir = context.getExternalFilesDir("")
            val server = ErrorReportServer()
            ErrorReport.init(server)
            Log.d("handler", server.sDefHandler!!.javaClass.name)
            Thread.setDefaultUncaughtExceptionHandler(server)
        }

        @JvmStatic
        fun setDetailedLog(enable: Boolean) {
            detailedLog = enable
        }

        @JvmStatic
        fun printAndWriteLog(e: Throwable): Boolean {
            e.printStackTrace()
            return detailedLog && writeErrorLog(e, "CE")
        }

        private fun writeErrorLog(ex: Throwable, type: String): Boolean {
            val dir = filesDir
            if (dir == null) {
                Logger.e(TAG, "filesDir is null")
                return false
            }

            if (Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED) {
                val file = File(dir, "./error_log/" + System.currentTimeMillis() + ".txt")
                file.parentFile?.mkdirs()

                try {
                    PrintWriter(FileOutputStream(file)).use { writer ->
                        writer.printf("ERROR TYPE:%s\n", type)
                        writer.printf("PACKAGE:%s\n", BuildConfig.APPLICATION_ID)
                        writer.printf("VERSION:%s (%d)\n", BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
                        writer.printf("BUILD:%s\n", BuildConfig.GIT_HASH)
                        writer.printf("BUILD TIME:%s\n", BuildConfig.BUILD_TIME)
                        writer.printf("BUILD TYPE:%s\n", BuildConfig.BUILD_TYPE)
                        writer.printf("MANUFACTURER:%s\n", Build.MANUFACTURER)
                        writer.printf("DEVICE:%s\n", Build.DEVICE)
                        writer.printf("MODEL:%s\n", Build.MODEL)
                        writer.printf("PRODUCT:%s\n", Build.PRODUCT)
                        writer.printf("SDK:%s (%d)\n", Build.VERSION.RELEASE, Build.VERSION.SDK_INT)
                        writer.println("")
                        ex.printStackTrace(writer)
                        return true
                    }
                } catch (e: IOException) {
                    e.printStackTrace()
                }
            }
            return false
        }
    }
}
