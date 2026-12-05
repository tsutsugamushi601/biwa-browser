/*
 * Copyright (c) 2017 Hazuki
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package jp.hazuki.yuzubrowser.legacy.backup

import android.content.Context
import android.content.SharedPreferences
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import org.xmlpull.v1.XmlPullParserFactory
import java.io.IOException
import java.io.InputStream
import java.util.Locale

class PrefXmlParser(context: Context, name: String) {
    private val pref: SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    @Throws(XmlPullParserException::class, IOException::class)
    fun load(inputStream: InputStream) {
        val parser = createParser()
        parser.setInput(inputStream, "UTF-8")
        val e = pref.edit()

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG) {
                startTag(e, parser.name.lowercase(Locale.getDefault()), parser)
            }
            eventType = parser.next()
        }
        e.apply()
    }

    @Throws(IOException::class, XmlPullParserException::class)
    private fun startTag(e: SharedPreferences.Editor, tag: String, parser: XmlPullParser) {
        // 数の読み方は Java 版と同じ（Integer.valueOf など）にそろえる
        when (tag) {
            "int" -> e.putInt(parser.getAttributeValue(null, "name"), java.lang.Integer.valueOf(parser.getAttributeValue(null, "value")))
            "long" -> e.putLong(parser.getAttributeValue(null, "name"), java.lang.Long.valueOf(parser.getAttributeValue(null, "value")))
            "float" -> e.putFloat(parser.getAttributeValue(null, "name"), java.lang.Float.valueOf(parser.getAttributeValue(null, "value")))
            "boolean" -> e.putBoolean(parser.getAttributeValue(null, "name"), java.lang.Boolean.valueOf(parser.getAttributeValue(null, "value")))
            "string" -> e.putString(parser.getAttributeValue(null, "name"), parser.nextText())
        }
    }

    @Throws(XmlPullParserException::class)
    private fun createParser(): XmlPullParser {
        val factory = XmlPullParserFactory.newInstance()
        factory.isValidating = false
        factory.isNamespaceAware = true
        return factory.newPullParser()
    }
}
