/*
 * Copyright (C) 2017-2019 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.webrtc

import android.webkit.PermissionRequest
import jp.hazuki.yuzubrowser.core.utility.extensions.permissions
import jp.hazuki.yuzubrowser.core.utility.utils.ui
import jp.hazuki.yuzubrowser.legacy.webrtc.core.PermissionState
import jp.hazuki.yuzubrowser.legacy.webrtc.core.WebPermissions
import jp.hazuki.yuzubrowser.legacy.webrtc.core.WebRtcRequest

class WebRtcPermission(private val permissionsDao: WebPermissionsDao) {

    private val sitePermissions = hashMapOf<String, WebPermissions>()

    fun requestPermission(permissionRequest: PermissionRequest, webRtcRequest: WebRtcRequest) {
        ui {
            // 覚えるのはオリジン（https://example.com:8443 のように方式とポートまで）単位。
            // http のページは途中で書き換えられうるので、許可を覚えず毎回たずねる
            val origin = permissionRequest.origin
            val scheme = origin.scheme?.lowercase()
            if ((scheme != "https" && scheme != "http") || origin.host.isNullOrEmpty()) {
                permissionRequest.deny()
                return@ui
            }
            val host = originKey(origin)
            val remember = scheme == "https"
            val resources = permissionRequest.resources
            val permissions = permissionRequest.permissions
            val site = if (!remember) null else sitePermissions[host]
                ?: permissionsDao.get(host)?.also { sitePermissions[host] = it }

            if (site?.match(resources) == true) {
                if (webRtcRequest.requestPermissions(permissions)) {
                    permissionRequest.grant(resources)
                } else {
                    permissionRequest.deny()
                }
            } else {
                if (site == null || site.needRequest(resources)) {
                    webRtcRequest.requestPagePermission(host, resources) { resGranted ->
                        if (resGranted) {
                            ui {
                                if (webRtcRequest.requestPermissions(permissions)) {
                                    val current = if (site != null) {
                                        site.grantAll(resources)
                                        site
                                    } else {
                                        val new = WebPermissions(host, resources)
                                        if (remember) sitePermissions[host] = new
                                        new
                                    }

                                    if (remember) permissionsDao.update(current)
                                    permissionRequest.grant(resources)
                                } else {
                                    permissionRequest.deny()
                                }
                            }
                        } else {
                            ui {
                                val current = if (site != null) {
                                    site.denyAll(resources)
                                    site
                                } else {
                                    val new = WebPermissions(host, resources, PermissionState.DENIED)
                                    if (remember) sitePermissions[host] = new
                                    new
                                }

                                if (remember) permissionsDao.update(current)
                                permissionRequest.deny()
                            }

                        }
                    }
                } else {
                    val result = site.resources
                    if (result.isEmpty()) {
                        permissionRequest.deny()
                    } else {
                        permissionRequest.grant(result)
                    }
                }
            }
        }
    }

    companion object {
        /** 許可を覚える鍵。方式・ホスト・（既定でなければ）ポート。 */
        fun originKey(origin: android.net.Uri): String {
            val scheme = origin.scheme!!.lowercase()
            val host = origin.host!!.lowercase()
            val port = origin.port
            val defaultPort = if (scheme == "https") 443 else 80
            return if (port == -1 || port == defaultPort) "$scheme://$host" else "$scheme://$host:$port"
        }

        var instance: WebRtcPermission? = null

        fun getInstance(webPermissionsDao: WebPermissionsDao): WebRtcPermission {
            if (instance == null) {
                instance = WebRtcPermission(webPermissionsDao)
            }
            return instance!!
        }

        fun clearCache() {
            instance?.run { sitePermissions.clear() }
        }
    }
}
