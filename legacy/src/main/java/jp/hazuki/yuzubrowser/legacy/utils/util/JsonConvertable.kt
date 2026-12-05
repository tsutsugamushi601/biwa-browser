package jp.hazuki.yuzubrowser.legacy.utils.util

interface JsonConvertable {
    fun toJsonString(): String?

    fun fromJsonString(str: String): Boolean
}
