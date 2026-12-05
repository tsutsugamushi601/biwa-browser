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

package jp.hazuki.yuzubrowser.legacy.settings.preference

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.SeekBar
import androidx.preference.DialogPreference
import androidx.preference.Preference
import jp.hazuki.yuzubrowser.core.utility.utils.ColorFilterUtils
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.ui.preference.YuzuPreferenceDialog
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs

class NightModePreference @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : DialogPreference(context, attrs) {

    init {
        setTitle(R.string.pref_night_mode_settings)
        setPositiveButtonText(android.R.string.ok)
        setNegativeButtonText(android.R.string.cancel)
    }

    class SettingDialog : YuzuPreferenceDialog() {
        private var temperature: SeekBar? = null
        private var brightness: SeekBar? = null

        override fun onCreateDialogView(context: Context): View? {
            val v = LayoutInflater.from(this.context).inflate(R.layout.dialog_night_mode, null)
            val temperature = v.findViewById<SeekBar>(R.id.temperatureSeekBar)
            val brightness = v.findViewById<SeekBar>(R.id.brightnessSeekBar)
            this.temperature = temperature
            this.brightness = brightness
            val preview = v.findViewById<View>(R.id.previewView)

            temperature.progress = AppPrefs.night_mode_color.get() - 3000
            brightness.progress = AppPrefs.night_mode_bright.get()

            val listener = object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    val rgb = ColorFilterUtils.colorTemperatureToRGB(temperature.progress + 3000)
                    val bright = brightness.progress / 100f
                    preview.setBackgroundColor(Color.argb(
                        0xff,
                        (rgb[0] * bright + 0.5f).toInt(),
                        (rgb[1] * bright + 0.5f).toInt(),
                        (rgb[2] * bright + 0.5f).toInt()))
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {}

                override fun onStopTrackingTouch(seekBar: SeekBar) {}
            }

            temperature.setOnSeekBarChangeListener(listener)
            brightness.setOnSeekBarChangeListener(listener)

            val rgb = ColorFilterUtils.colorTemperatureToRGB(AppPrefs.night_mode_color.get())
            val bright = AppPrefs.night_mode_bright.get() / 100f
            preview.setBackgroundColor(Color.argb(
                0xff,
                (rgb[0] * bright + 0.5f).toInt(),
                (rgb[1] * bright + 0.5f).toInt(),
                (rgb[2] * bright + 0.5f).toInt()))

            return v
        }

        override fun onDialogClosed(positiveResult: Boolean) {
            if (positiveResult) {
                AppPrefs.night_mode_color.set(temperature!!.progress + 3000)
                AppPrefs.night_mode_bright.set(brightness!!.progress)
                AppPrefs.commit(context, AppPrefs.night_mode_color, AppPrefs.night_mode_bright)
            }
        }

        companion object {
            @JvmStatic
            fun newInstance(preference: Preference): YuzuPreferenceDialog {
                return newInstance(SettingDialog(), preference)
            }
        }
    }
}
