/*
 * Copyright (C) 2017 Hazuki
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

package com.github.clans.fab

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.TypedArray
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Xfermode
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.drawable.shapes.OvalShape
import android.graphics.drawable.shapes.Shape
import android.os.Parcel
import android.os.Parcelable
import android.os.SystemClock
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.Animation
import android.view.animation.AnimationUtils
import androidx.appcompat.widget.AppCompatImageButton
import androidx.coordinatorlayout.widget.CoordinatorLayout
import com.google.android.material.snackbar.Snackbar
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
@CoordinatorLayout.DefaultBehavior(FloatingActionButton.Behavior::class)
open class FloatingActionButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : AppCompatImageButton(context, attrs, defStyleAttr) {

    // NOTE: mIcon・mBackgroundDrawable・mUsingElevation・mClickListener は、親クラスのコンストラクタ
    // （XML の src・elevation・onClick）から上書きメソッド経由で書かれる。初期値を既定値（null・false）の
    // ままにしておけば Kotlin もコンストラクタで書き直さないので、Java 版と同じくその値が残る。既定値以外を書かないこと。
    internal var mFabSize = 0
    internal var mShowShadow = false
    internal var mShadowColor = 0
    internal var mShadowRadius = Util.dpToPx(getContext(), 4f)
    internal var mShadowXOffset = Util.dpToPx(getContext(), 1f)
    internal var mShadowYOffset = Util.dpToPx(getContext(), 3f)

    private var mColorNormal = 0
    private var mColorPressed = 0
    private var mColorDisabled = 0
    private var mColorRipple = 0
    private var mIcon: Drawable? = null
    private var mIconSize = Util.dpToPx(getContext(), 24f)
    private var mShowAnimation: Animation? = null
    private var mHideAnimation: Animation? = null
    private var mLabelText: String? = null
    private var mClickListener: OnClickListener? = null
    private var mBackgroundDrawable: RippleDrawable? = null
    private var mUsingElevation = false
    private var mUsingElevationCompat = false

    // Progress
    private var mProgressBarEnabled = false
    private var mProgressWidth = Util.dpToPx(getContext(), 6f)
    private var mProgressColor = 0
    private var mProgressBackgroundColor = 0
    private var mShouldUpdateButtonPosition = false
    private var mOriginalX = -1f
    private var mOriginalY = -1f
    private var mButtonPositionSaved = false
    private var mProgressCircleBounds = RectF()
    private val mBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mProgressPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var mProgressIndeterminate = false
    private var mLastTimeAnimated: Long = 0
    private var mSpinSpeed = 195.0f // The amount of degrees per second
    private var mPausedTimeWithoutGrowing: Long = 0
    private var mTimeStartGrowing = 0.0
    private var mBarGrowingFromFront = true
    private val mBarLength = 16
    private var mBarExtraLength = 0f
    private var mCurrentProgress = 0f
    private var mTargetProgress = 0f
    private var mProgress = 0
    private var mAnimateProgress = false
    private var mShouldProgressIndeterminate = false
    private var mShouldSetProgress = false
    private var mProgressMax = 100
    private var mShowProgressBackground = false

    init {
        init(context, attrs, defStyleAttr)
    }

    private fun init(context: Context, attrs: AttributeSet?, defStyleAttr: Int) {
        val attr = context.obtainStyledAttributes(attrs, R.styleable.FloatingActionButton, defStyleAttr, 0)
        mColorNormal = attr.getColor(R.styleable.FloatingActionButton_fab_colorNormal, 0xFFDA4336.toInt())
        mColorPressed = attr.getColor(R.styleable.FloatingActionButton_fab_colorPressed, 0)
        mColorDisabled = attr.getColor(R.styleable.FloatingActionButton_fab_colorDisabled, 0)
        mColorRipple = attr.getColor(R.styleable.FloatingActionButton_fab_colorRipple, 0x99FFFFFF.toInt())
        mShowShadow = attr.getBoolean(R.styleable.FloatingActionButton_fab_showShadow, true)
        mShadowColor = attr.getColor(R.styleable.FloatingActionButton_fab_shadowColor, 0x66000000)
        mShadowRadius = attr.getDimensionPixelSize(R.styleable.FloatingActionButton_fab_shadowRadius, mShadowRadius)
        mShadowXOffset = attr.getDimensionPixelSize(R.styleable.FloatingActionButton_fab_shadowXOffset, mShadowXOffset)
        mShadowYOffset = attr.getDimensionPixelSize(R.styleable.FloatingActionButton_fab_shadowYOffset, mShadowYOffset)
        mFabSize = attr.getInt(R.styleable.FloatingActionButton_fab_size, SIZE_NORMAL)
        mLabelText = attr.getString(R.styleable.FloatingActionButton_fab_label)
        mShouldProgressIndeterminate = attr.getBoolean(R.styleable.FloatingActionButton_fab_progress_indeterminate, false)
        mProgressColor = attr.getColor(R.styleable.FloatingActionButton_fab_progress_color, 0xFF009688.toInt())
        mProgressBackgroundColor = attr.getColor(R.styleable.FloatingActionButton_fab_progress_backgroundColor, 0x4D000000)
        mProgressMax = attr.getInt(R.styleable.FloatingActionButton_fab_progress_max, mProgressMax)
        mShowProgressBackground = attr.getBoolean(R.styleable.FloatingActionButton_fab_progress_showBackground, true)

        if (attr.hasValue(R.styleable.FloatingActionButton_fab_progress)) {
            mProgress = attr.getInt(R.styleable.FloatingActionButton_fab_progress, 0)
            mShouldSetProgress = true
        }

        if (attr.hasValue(R.styleable.FloatingActionButton_fab_elevationCompat)) {
            val elevation = attr.getDimensionPixelOffset(R.styleable.FloatingActionButton_fab_elevationCompat, 0).toFloat()
            if (isInEditMode) {
                setElevation(elevation)
            } else {
                setElevationCompat(elevation)
            }
        }

        initShowAnimation(attr)
        initHideAnimation(attr)
        attr.recycle()

        if (isInEditMode) {
            if (mShouldProgressIndeterminate) {
                setIndeterminate(true)
            } else if (mShouldSetProgress) {
                saveButtonOriginalPosition()
                setProgress(mProgress, false)
            }
        }

        isClickable = true
    }

    private fun initShowAnimation(attr: TypedArray) {
        val resourceId = attr.getResourceId(R.styleable.FloatingActionButton_fab_showAnimation, R.anim.fab_scale_up)
        mShowAnimation = AnimationUtils.loadAnimation(context, resourceId)
    }

    private fun initHideAnimation(attr: TypedArray) {
        val resourceId = attr.getResourceId(R.styleable.FloatingActionButton_fab_hideAnimation, R.anim.fab_scale_down)
        mHideAnimation = AnimationUtils.loadAnimation(context, resourceId)
    }

    private fun getCircleSize(): Int =
        resources.getDimensionPixelSize(if (mFabSize == SIZE_NORMAL) R.dimen.fab_size_normal else R.dimen.fab_size_mini)

    private fun calculateMeasuredWidth(): Int {
        var width = getCircleSize() + calculateShadowWidth()
        if (mProgressBarEnabled) {
            width += mProgressWidth * 2
        }
        return width
    }

    private fun calculateMeasuredHeight(): Int {
        var height = getCircleSize() + calculateShadowHeight()
        if (mProgressBarEnabled) {
            height += mProgressWidth * 2
        }
        return height
    }

    internal fun calculateShadowWidth(): Int = if (hasShadow()) getShadowX() * 2 else 0

    internal fun calculateShadowHeight(): Int = if (hasShadow()) getShadowY() * 2 else 0

    private fun getShadowX(): Int = mShadowRadius + abs(mShadowXOffset)

    private fun getShadowY(): Int = mShadowRadius + abs(mShadowYOffset)

    private fun calculateCenterX(): Float = (measuredWidth / 2).toFloat()

    private fun calculateCenterY(): Float = (measuredHeight / 2).toFloat()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(calculateMeasuredWidth(), calculateMeasuredHeight())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (!mProgressBarEnabled) return

        if (mShowProgressBackground) {
            canvas.drawArc(mProgressCircleBounds, 360f, 360f, false, mBackgroundPaint)
        }

        var shouldInvalidate = false

        if (mProgressIndeterminate) {
            shouldInvalidate = true

            val deltaTime = SystemClock.uptimeMillis() - mLastTimeAnimated
            val deltaNormalized = deltaTime * mSpinSpeed / 1000.0f

            updateProgressLength(deltaTime)

            mCurrentProgress += deltaNormalized
            if (mCurrentProgress > 360f) {
                mCurrentProgress -= 360f
            }

            mLastTimeAnimated = SystemClock.uptimeMillis()
            var from = mCurrentProgress - 90
            var to = mBarLength + mBarExtraLength

            if (isInEditMode) {
                from = 0f
                to = 135f
            }

            canvas.drawArc(mProgressCircleBounds, from, to, false, mProgressPaint)
        } else {
            if (mCurrentProgress != mTargetProgress) {
                shouldInvalidate = true
                val deltaTime = (SystemClock.uptimeMillis() - mLastTimeAnimated).toFloat() / 1000
                val deltaNormalized = deltaTime * mSpinSpeed

                mCurrentProgress = if (mCurrentProgress > mTargetProgress) {
                    maxOf(mCurrentProgress - deltaNormalized, mTargetProgress)
                } else {
                    minOf(mCurrentProgress + deltaNormalized, mTargetProgress)
                }
                mLastTimeAnimated = SystemClock.uptimeMillis()
            }

            canvas.drawArc(mProgressCircleBounds, -90f, mCurrentProgress, false, mProgressPaint)
        }

        if (shouldInvalidate) {
            invalidate()
        }
    }

    private fun updateProgressLength(deltaTimeInMillis: Long) {
        if (mPausedTimeWithoutGrowing >= PAUSE_GROWING_TIME) {
            mTimeStartGrowing += deltaTimeInMillis.toDouble()

            if (mTimeStartGrowing > BAR_SPIN_CYCLE_TIME) {
                mTimeStartGrowing -= BAR_SPIN_CYCLE_TIME
                mPausedTimeWithoutGrowing = 0
                mBarGrowingFromFront = !mBarGrowingFromFront
            }

            val distance = cos((mTimeStartGrowing / BAR_SPIN_CYCLE_TIME + 1) * Math.PI).toFloat() / 2 + 0.5f
            val length = (BAR_MAX_LENGTH - mBarLength).toFloat()

            if (mBarGrowingFromFront) {
                mBarExtraLength = distance * length
            } else {
                val newLength = length * (1 - distance)
                mCurrentProgress += mBarExtraLength - newLength
                mBarExtraLength = newLength
            }
        } else {
            mPausedTimeWithoutGrowing += deltaTimeInMillis
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        saveButtonOriginalPosition()

        if (mShouldProgressIndeterminate) {
            setIndeterminate(true)
            mShouldProgressIndeterminate = false
        } else if (mShouldSetProgress) {
            setProgress(mProgress, mAnimateProgress)
            mShouldSetProgress = false
        } else if (mShouldUpdateButtonPosition) {
            updateButtonPosition()
            mShouldUpdateButtonPosition = false
        }
        super.onSizeChanged(w, h, oldw, oldh)

        setupProgressBounds()
        setupProgressBarPaints()
        updateBackground()
    }

    override fun setLayoutParams(params: ViewGroup.LayoutParams) {
        if (params is ViewGroup.MarginLayoutParams && mUsingElevationCompat) {
            params.leftMargin += getShadowX()
            params.topMargin += getShadowY()
            params.rightMargin += getShadowX()
            params.bottomMargin += getShadowY()
        }
        super.setLayoutParams(params)
    }

    internal fun updateBackground() {
        val layerDrawable = if (hasShadow()) {
            LayerDrawable(arrayOf(Shadow(), createFillDrawable(), getIconDrawable()))
        } else {
            LayerDrawable(arrayOf(createFillDrawable(), getIconDrawable()))
        }

        val icon = getIconDrawable()
        val iconSize = maxOf(icon.intrinsicWidth, icon.intrinsicHeight)
        val iconOffset = (getCircleSize() - if (iconSize > 0) iconSize else mIconSize) / 2
        var circleInsetHorizontal = if (hasShadow()) mShadowRadius + abs(mShadowXOffset) else 0
        var circleInsetVertical = if (hasShadow()) mShadowRadius + abs(mShadowYOffset) else 0

        if (mProgressBarEnabled) {
            circleInsetHorizontal += mProgressWidth
            circleInsetVertical += mProgressWidth
        }

        layerDrawable.setLayerInset(
            if (hasShadow()) 2 else 1,
            circleInsetHorizontal + iconOffset,
            circleInsetVertical + iconOffset,
            circleInsetHorizontal + iconOffset,
            circleInsetVertical + iconOffset,
        )

        setBackgroundCompat(layerDrawable)
    }

    protected open fun getIconDrawable(): Drawable = mIcon ?: ColorDrawable(Color.TRANSPARENT)

    private fun createFillDrawable(): Drawable {
        val drawable = StateListDrawable()
        if (mColorDisabled != 0) {
            drawable.addState(intArrayOf(-android.R.attr.state_enabled), createCircleDrawable(mColorDisabled))
        }
        if (mColorPressed != 0) {
            drawable.addState(intArrayOf(android.R.attr.state_pressed), createCircleDrawable(mColorPressed))
        }
        drawable.addState(intArrayOf(), createCircleDrawable(mColorNormal))

        val ripple = RippleDrawable(ColorStateList.valueOf(mColorRipple), drawable, null)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        clipToOutline = true
        mBackgroundDrawable = ripple
        return ripple
    }

    private fun createCircleDrawable(color: Int): Drawable {
        val shapeDrawable = CircleDrawable(OvalShape())
        shapeDrawable.paint.color = color
        return shapeDrawable
    }

    private fun setBackgroundCompat(drawable: Drawable) {
        background = drawable
    }

    private fun saveButtonOriginalPosition() {
        if (!mButtonPositionSaved) {
            if (mOriginalX == -1f) {
                mOriginalX = x
            }

            if (mOriginalY == -1f) {
                mOriginalY = y
            }

            mButtonPositionSaved = true
        }
    }

    private fun updateButtonPosition() {
        val newX: Float
        val newY: Float
        if (mProgressBarEnabled) {
            newX = if (mOriginalX > x) x + mProgressWidth else x - mProgressWidth
            newY = if (mOriginalY > y) y + mProgressWidth else y - mProgressWidth
        } else {
            newX = mOriginalX
            newY = mOriginalY
        }
        x = newX
        y = newY
    }

    private fun setupProgressBarPaints() {
        mBackgroundPaint.color = mProgressBackgroundColor
        mBackgroundPaint.style = Paint.Style.STROKE
        mBackgroundPaint.strokeWidth = mProgressWidth.toFloat()

        mProgressPaint.color = mProgressColor
        mProgressPaint.style = Paint.Style.STROKE
        mProgressPaint.strokeWidth = mProgressWidth.toFloat()
    }

    private fun setupProgressBounds() {
        val circleInsetHorizontal = if (hasShadow()) getShadowX() else 0
        val circleInsetVertical = if (hasShadow()) getShadowY() else 0
        mProgressCircleBounds = RectF(
            (circleInsetHorizontal + mProgressWidth / 2).toFloat(),
            (circleInsetVertical + mProgressWidth / 2).toFloat(),
            (calculateMeasuredWidth() - circleInsetHorizontal - mProgressWidth / 2).toFloat(),
            (calculateMeasuredHeight() - circleInsetVertical - mProgressWidth / 2).toFloat(),
        )
    }

    internal fun getShowAnimation(): Animation? = mShowAnimation

    internal fun getHideAnimation(): Animation? = mHideAnimation

    internal fun playShowAnimation() {
        mHideAnimation!!.cancel()
        startAnimation(mShowAnimation)
    }

    internal fun playHideAnimation() {
        mShowAnimation!!.cancel()
        startAnimation(mHideAnimation)
    }

    internal fun getOnClickListener(): OnClickListener? = mClickListener

    internal fun getLabelView(): Label? = getTag(R.id.fab_label) as Label?

    internal fun setColors(colorNormal: Int, colorPressed: Int, colorRipple: Int) {
        mColorNormal = colorNormal
        mColorPressed = colorPressed
        mColorRipple = colorRipple
    }

    internal fun onActionDown() {
        val ripple = mBackgroundDrawable!!
        ripple.state = intArrayOf(android.R.attr.state_enabled, android.R.attr.state_pressed)
        ripple.setHotspot(calculateCenterX(), calculateCenterY())
        ripple.setVisible(true, true)
    }

    internal fun onActionUp() {
        val ripple = mBackgroundDrawable!!
        ripple.state = intArrayOf(android.R.attr.state_enabled)
        ripple.setHotspot(calculateCenterX(), calculateCenterY())
        ripple.setVisible(true, true)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (mClickListener != null && isEnabled) {
            val label = getTag(R.id.fab_label) as Label? ?: return super.onTouchEvent(event)

            when (event.action) {
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    label.onActionUp()
                    onActionUp()
                }
            }
            mGestureDetector.onTouchEvent(event)
        }
        return super.onTouchEvent(event)
    }

    internal var mGestureDetector = GestureDetector(getContext(), object : GestureDetector.SimpleOnGestureListener() {

        override fun onDown(e: MotionEvent): Boolean {
            (getTag(R.id.fab_label) as Label?)?.onActionDown()
            onActionDown()
            return super.onDown(e)
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            (getTag(R.id.fab_label) as Label?)?.onActionUp()
            onActionUp()
            return super.onSingleTapUp(e)
        }
    })

    override fun onSaveInstanceState(): Parcelable {
        val superState = super.onSaveInstanceState()

        val ss = ProgressSavedState(superState)

        ss.mCurrentProgress = mCurrentProgress
        ss.mTargetProgress = mTargetProgress
        ss.mSpinSpeed = mSpinSpeed
        ss.mProgressWidth = mProgressWidth
        ss.mProgressColor = mProgressColor
        ss.mProgressBackgroundColor = mProgressBackgroundColor
        ss.mShouldProgressIndeterminate = mProgressIndeterminate
        ss.mShouldSetProgress = mProgressBarEnabled && mProgress > 0 && !mProgressIndeterminate
        ss.mProgress = mProgress
        ss.mAnimateProgress = mAnimateProgress
        ss.mShowProgressBackground = mShowProgressBackground

        return ss
    }

    override fun onRestoreInstanceState(state: Parcelable?) {
        if (state !is ProgressSavedState) {
            super.onRestoreInstanceState(state)
            return
        }

        super.onRestoreInstanceState(state.superState)

        mCurrentProgress = state.mCurrentProgress
        mTargetProgress = state.mTargetProgress
        mSpinSpeed = state.mSpinSpeed
        mProgressWidth = state.mProgressWidth
        mProgressColor = state.mProgressColor
        mProgressBackgroundColor = state.mProgressBackgroundColor
        mShouldProgressIndeterminate = state.mShouldProgressIndeterminate
        mShouldSetProgress = state.mShouldSetProgress
        mProgress = state.mProgress
        mAnimateProgress = state.mAnimateProgress
        mShowProgressBackground = state.mShowProgressBackground

        mLastTimeAnimated = SystemClock.uptimeMillis()
    }

    private inner class CircleDrawable(s: Shape) : ShapeDrawable(s) {

        private var circleInsetHorizontal = if (hasShadow()) mShadowRadius + abs(mShadowXOffset) else 0
        private var circleInsetVertical = if (hasShadow()) mShadowRadius + abs(mShadowYOffset) else 0

        init {
            if (mProgressBarEnabled) {
                circleInsetHorizontal += mProgressWidth
                circleInsetVertical += mProgressWidth
            }
        }

        override fun draw(canvas: Canvas) {
            setBounds(circleInsetHorizontal, circleInsetVertical,
                calculateMeasuredWidth() - circleInsetHorizontal, calculateMeasuredHeight() - circleInsetVertical)
            super.draw(canvas)
        }
    }

    private inner class Shadow : Drawable() {

        private val mPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val mErase = Paint(Paint.ANTI_ALIAS_FLAG)
        private var mRadius = 0f

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
            mPaint.style = Paint.Style.FILL
            mPaint.color = mColorNormal

            mErase.xfermode = PORTER_DUFF_CLEAR

            if (!isInEditMode) {
                mPaint.setShadowLayer(mShadowRadius.toFloat(), mShadowXOffset.toFloat(), mShadowYOffset.toFloat(), mShadowColor)
            }

            mRadius = (getCircleSize() / 2).toFloat()

            if (mProgressBarEnabled && mShowProgressBackground) {
                mRadius += mProgressWidth.toFloat()
            }
        }

        override fun draw(canvas: Canvas) {
            canvas.drawCircle(calculateCenterX(), calculateCenterY(), mRadius, mPaint)
            canvas.drawCircle(calculateCenterX(), calculateCenterY(), mRadius, mErase)
        }

        override fun setAlpha(alpha: Int) = Unit

        override fun setColorFilter(cf: ColorFilter?) = Unit

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.UNKNOWN
    }

    internal class ProgressSavedState : BaseSavedState {

        var mCurrentProgress = 0f
        var mTargetProgress = 0f
        var mSpinSpeed = 0f
        var mProgress = 0
        var mProgressWidth = 0
        var mProgressColor = 0
        var mProgressBackgroundColor = 0
        var mProgressBarEnabled = false
        var mProgressBarVisibilityChanged = false
        var mProgressIndeterminate = false
        var mShouldProgressIndeterminate = false
        var mShouldSetProgress = false
        var mAnimateProgress = false
        var mShowProgressBackground = false

        constructor(superState: Parcelable?) : super(superState)

        private constructor(parcel: Parcel) : super(parcel) {
            mCurrentProgress = parcel.readFloat()
            mTargetProgress = parcel.readFloat()
            mProgressBarEnabled = parcel.readInt() != 0
            mSpinSpeed = parcel.readFloat()
            mProgress = parcel.readInt()
            mProgressWidth = parcel.readInt()
            mProgressColor = parcel.readInt()
            mProgressBackgroundColor = parcel.readInt()
            mProgressBarVisibilityChanged = parcel.readInt() != 0
            mProgressIndeterminate = parcel.readInt() != 0
            mShouldProgressIndeterminate = parcel.readInt() != 0
            mShouldSetProgress = parcel.readInt() != 0
            mAnimateProgress = parcel.readInt() != 0
            mShowProgressBackground = parcel.readInt() != 0
        }

        override fun writeToParcel(out: Parcel, flags: Int) {
            super.writeToParcel(out, flags)
            out.writeFloat(mCurrentProgress)
            out.writeFloat(mTargetProgress)
            out.writeInt(if (mProgressBarEnabled) 1 else 0)
            out.writeFloat(mSpinSpeed)
            out.writeInt(mProgress)
            out.writeInt(mProgressWidth)
            out.writeInt(mProgressColor)
            out.writeInt(mProgressBackgroundColor)
            out.writeInt(if (mProgressBarVisibilityChanged) 1 else 0)
            out.writeInt(if (mProgressIndeterminate) 1 else 0)
            out.writeInt(if (mShouldProgressIndeterminate) 1 else 0)
            out.writeInt(if (mShouldSetProgress) 1 else 0)
            out.writeInt(if (mAnimateProgress) 1 else 0)
            out.writeInt(if (mShowProgressBackground) 1 else 0)
        }

        companion object {
            @JvmField
            val CREATOR: Parcelable.Creator<ProgressSavedState> = object : Parcelable.Creator<ProgressSavedState> {
                override fun createFromParcel(parcel: Parcel): ProgressSavedState = ProgressSavedState(parcel)

                override fun newArray(size: Int): Array<ProgressSavedState?> = arrayOfNulls(size)
            }
        }
    }

    /* ===== API methods ===== */

    override fun setImageDrawable(drawable: Drawable?) {
        if (mIcon !== drawable) {
            mIcon = drawable
            updateBackground()
        }
    }

    override fun setImageResource(resId: Int) {
        val drawable = resources.getDrawable(resId)
        if (mIcon !== drawable) {
            mIcon = drawable
            updateBackground()
        }
    }

    override fun setOnClickListener(l: OnClickListener?) {
        super.setOnClickListener(l)
        mClickListener = l
        val label = getTag(R.id.fab_label) as View?
        label?.setOnClickListener {
            mClickListener?.onClick(this@FloatingActionButton)
        }
    }

    /**
     * The size of the **FloatingActionButton**. Accepted values: SIZE_NORMAL, SIZE_MINI.
     * Setting it invalidates the layout.
     */
    var buttonSize: Int
        get() = mFabSize
        set(size) {
            require(size == SIZE_NORMAL || size == SIZE_MINI) { "Use @FabSize constants only!" }
            if (mFabSize != size) {
                mFabSize = size
                updateBackground()
            }
        }

    var colorNormal: Int
        get() = mColorNormal
        set(color) {
            if (mColorNormal != color) {
                mColorNormal = color
                updateBackground()
            }
        }

    fun setColorNormalResId(colorResId: Int) {
        colorNormal = resources.getColor(colorResId)
    }

    var colorPressed: Int
        get() = mColorPressed
        set(color) {
            if (color != mColorPressed) {
                mColorPressed = color
                updateBackground()
            }
        }

    fun setColorPressedResId(colorResId: Int) {
        colorPressed = resources.getColor(colorResId)
    }

    var colorRipple: Int
        get() = mColorRipple
        set(color) {
            if (color != mColorRipple) {
                mColorRipple = color
                updateBackground()
            }
        }

    fun setColorRippleResId(colorResId: Int) {
        colorRipple = resources.getColor(colorResId)
    }

    var colorDisabled: Int
        get() = mColorDisabled
        set(color) {
            if (color != mColorDisabled) {
                mColorDisabled = color
                updateBackground()
            }
        }

    fun setColorDisabledResId(colorResId: Int) {
        colorDisabled = resources.getColor(colorResId)
    }

    fun setShowShadow(show: Boolean) {
        if (mShowShadow != show) {
            mShowShadow = show
            updateBackground()
        }
    }

    fun hasShadow(): Boolean = !mUsingElevation && mShowShadow

    /**
     * Sets the shadow radius of the **FloatingActionButton** and invalidates its layout.
     *
     * @param dimenResId the resource identifier of the dimension
     */
    fun setShadowRadius(dimenResId: Int) {
        val shadowRadius = resources.getDimensionPixelSize(dimenResId)
        if (mShadowRadius != shadowRadius) {
            mShadowRadius = shadowRadius
            requestLayout()
            updateBackground()
        }
    }

    /**
     * Sets the shadow radius of the **FloatingActionButton** and invalidates its layout.
     *
     * Must be specified in density-independent (dp) pixels, which are then converted into actual
     * pixels (px).
     *
     * @param shadowRadiusDp shadow radius specified in density-independent (dp) pixels
     */
    fun setShadowRadius(shadowRadiusDp: Float) {
        mShadowRadius = Util.dpToPx(context, shadowRadiusDp)
        requestLayout()
        updateBackground()
    }

    fun getShadowRadius(): Int = mShadowRadius

    /**
     * Sets the shadow x offset of the **FloatingActionButton** and invalidates its layout.
     *
     * @param dimenResId the resource identifier of the dimension
     */
    fun setShadowXOffset(dimenResId: Int) {
        val shadowXOffset = resources.getDimensionPixelSize(dimenResId)
        if (mShadowXOffset != shadowXOffset) {
            mShadowXOffset = shadowXOffset
            requestLayout()
            updateBackground()
        }
    }

    /**
     * Sets the shadow x offset of the **FloatingActionButton** and invalidates its layout.
     *
     * Must be specified in density-independent (dp) pixels, which are then converted into actual
     * pixels (px).
     *
     * @param shadowXOffsetDp shadow radius specified in density-independent (dp) pixels
     */
    fun setShadowXOffset(shadowXOffsetDp: Float) {
        mShadowXOffset = Util.dpToPx(context, shadowXOffsetDp)
        requestLayout()
        updateBackground()
    }

    fun getShadowXOffset(): Int = mShadowXOffset

    /**
     * Sets the shadow y offset of the **FloatingActionButton** and invalidates its layout.
     *
     * @param dimenResId the resource identifier of the dimension
     */
    fun setShadowYOffset(dimenResId: Int) {
        val shadowYOffset = resources.getDimensionPixelSize(dimenResId)
        if (mShadowYOffset != shadowYOffset) {
            mShadowYOffset = shadowYOffset
            requestLayout()
            updateBackground()
        }
    }

    /**
     * Sets the shadow y offset of the **FloatingActionButton** and invalidates its layout.
     *
     * Must be specified in density-independent (dp) pixels, which are then converted into actual
     * pixels (px).
     *
     * @param shadowYOffsetDp shadow radius specified in density-independent (dp) pixels
     */
    fun setShadowYOffset(shadowYOffsetDp: Float) {
        mShadowYOffset = Util.dpToPx(context, shadowYOffsetDp)
        requestLayout()
        updateBackground()
    }

    fun getShadowYOffset(): Int = mShadowYOffset

    fun setShadowColorResource(colorResId: Int) {
        shadowColor = resources.getColor(colorResId)
    }

    var shadowColor: Int
        get() = mShadowColor
        set(color) {
            if (mShadowColor != color) {
                mShadowColor = color
                updateBackground()
            }
        }

    /**
     * Whether **FloatingActionButton** is hidden
     */
    val isHidden: Boolean
        get() = visibility == INVISIBLE

    /**
     * Makes the **FloatingActionButton** to appear and sets its visibility to [VISIBLE]
     *
     * @param animate if true - plays "show animation"
     */
    fun show(animate: Boolean) {
        if (isHidden) {
            if (animate) {
                playShowAnimation()
            }
            super.setVisibility(VISIBLE)
        }
    }

    /**
     * Makes the **FloatingActionButton** to disappear and sets its visibility to [INVISIBLE]
     *
     * @param animate if true - plays "hide animation"
     */
    fun hide(animate: Boolean) {
        if (!isHidden) {
            if (animate) {
                playHideAnimation()
            }
            super.setVisibility(INVISIBLE)
        }
    }

    fun toggle(animate: Boolean) {
        if (isHidden) {
            show(animate)
        } else {
            hide(animate)
        }
    }

    var labelText: String?
        get() = mLabelText
        set(text) {
            mLabelText = text
            getLabelView()?.text = text
        }

    fun setShowAnimation(showAnimation: Animation?) {
        mShowAnimation = showAnimation
    }

    fun setHideAnimation(hideAnimation: Animation?) {
        mHideAnimation = hideAnimation
    }

    var labelVisibility: Int
        get() = getLabelView()?.visibility ?: -1
        set(visibility) {
            val labelView = getLabelView() ?: return
            labelView.visibility = visibility
            labelView.setHandleVisibilityChanges(visibility == VISIBLE)
        }

    override fun setElevation(elevation: Float) {
        if (elevation > 0) {
            super.setElevation(elevation)
            if (!isInEditMode) {
                mUsingElevation = true
                mShowShadow = false
            }
            updateBackground()
        }
    }

    /**
     * Sets the shadow color and radius to mimic the native elevation.
     *
     * **API 21+**: Sets the native elevation of this view, in pixels. Updates margins to
     * make the view hold its position in layout across different platform versions.
     */
    fun setElevationCompat(elevation: Float) {
        mShadowColor = 0x26000000
        mShadowRadius = (elevation / 2).roundToInt()
        mShadowXOffset = 0
        mShadowYOffset = (if (mFabSize == SIZE_NORMAL) elevation else elevation / 2).roundToInt()

        super.setElevation(elevation)
        mUsingElevationCompat = true
        mShowShadow = false
        updateBackground()

        layoutParams?.let { setLayoutParams(it) }
    }

    /**
     * Change the indeterminate mode for the progress bar. In indeterminate
     * mode, the progress is ignored and the progress bar shows an infinite
     * animation instead.
     *
     * @param indeterminate true to enable the indeterminate mode
     */
    @Synchronized
    fun setIndeterminate(indeterminate: Boolean) {
        if (!indeterminate) {
            mCurrentProgress = 0.0f
        }

        mProgressBarEnabled = indeterminate
        mShouldUpdateButtonPosition = true
        mProgressIndeterminate = indeterminate
        mLastTimeAnimated = SystemClock.uptimeMillis()
        setupProgressBounds()
        updateBackground()
    }

    var max: Int
        @Synchronized get() = mProgressMax
        @Synchronized set(max) {
            mProgressMax = max
        }

    @Synchronized
    fun setProgress(progress: Int, animate: Boolean) {
        if (mProgressIndeterminate) return

        mProgress = progress
        mAnimateProgress = animate

        if (!mButtonPositionSaved) {
            mShouldSetProgress = true
            return
        }

        mProgressBarEnabled = true
        mShouldUpdateButtonPosition = true
        setupProgressBounds()
        saveButtonOriginalPosition()
        updateBackground()

        val clamped = when {
            progress < 0 -> 0
            progress > mProgressMax -> mProgressMax
            else -> progress
        }

        if (clamped.toFloat() == mTargetProgress) {
            return
        }

        mTargetProgress = if (mProgressMax > 0) clamped / mProgressMax.toFloat() * 360 else 0f
        mLastTimeAnimated = SystemClock.uptimeMillis()

        if (!animate) {
            mCurrentProgress = mTargetProgress
        }

        invalidate()
    }

    @Synchronized
    fun getProgress(): Int = if (mProgressIndeterminate) 0 else mProgress

    @Synchronized
    fun hideProgress() {
        mProgressBarEnabled = false
        mShouldUpdateButtonPosition = true
        updateBackground()
    }

    @Synchronized
    fun setShowProgressBackground(show: Boolean) {
        mShowProgressBackground = show
    }

    @Synchronized
    fun isProgressBackgroundShown(): Boolean = mShowProgressBackground

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        (getTag(R.id.fab_label) as Label?)?.isEnabled = enabled
    }

    override fun setVisibility(visibility: Int) {
        super.setVisibility(visibility)
        (getTag(R.id.fab_label) as Label?)?.visibility = visibility
    }

    /**
     * **This will clear all AnimationListeners.**
     */
    fun hideButtonInMenu(animate: Boolean) {
        if (!isHidden && visibility != GONE) {
            hide(animate)

            getLabelView()?.hide(animate)

            getHideAnimation()!!.setAnimationListener(object : Animation.AnimationListener {
                override fun onAnimationStart(animation: Animation) = Unit

                override fun onAnimationEnd(animation: Animation) {
                    visibility = GONE
                    getHideAnimation()!!.setAnimationListener(null)
                }

                override fun onAnimationRepeat(animation: Animation) = Unit
            })
        }
    }

    fun showButtonInMenu(animate: Boolean) {
        if (visibility == VISIBLE) return

        visibility = INVISIBLE
        show(animate)
        getLabelView()?.show(animate)
    }

    /**
     * Set the label's background colors
     */
    fun setLabelColors(colorNormal: Int, colorPressed: Int, colorRipple: Int) {
        val label = getLabelView()!!

        val left = label.paddingLeft
        val top = label.paddingTop
        val right = label.paddingRight
        val bottom = label.paddingBottom

        label.setColors(colorNormal, colorPressed, colorRipple)
        label.updateBackground()
        label.setPadding(left, top, right, bottom)
    }

    fun setLabelTextColor(color: Int) {
        getLabelView()!!.setTextColor(color)
    }

    fun setLabelTextColor(colors: ColorStateList?) {
        getLabelView()!!.setTextColor(colors)
    }

    open class Behavior : CoordinatorLayout.Behavior<FloatingActionButton> {
        constructor() : super()

        constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)

        override fun layoutDependsOn(parent: CoordinatorLayout, child: FloatingActionButton, dependency: View): Boolean =
            dependency is Snackbar.SnackbarLayout

        override fun onDependentViewChanged(parent: CoordinatorLayout, child: FloatingActionButton, dependency: View): Boolean {
            child.translationY = minOf(0f, dependency.translationY - dependency.height)
            return true
        }

        override fun onDependentViewRemoved(parent: CoordinatorLayout, child: FloatingActionButton, dependency: View) {
            child.animate().translationY(0f).start()
        }
    }

    companion object {
        const val SIZE_NORMAL = 0
        const val SIZE_MINI = 1

        private val PORTER_DUFF_CLEAR: Xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        private const val PAUSE_GROWING_TIME: Long = 200
        private const val BAR_SPIN_CYCLE_TIME = 500.0
        private const val BAR_MAX_LENGTH = 270
    }
}
