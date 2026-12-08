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

package jp.hazuki.yuzubrowser.ui.theme

import android.content.Context
import android.content.res.Resources
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.NinePatch
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.NinePatchDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.text.TextUtils
import android.view.View
import android.widget.Toast
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonReader
import jp.hazuki.yuzubrowser.core.utility.extensions.density
import jp.hazuki.yuzubrowser.core.utility.utils.ImageUtils
import jp.hazuki.yuzubrowser.ui.R
import okio.buffer
import okio.source
import java.io.File
import java.io.IOException
import java.io.PrintWriter
import java.io.StringWriter

class ThemeData private constructor() {

    @JvmField var tabBackgroundNormal: Drawable? = null
    @JvmField var tabBackgroundSelect: Drawable? = null
    @JvmField var tabTextColorNormal = 0
    @JvmField var tabTextColorLock = 0
    @JvmField var tabTextColorPin = 0
    @JvmField var tabTextColorSelect = 0
    @JvmField var tabAccentColor = 0
    @JvmField var tabDividerColor = 0
    @JvmField var scrollbarAccentColor = 0
    @JvmField var showTabDivider = false
    @JvmField var progressColor = 0
    @JvmField var progressIndeterminateColor = 0
    @JvmField var toolbarBackgroundColor = 0
    @JvmField var toolbarTextColor = 0
    @JvmField var toolbarImageColor = 0
    @JvmField var toolbarButtonBackgroundPress: ShapeDrawable? = null
    @JvmField var toolbarTextButtonBackgroundPress: ShapeDrawable? = null
    @JvmField var qcItemBackgroundColorNormal = 0
    @JvmField var qcItemBackgroundColorSelect = 0
    @JvmField var qcItemColor = 0
    @JvmField var statusBarColor = 0
    private var statusBarDarkIcon = false
    @JvmField var refreshUseDark = false
    @JvmField var lightTheme = false

    @Throws(IOException::class)
    private constructor(context: Context, folder: File) : this() {
        load(context, folder)
    }

    private fun load(context: Context, folder: File) {
        try {
            JsonReader.of(File(folder, "theme.json").source().buffer()).use { reader ->
                if (reader.peek() != JsonReader.Token.BEGIN_OBJECT) return
                reader.beginObject()

                var refreshColorDef = false

                while (reader.hasNext()) {
                    val field = reader.nextName()
                    fun named(name: String) = field.equals(name, ignoreCase = true)
                    when {
                        "lightTheme" == field -> lightTheme = getBoolean(reader)
                        named("tabBackgroundNormal") -> tabBackgroundNormal = getColorOrBitmapDrawable(context, folder, reader)
                        named("tabBackgroundSelect") -> tabBackgroundSelect = getColorOrBitmapDrawable(context, folder, reader)
                        named("tabTextColorNormal") -> reader.readColor { tabTextColorNormal = it }
                        named("tabTextColorLock") -> reader.readColor { tabTextColorLock = it }
                        named("tabTextColorPin") -> reader.readColor { tabTextColorPin = it }
                        named("tabTextColorSelect") -> reader.readColor { tabTextColorSelect = it }
                        named("tabAccentColor") -> reader.readColor { tabAccentColor = it }
                        named("tabDividerColor") -> reader.readColor { tabDividerColor = it }
                        named("scrollbarAccentColor") -> {
                            reader.readColor { scrollbarAccentColor = it }
                            // The original code had no `continue` here, so it also skipped the next value.
                            reader.skipValue()
                        }
                        named("showTabDivider") -> showTabDivider = getBoolean(reader)
                        named("progressColor") -> reader.readColor { progressColor = it }
                        named("progressIndeterminateColor") -> reader.readColor { progressIndeterminateColor = it }
                        named("toolbarBackgroundColor") -> reader.readColor { toolbarBackgroundColor = it }
                        named("toolbarTextColor") -> reader.readColor { toolbarTextColor = it }
                        named("toolbarImageColor") -> reader.readColor { toolbarImageColor = it }
                        named("toolbarButtonBackgroundPress") -> {
                            val padding = context.resources.getDimensionPixelOffset(R.dimen.dimen_theme_padding)
                            val paddingRect = Rect(padding, padding, padding, padding)
                            val textPaddingRect = Rect(padding, 0, padding, 0)
                            reader.readColor { color ->
                                toolbarButtonBackgroundPress = ShapeDrawable(RectShape()).apply {
                                    setPadding(paddingRect)
                                    paint.color = color
                                }
                                toolbarTextButtonBackgroundPress = ShapeDrawable(RectShape()).apply {
                                    setPadding(textPaddingRect)
                                    paint.color = color
                                }
                            }
                        }
                        named("qcItemBackgroundColorNormal") -> reader.readColor { qcItemBackgroundColorNormal = it }
                        named("qcItemBackgroundColorSelect") -> reader.readColor { qcItemBackgroundColorSelect = it }
                        named("qcItemColor") -> reader.readColor { qcItemColor = it }
                        named("statusBarColor") -> reader.readColor { statusBarColor = it }
                        named("pullToRefreshDark") -> {
                            refreshUseDark = getBoolean(reader)
                            refreshColorDef = true
                        }
                        named("statusBarDarkIcon") -> statusBarDarkIcon = getBoolean(reader)
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()

                toolbarImageColor = 0xFF000000.toInt() or toolbarImageColor
                if (!refreshColorDef && !refreshUseDark) {
                    refreshUseDark = isColorLight(statusBarColor) && !lightTheme
                }
            }
        } catch (e: JsonDataException) {
            val sw = StringWriter()
            val pw = PrintWriter(sw)
            e.printStackTrace(pw)
            val stackTrace = sw.toString() // stack trace as a string
            Toast.makeText(context, "Theme error:\n$stackTrace", Toast.LENGTH_SHORT).show()
            e.printStackTrace()
        }
    }

    /** Reads a color string; on a malformed number the field is left as it was. */
    private inline fun JsonReader.readColor(set: (Int) -> Unit) {
        try {
            set(java.lang.Long.decode(nextString().trim()).toInt())
        } catch (e: NumberFormatException) {
            e.printStackTrace()
        }
    }

    private fun getColorOrBitmapDrawable(context: Context, folder: File, reader: JsonReader): Drawable? {
        var value: String? = null
        var expandArea: Rect? = null
        var paddingArea: Rect? = null
        var autoScale = false
        val scaleFilter = false
        if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
            reader.beginObject()
            while (reader.hasNext()) {
                val field = reader.nextName()
                when {
                    "filename".equals(field, ignoreCase = true) -> value = reader.nextString()
                    "expandArea".equals(field, ignoreCase = true) -> {
                        if (reader.peek() != JsonReader.Token.BEGIN_ARRAY) return null
                        reader.beginArray()
                        expandArea = try {
                            Rect(reader.nextInt(), reader.nextInt(), reader.nextInt(), reader.nextInt())
                        } catch (e: JsonDataException) {
                            return null
                        }
                        if (reader.peek() != JsonReader.Token.END_ARRAY) return null
                        reader.endArray()
                    }
                    "paddingArea".equals(field, ignoreCase = true) -> {
                        if (reader.peek() != JsonReader.Token.BEGIN_ARRAY) return null
                        reader.beginArray()
                        paddingArea = try {
                            Rect(reader.nextInt(), reader.nextInt(), reader.nextInt(), reader.nextInt())
                        } catch (e: JsonDataException) {
                            return null
                        }
                        if (reader.peek() != JsonReader.Token.END_ARRAY) return null
                        reader.endArray()
                    }
                    "autoScale".equals(field, ignoreCase = true) -> autoScale = getBoolean(reader)
                    // As in the original, "scaleFilter" sets autoScale.
                    "scaleFilter".equals(field, ignoreCase = true) -> autoScale = getBoolean(reader)
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        } else {
            value = reader.nextString()
            try {
                return LayerDrawable(arrayOf(ColorDrawable(java.lang.Long.decode(value).toInt()), context.getDrawable(R.drawable.tab_background_normal)))
            } catch (e: NumberFormatException) {
                e.printStackTrace()
            }
        }
        if (value == null)
            return null

        val file = File(folder, value)
        if (file.exists()) {
            if (!value.contains(".9.")) {
                return Drawable.createFromPath(file.absolutePath)
            } else {
                var bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return null
                if (autoScale) {
                    val density = context.density
                    val matrix = Matrix()
                    matrix.setScale(density, density)
                    bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, scaleFilter)
                    expandArea?.let { scaleRect(it, density) }
                    paddingArea?.let { scaleRect(it, density) }
                }
                var chunk = bitmap.ninePatchChunk
                if (!NinePatch.isNinePatchChunk(chunk)) {
                    if (expandArea == null || paddingArea == null)
                        return null
                    else
                        chunk = ImageUtils.makeNinePatchChunk(expandArea, paddingArea)
                }
                return NinePatchDrawable(context.resources, bitmap, chunk, paddingArea ?: Rect(), null)
            }
        }
        return null
    }

    val isLightStatusBar: Boolean
        get() = isColorLight(statusBarColor)

    private fun scaleRect(rect: Rect, scale: Float) {
        rect.left = (rect.left * scale + 0.5f).toInt()
        rect.right = (rect.right * scale + 0.5f).toInt()
        rect.top = (rect.top * scale + 0.5f).toInt()
        rect.bottom = (rect.bottom * scale + 0.5f).toInt()
    }

    companion object {
        const val THEME_LIGHT = "theme://internal/light"
        /** 端末のダークモードに合わせて、ライトとダークを切り替える */
        const val THEME_SYSTEM = "theme://internal/system"

        private var sInstance: ThemeData? = null

        private var sIsLoaded = false

        private var sLoadedTheme: String? = null

        @JvmStatic
        fun isEnabled(): Boolean = sInstance != null

        //maybe null (disable theme)
        @JvmStatic
        fun getInstance(): ThemeData? = sInstance

        @JvmStatic
        fun createInstanceIfNeed(context: Context, folder: String?): ThemeData? {
            return if (!sIsLoaded || folder != sLoadedTheme || isStale(folder)) {
                createInstance(context, folder)
            } else {
                sInstance
            }
        }

        @JvmStatic
        fun createInstance(context: Context, folder: String?): ThemeData? {
            sIsLoaded = true
            if (TextUtils.isEmpty(folder)) {
                sInstance = null
                sLoadedTheme = null
            } else if (THEME_LIGHT == folder) {
                sInstance = createLightTheme(context)
                sLoadedTheme = folder
            } else if (THEME_SYSTEM == folder) {
                val night = isSystemNight()
                sInstance = if (night) null else createLightTheme(context) // null はダーク（標準）
                sLoadedTheme = folder
                sLoadedNight = night
            } else {
                val file = File(context.getExternalFilesDir("theme"), folder!!)
                if (!file.exists() || !file.isDirectory) {
                    sInstance = null
                    sLoadedTheme = null
                } else {
                    try {
                        sInstance = ThemeData(context, file)
                        sLoadedTheme = folder
                    } catch (e: IOException) {
                        e.printStackTrace()
                        sInstance = null
                        sLoadedTheme = null
                    }
                }
            }
            return sInstance
        }

        @JvmStatic
        fun isLoaded(): Boolean = sIsLoaded

        /** 端末に合わせるテーマで、読み込んだ後に端末のダークモードが切り替わった */
        @JvmStatic
        fun isStale(folder: String?): Boolean =
            folder == THEME_SYSTEM && (sLoadedTheme != THEME_SYSTEM || sLoadedNight != isSystemNight())

        /** 端末（アプリではなく）がダークモードか */
        private fun isSystemNight(): Boolean =
            Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

        private var sLoadedNight: Boolean? = null

        @JvmStatic
        fun getLoadedTheme(): String? = sLoadedTheme

        private fun getBoolean(reader: JsonReader): Boolean {
            return if (reader.peek() == JsonReader.Token.BOOLEAN) {
                reader.nextBoolean()
            } else {
                reader.nextString().trim().toBoolean()
            }
        }

        @JvmStatic
        fun isUseLightStatusBar(): Boolean {
            val instance = sInstance
            return instance != null && (instance.statusBarDarkIcon || instance.isLightStatusBar)
        }

        @JvmStatic
        fun getSystemUiVisibilityFlag(): Int {
            return if (isUseLightStatusBar()) {
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            } else {
                0
            }
        }

        @JvmStatic
        fun isColorLight(color: Int): Boolean {
            val lightness = (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255
            return lightness > 0.7
        }

        private fun createLightTheme(context: Context): ThemeData {
            val data = ThemeData()
            data.lightTheme = true

            data.tabTextColorNormal = 0xFF444444.toInt()
            data.tabTextColorLock = 0xFF00B53C.toInt()
            data.tabTextColorPin = 0xFF3B4EF9.toInt()
            data.tabTextColorSelect = 0xFF222222.toInt()
            data.showTabDivider = true

            data.toolbarBackgroundColor = 0xFFDDDDDD.toInt()
            data.toolbarTextColor = 0xFF222222.toInt()
            data.toolbarImageColor = 0xFF444444.toInt()

            data.statusBarColor = 0xFF888888.toInt()

            val padding = context.resources.getDimensionPixelOffset(R.dimen.dimen_theme_padding)
            val paddingRect = Rect(padding, padding, padding, padding)

            data.toolbarButtonBackgroundPress = ShapeDrawable(RectShape()).apply {
                setPadding(paddingRect)
                paint.color = 0xFFB5B5B5.toInt()
            }

            return data
        }
    }
}
