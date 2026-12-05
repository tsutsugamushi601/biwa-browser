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
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Xfermode
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.drawable.shapes.RoundRectShape
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.Animation
import androidx.appcompat.widget.AppCompatTextView
import kotlin.math.abs

class Label : AppCompatTextView {

    private var mShadowRadius = 0
    private var mShadowXOffset = 0
    private var mShadowYOffset = 0
    private var mShadowColor = 0
    private var mBackgroundDrawable: Drawable? = null
    private var mShowShadow = true
    private var mRawWidth = 0
    private var mRawHeight = 0
    private var mColorNormal = 0
    private var mColorPressed = 0
    private var mColorRipple = 0
    private var mCornerRadius = 0
    private var mFab: FloatingActionButton? = null
    private var mShowAnimation: Animation? = null
    private var mHideAnimation: Animation? = null
    private var mUsingStyle = false
    private var mHandleVisibilityChanges = true

    constructor(context: Context) : super(context)

    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)

    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : super(context, attrs, defStyleAttr)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        setMeasuredDimension(calculateMeasuredWidth(), calculateMeasuredHeight())
    }

    private fun calculateMeasuredWidth(): Int {
        mRawWidth = measuredWidth
        return mRawWidth + calculateShadowWidth()
    }

    private fun calculateMeasuredHeight(): Int {
        mRawHeight = measuredHeight
        return mRawHeight + calculateShadowHeight()
    }

    internal fun calculateShadowWidth(): Int = if (mShowShadow) mShadowRadius + abs(mShadowXOffset) else 0

    internal fun calculateShadowHeight(): Int = if (mShowShadow) mShadowRadius + abs(mShadowYOffset) else 0

    internal fun updateBackground() {
        val layerDrawable: LayerDrawable
        if (mShowShadow) {
            layerDrawable = LayerDrawable(arrayOf(Shadow(), createFillDrawable()))

            val horizontalInset = mShadowRadius + abs(mShadowXOffset)
            val verticalInset = mShadowRadius + abs(mShadowYOffset)

            layerDrawable.setLayerInset(1, horizontalInset, verticalInset, horizontalInset, verticalInset)
        } else {
            layerDrawable = LayerDrawable(arrayOf(createFillDrawable()))
        }

        setBackgroundCompat(layerDrawable)
    }

    private fun createFillDrawable(): Drawable {
        val drawable = StateListDrawable()
        drawable.addState(intArrayOf(android.R.attr.state_pressed), createRectDrawable(mColorPressed))
        drawable.addState(intArrayOf(), createRectDrawable(mColorNormal))

        val ripple = RippleDrawable(ColorStateList(arrayOf(intArrayOf()), intArrayOf(mColorRipple)), drawable, null)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        clipToOutline = true
        mBackgroundDrawable = ripple
        return ripple
    }

    private fun createRectDrawable(color: Int): Drawable {
        val radius = mCornerRadius.toFloat()
        val shape = RoundRectShape(FloatArray(8) { radius }, null, null)
        val shapeDrawable = ShapeDrawable(shape)
        shapeDrawable.paint.color = color
        return shapeDrawable
    }

    private fun setShadow(fab: FloatingActionButton) {
        mShadowColor = fab.shadowColor
        mShadowRadius = fab.getShadowRadius()
        mShadowXOffset = fab.getShadowXOffset()
        mShadowYOffset = fab.getShadowYOffset()
        mShowShadow = fab.hasShadow()
    }

    private fun setBackgroundCompat(drawable: Drawable) {
        background = drawable
    }

    private fun playShowAnimation() {
        val show = mShowAnimation ?: return
        mHideAnimation!!.cancel()
        startAnimation(show)
    }

    private fun playHideAnimation() {
        val hide = mHideAnimation ?: return
        mShowAnimation!!.cancel()
        startAnimation(hide)
    }

    internal fun onActionDown() {
        if (mUsingStyle) {
            mBackgroundDrawable = background
        }

        when (val bg = mBackgroundDrawable) {
            is StateListDrawable -> bg.state = intArrayOf(android.R.attr.state_pressed)
            is RippleDrawable -> {
                bg.state = intArrayOf(android.R.attr.state_enabled, android.R.attr.state_pressed)
                bg.setHotspot((measuredWidth / 2).toFloat(), (measuredHeight / 2).toFloat())
                bg.setVisible(true, true)
            }
        }
    }

    internal fun onActionUp() {
        if (mUsingStyle) {
            mBackgroundDrawable = background
        }

        when (val bg = mBackgroundDrawable) {
            is StateListDrawable -> bg.state = intArrayOf()
            is RippleDrawable -> {
                bg.state = intArrayOf()
                bg.setHotspot((measuredWidth / 2).toFloat(), (measuredHeight / 2).toFloat())
                bg.setVisible(true, true)
            }
        }
    }

    internal fun setFab(fab: FloatingActionButton) {
        mFab = fab
        setShadow(fab)
    }

    internal fun setShowShadow(show: Boolean) {
        mShowShadow = show
    }

    internal fun setCornerRadius(cornerRadius: Int) {
        mCornerRadius = cornerRadius
    }

    internal fun setColors(colorNormal: Int, colorPressed: Int, colorRipple: Int) {
        mColorNormal = colorNormal
        mColorPressed = colorPressed
        mColorRipple = colorRipple
    }

    internal fun show(animate: Boolean) {
        if (animate) {
            playShowAnimation()
        }
        visibility = VISIBLE
    }

    internal fun hide(animate: Boolean) {
        if (animate) {
            playHideAnimation()
        }
        visibility = INVISIBLE
    }

    internal fun setShowAnimation(showAnimation: Animation?) {
        mShowAnimation = showAnimation
    }

    internal fun setHideAnimation(hideAnimation: Animation?) {
        mHideAnimation = hideAnimation
    }

    internal fun setUsingStyle(usingStyle: Boolean) {
        mUsingStyle = usingStyle
    }

    internal fun setHandleVisibilityChanges(handle: Boolean) {
        mHandleVisibilityChanges = handle
    }

    internal fun isHandleVisibilityChanges(): Boolean = mHandleVisibilityChanges

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val fab = mFab
        if (fab == null || fab.getOnClickListener() == null || !fab.isEnabled) {
            return super.onTouchEvent(event)
        }

        when (event.action) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                onActionUp()
                fab.onActionUp()
            }
        }

        mGestureDetector.onTouchEvent(event)
        return super.onTouchEvent(event)
    }

    internal var mGestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {

        override fun onDown(e: MotionEvent): Boolean {
            onActionDown()
            mFab?.onActionDown()
            return super.onDown(e)
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            onActionUp()
            mFab?.onActionUp()
            return super.onSingleTapUp(e)
        }
    })

    private inner class Shadow : Drawable() {

        private val mPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val mErase = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
            mPaint.style = Paint.Style.FILL
            mPaint.color = mColorNormal

            mErase.xfermode = PORTER_DUFF_CLEAR

            if (!isInEditMode) {
                mPaint.setShadowLayer(mShadowRadius.toFloat(), mShadowXOffset.toFloat(), mShadowYOffset.toFloat(), mShadowColor)
            }
        }

        override fun draw(canvas: Canvas) {
            val shadowRect = RectF(
                (mShadowRadius + abs(mShadowXOffset)).toFloat(),
                (mShadowRadius + abs(mShadowYOffset)).toFloat(),
                mRawWidth.toFloat(),
                mRawHeight.toFloat(),
            )

            val radius = mCornerRadius.toFloat()
            canvas.drawRoundRect(shadowRect, radius, radius, mPaint)
            canvas.drawRoundRect(shadowRect, radius, radius, mErase)
        }

        override fun setAlpha(alpha: Int) = Unit

        override fun setColorFilter(cf: ColorFilter?) = Unit

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.UNKNOWN
    }

    companion object {
        private val PORTER_DUFF_CLEAR: Xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
}
