/*
 * Copyright (C) 2026 Biwa Browser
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

package jp.hazuki.yuzubrowser.browser.security

import android.content.res.ColorStateList
import android.net.Uri
import android.net.http.SslCertificate
import android.view.View
import android.webkit.GeolocationPermissions
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import jp.hazuki.yuzubrowser.ui.extensions.decodePunyCodeUrl
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.webrtc.WebPermissionsDao
import jp.hazuki.yuzubrowser.legacy.webrtc.core.PermissionState
import jp.hazuki.yuzubrowser.legacy.webrtc.core.WebPermissions
import jp.hazuki.yuzubrowser.legacy.utils.extensions.setClipboardWithToast
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.text.DateFormat
import kotlin.coroutines.resume

/**
 * ページ情報。接続が安全か（鍵マーク）、証明書、このサイトに出した許可（カメラ・マイク・位置情報など）、題名と URL を出す。
 */
object PageInfoDialog {

    private const val ERROR_COLOR = 0xFFD93025.toInt()

    fun show(
        activity: AppCompatActivity,
        title: String?,
        url: String?,
        certificate: SslCertificate?,
        bypassedHosts: Set<String>,
        dao: WebPermissionsDao,
    ) {
        val v = View.inflate(activity, R.layout.page_info_dialog, null)
        val uri = url?.let { Uri.parse(it) }
        val scheme = uri?.scheme?.lowercase()
        val host = uri?.host?.takeIf { it.isNotEmpty() }

        // 接続の安全さ
        val icon = v.findViewById<ImageView>(R.id.securityIcon)
        val stateTitle = v.findViewById<TextView>(R.id.securityTitle)
        val stateDetail = v.findViewById<TextView>(R.id.securityDetail)
        val normalColor = stateTitle.textColors
        when {
            scheme == "https" && host != null && host in bypassedHosts -> {
                icon.setImageResource(R.drawable.ic_lock_open_white_24px)
                icon.imageTintList = ColorStateList.valueOf(ERROR_COLOR)
                stateTitle.setText(R.string.page_info_cert_error)
                stateTitle.setTextColor(ERROR_COLOR)
                stateDetail.setText(R.string.page_info_cert_error_detail)
            }
            scheme == "https" -> {
                icon.setImageResource(R.drawable.ic_lock_outline_white_24px)
                icon.imageTintList = normalColor
                stateTitle.setText(R.string.page_info_secure)
                stateDetail.setText(R.string.page_info_secure_detail)
            }
            scheme == "http" -> {
                icon.setImageResource(R.drawable.ic_lock_open_white_24px)
                icon.imageTintList = ColorStateList.valueOf(ERROR_COLOR)
                stateTitle.setText(R.string.page_info_insecure)
                stateTitle.setTextColor(ERROR_COLOR)
                stateDetail.setText(R.string.page_info_insecure_detail)
            }
            else -> {
                icon.setImageResource(R.drawable.ic_info_white_24dp)
                icon.imageTintList = normalColor
                stateTitle.setText(R.string.page_info_local)
                stateDetail.visibility = View.GONE
            }
        }

        // 証明書
        if (scheme == "https" && certificate != null) {
            v.findViewById<TextView>(R.id.certificateText).apply {
                text = certificateText(activity, certificate)
                visibility = View.VISIBLE
            }
        }

        // 題名と URL
        v.findViewById<TextView>(R.id.titleTextView).text = title
        v.findViewById<TextView>(R.id.urlTextView).apply {
            text = url?.decodePunyCodeUrl()
            setOnLongClickListener {
                if (url != null) activity.setClipboardWithToast(url)
                true
            }
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle(host ?: activity.getString(R.string.page_info))
            .setView(v)
            .setPositiveButton(android.R.string.ok, null)
            .show()

        // このサイトの許可（Web のサイトだけ）
        if (host != null && (scheme == "https" || scheme == "http")) {
            // WebView が覚えている形（小文字の名前・既定でない番号だけ付ける）に合わせる
            val port = uri.port
            val defaultPort = if (scheme == "https") 443 else 80
            val origin = "$scheme://${host.lowercase()}" + if (port > 0 && port != defaultPort) ":$port" else ""
            activity.lifecycleScope.launch {
                val saved = dao.get(host)
                val location = locationState(origin)
                if (!dialog.isShowing) return@launch
                showPermissions(activity, v, host, origin, saved, location, dao)
            }
        }
    }

    private fun certificateText(activity: AppCompatActivity, cert: SslCertificate): String {
        val to = listOf(cert.issuedTo.cName, cert.issuedTo.oName).filter { !it.isNullOrEmpty() }.distinct().joinToString(" / ")
        val by = cert.issuedBy.oName.takeUnless { it.isNullOrEmpty() } ?: cert.issuedBy.cName.orEmpty()
        val until = cert.validNotAfterDate?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(it) }.orEmpty()
        return buildString {
            append(activity.getString(R.string.page_info_cert_issued_to)).append(": ").append(to).append('\n')
            append(activity.getString(R.string.page_info_cert_issued_by)).append(": ").append(by).append('\n')
            append(activity.getString(R.string.page_info_cert_valid_until)).append(": ").append(until)
        }
    }

    private fun showPermissions(
        activity: AppCompatActivity,
        v: View,
        host: String,
        origin: String,
        saved: WebPermissions?,
        location: PermissionState,
        dao: WebPermissionsDao,
    ) {
        val rows = ArrayList<Pair<Int, PermissionState>>()
        if (saved != null) {
            rows += R.string.camera to saved.camera
            rows += R.string.mic to saved.microphone
            rows += R.string.midi_device to saved.midi
            rows += R.string.protected_media_id to saved.mediaId
        }
        rows += R.string.page_info_location to location
        val set = rows.filter { it.second != PermissionState.UNCONFIGURED }

        val section = v.findViewById<View>(R.id.permissionSection)
        val text = v.findViewById<TextView>(R.id.permissionText)
        val reset = v.findViewById<View>(R.id.permissionReset)
        section.visibility = View.VISIBLE
        if (set.isEmpty()) {
            text.setText(R.string.page_info_no_permissions)
            reset.visibility = View.GONE
            return
        }
        text.text = set.joinToString("\n") { (label, state) ->
            activity.getString(label) + ": " + activity.getString(
                if (state == PermissionState.GRANTED) R.string.allow else R.string.block
            )
        }
        reset.visibility = View.VISIBLE
        reset.setOnClickListener {
            GeolocationPermissions.getInstance().clear(origin)
            activity.lifecycleScope.launch {
                if (saved != null) dao.update(WebPermissions(host))
                text.setText(R.string.page_info_no_permissions)
                reset.visibility = View.GONE
                Toast.makeText(activity, R.string.page_info_permissions_reset, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** 位置情報は WebView が覚えている。覚えていない（毎回聞く）なら UNCONFIGURED */
    private suspend fun locationState(origin: String): PermissionState = suspendCancellableCoroutine { cont ->
        val geo = GeolocationPermissions.getInstance()
        geo.getOrigins { origins ->
            val known = origins?.any { it.toString().trimEnd('/').lowercase() == origin } == true
            if (!known) {
                cont.resume(PermissionState.UNCONFIGURED)
            } else {
                geo.getAllowed(origin) { allowed ->
                    cont.resume(if (allowed) PermissionState.GRANTED else PermissionState.DENIED)
                }
            }
        }
    }
}
