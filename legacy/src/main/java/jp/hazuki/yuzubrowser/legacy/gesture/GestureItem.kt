package jp.hazuki.yuzubrowser.legacy.gesture

import android.gesture.Gesture
import android.graphics.Bitmap
import android.os.Parcel
import android.os.Parcelable
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.ActionNameArray

class GestureItem : Parcelable {
    val id: Long
    val gesture: Gesture
    val action: Action?

    constructor(id: Long, gesture: Gesture, action: Action?) {
        this.id = id
        this.gesture = gesture
        this.action = action
    }

    constructor(source: Parcel) {
        id = source.readLong()
        @Suppress("DEPRECATION")
        gesture = source.readParcelable(Gesture::class.java.classLoader)!!
        @Suppress("DEPRECATION")
        action = source.readParcelable(Action::class.java.classLoader)
    }

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeLong(id)
        dest.writeParcelable(gesture, flags)
        dest.writeParcelable(action, flags)
    }

    fun getBitmap(width: Int, height: Int, color: Int): Bitmap {
        return gesture.toBitmap(width, height, 1, color)
    }

    /*fun getActionName(list: Array<String>, values: IntArray): String {
        return action.toString(list, values)
    }*/

    fun getActionName(array: ActionNameArray): String? {
        return action!!.toString(array)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<GestureItem> = object : Parcelable.Creator<GestureItem> {
            override fun createFromParcel(source: Parcel): GestureItem = GestureItem(source)

            override fun newArray(size: Int): Array<GestureItem?> = arrayOfNulls(size)
        }
    }
}
