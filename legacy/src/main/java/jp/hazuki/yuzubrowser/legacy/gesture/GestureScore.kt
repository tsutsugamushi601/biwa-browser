package jp.hazuki.yuzubrowser.legacy.gesture

import android.os.Parcel
import android.os.Parcelable
import jp.hazuki.yuzubrowser.legacy.action.Action

class GestureScore : Parcelable {
    @JvmField
    val score: Double
    @JvmField
    val action: Action?

    constructor(score: Double, action: Action?) {
        this.score = score
        this.action = action
    }

    constructor(source: Parcel) {
        score = source.readDouble()
        @Suppress("DEPRECATION")
        action = source.readParcelable(Action::class.java.classLoader)
    }

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeDouble(score)
        dest.writeParcelable(action, flags)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<GestureScore> = object : Parcelable.Creator<GestureScore> {
            override fun createFromParcel(source: Parcel): GestureScore = GestureScore(source)

            override fun newArray(size: Int): Array<GestureScore?> = arrayOfNulls(size)
        }
    }
}
