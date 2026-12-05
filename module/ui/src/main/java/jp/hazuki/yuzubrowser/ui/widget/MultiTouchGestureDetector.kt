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

package jp.hazuki.yuzubrowser.ui.widget

import android.content.Context
import android.os.Handler
import android.os.Message
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import jp.hazuki.yuzubrowser.core.utility.common.listener.OnTouchEventListener
import kotlin.math.abs

class MultiTouchGestureDetector @JvmOverloads constructor(
    context: Context,
    listener: OnMultiTouchGestureListener,
    handler: Handler? = null,
) : OnTouchEventListener {

    interface OnMultiTouchGestureListener {
        fun onUp(e: MotionEvent)

        fun onDown(e: MotionEvent): Boolean

        fun onPointerDown(e: MotionEvent): Boolean

        fun onPointerUp(e: MotionEvent): Boolean

        fun onShowPress(e: MotionEvent)

        fun onSingleTapUp(e: MotionEvent): Boolean

        fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean

        fun onLongPress(e: MotionEvent)

        fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean
    }

    interface OnMultiTouchDoubleTapListener {
        fun onSingleTapConfirmed(e: MotionEvent): Boolean

        fun onDoubleTap(e: MotionEvent): Boolean

        fun onDoubleTapEvent(e: MotionEvent): Boolean

        fun onDoubleTapScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean

        fun onDoubleTapFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean
    }

    open class SimpleOnGestureListener : OnMultiTouchGestureListener, OnMultiTouchDoubleTapListener {
        override fun onSingleTapUp(e: MotionEvent): Boolean = false

        override fun onLongPress(e: MotionEvent) {}

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean = false

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean = false

        override fun onShowPress(e: MotionEvent) {}

        override fun onUp(e: MotionEvent) {}

        override fun onDown(e: MotionEvent): Boolean = false

        override fun onDoubleTap(e: MotionEvent): Boolean = false

        override fun onDoubleTapEvent(e: MotionEvent): Boolean = false

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean = false

        override fun onPointerDown(e: MotionEvent): Boolean = false

        override fun onPointerUp(e: MotionEvent): Boolean = false

        override fun onDoubleTapScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean = false

        override fun onDoubleTapFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean = false
    }

    private val mTouchSlopSquare: Int
    private val mDoubleTapSlopSquare: Int
    private val mMaximumFlingVelocity: Int

    private val mHandler: Handler = if (handler != null) GestureHandler(handler, this) else GestureHandler(this)
    private val mListener: OnMultiTouchGestureListener = listener
    private var mDoubleTapListener: OnMultiTouchDoubleTapListener? = null

    private var mStillDown = false
    private var mInLongPress = false
    private var mAlwaysInTapRegion = false
    private var mAlwaysInBiggerTapRegion = false

    private var mCurrentDownEvent: MotionEvent? = null
    private var mPreviousUpEvent: MotionEvent? = null
    private var mCurrentPointerDownEvent: MotionEvent? = null

    private var mIsDoubleTapping = false

    private var mLastMotionY = 0f
    private var mLastMotionX = 0f

    private var mIsLongpressEnabled = true

    private var mVelocityTracker: VelocityTracker? = null

    private class GestureHandler : Handler {
        private val mDetector: MultiTouchGestureDetector

        @Suppress("DEPRECATION")
        constructor(detector: MultiTouchGestureDetector) : super() {
            mDetector = detector
        }

        constructor(handler: Handler, detector: MultiTouchGestureDetector) : super(handler.looper) {
            mDetector = detector
        }

        override fun handleMessage(msg: Message) {
            when (msg.what) {
                SHOW_PRESS -> mDetector.mListener.onShowPress(mDetector.mCurrentDownEvent!!)

                LONG_PRESS -> mDetector.dispatchLongPress()

                TAP -> {
                    // If the user's finger is still down, do not count it as a tap
                    val doubleTapListener = mDetector.mDoubleTapListener
                    if (doubleTapListener != null && !mDetector.mStillDown) {
                        doubleTapListener.onSingleTapConfirmed(mDetector.mCurrentDownEvent!!)
                    }
                }

                else -> throw RuntimeException("Unknown message $msg") //never
            }
        }
    }

    init {
        if (listener is OnMultiTouchDoubleTapListener) {
            setOnDoubleTapListener(listener)
        }

        val configuration = ViewConfiguration.get(context)
        val touchSlop = configuration.scaledTouchSlop
        val doubleTapSlop = configuration.scaledDoubleTapSlop
        mMaximumFlingVelocity = configuration.scaledMaximumFlingVelocity
        mTouchSlopSquare = touchSlop * touchSlop
        mDoubleTapSlopSquare = doubleTapSlop * doubleTapSlop
    }

    fun setOnDoubleTapListener(onDoubleTapListener: OnMultiTouchDoubleTapListener?) {
        mDoubleTapListener = onDoubleTapListener
    }

    fun setIsLongpressEnabled(isLongpressEnabled: Boolean) {
        mIsLongpressEnabled = isLongpressEnabled
    }

    fun isLongpressEnabled(): Boolean = mIsLongpressEnabled

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val action = ev.action
        val y = ev.y
        val x = ev.x

        val tracker = mVelocityTracker ?: VelocityTracker.obtain().also { mVelocityTracker = it }
        tracker.addMovement(ev)

        var handled = false

        when (action and MotionEvent.ACTION_MASK) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (ev.pointerCount == 2) {
                    mCurrentPointerDownEvent?.recycle()
                    mCurrentPointerDownEvent = MotionEvent.obtain(ev)
                }
                handled = mListener.onPointerDown(ev)
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (!mIsDoubleTapping && !mInLongPress && !mAlwaysInTapRegion) {
                    // A fling must travel the minimum tap distance
                    val velocityTracker = mVelocityTracker!!
                    velocityTracker.computeCurrentVelocity(1000, mMaximumFlingVelocity.toFloat())
                    val velocityY = velocityTracker.yVelocity
                    val velocityX = velocityTracker.xVelocity

                    mListener.onFling(mCurrentPointerDownEvent, ev, velocityX, velocityY)
                }

                // Ending a multitouch gesture and going back to 1 finger
                if (ev.pointerCount == 2) {
                    val index = if ((action and MotionEvent.ACTION_POINTER_INDEX_MASK)
                            shr MotionEvent.ACTION_POINTER_INDEX_SHIFT == 0) 1 else 0
                    mLastMotionX = ev.getX(index)
                    mLastMotionY = ev.getY(index)
                    mVelocityTracker?.let {
                        it.recycle()
                        mVelocityTracker = VelocityTracker.obtain()
                    }
                }
                handled = mListener.onPointerUp(ev)
            }

            MotionEvent.ACTION_DOWN -> {
                val doubleTapListener = mDoubleTapListener
                if (doubleTapListener != null) {
                    val hadTapMessage = mHandler.hasMessages(TAP)
                    if (hadTapMessage) mHandler.removeMessages(TAP)
                    val currentDownEvent = mCurrentDownEvent
                    val previousUpEvent = mPreviousUpEvent
                    if (currentDownEvent != null && previousUpEvent != null && hadTapMessage &&
                            isConsideredDoubleTap(currentDownEvent, previousUpEvent, ev)) {
                        // This is a second tap
                        mIsDoubleTapping = true
                        // Give a callback with the first tap of the double-tap
                        handled = doubleTapListener.onDoubleTap(currentDownEvent)
                        // Give a callback with down event of the double-tap
                        handled = handled or doubleTapListener.onDoubleTapEvent(ev)
                    } else {
                        // This is a first tap
                        mHandler.sendEmptyMessageDelayed(TAP, DOUBLE_TAP_TIMEOUT.toLong())
                    }
                }

                mLastMotionX = x
                mLastMotionY = y
                mCurrentDownEvent?.recycle()
                val currentDownEvent = MotionEvent.obtain(ev)
                mCurrentDownEvent = currentDownEvent
                mCurrentPointerDownEvent?.let {
                    it.recycle()
                    mCurrentPointerDownEvent = null
                }
                mAlwaysInTapRegion = true
                mAlwaysInBiggerTapRegion = true
                mStillDown = true
                mInLongPress = false

                if (mIsLongpressEnabled) {
                    mHandler.removeMessages(LONG_PRESS)
                    mHandler.sendEmptyMessageAtTime(LONG_PRESS, currentDownEvent.downTime
                            + TAP_TIMEOUT + LONGPRESS_TIMEOUT)
                }
                mHandler.sendEmptyMessageAtTime(SHOW_PRESS, currentDownEvent.downTime + TAP_TIMEOUT)
                handled = handled or mListener.onDown(ev)
            }

            MotionEvent.ACTION_MOVE -> {
                if (!mInLongPress) {
                    val scrollX = mLastMotionX - x
                    val scrollY = mLastMotionY - y
                    if (mIsDoubleTapping) {
                        // Give the move events of the double-tap
                        handled = mDoubleTapListener!!.onDoubleTapEvent(ev)
                    }
                    if (mAlwaysInTapRegion) {
                        val currentDownEvent = mCurrentDownEvent!!
                        val deltaX = (x - currentDownEvent.x).toInt()
                        val deltaY = (y - currentDownEvent.y).toInt()
                        val distance = deltaX * deltaX + deltaY * deltaY
                        if (distance > mTouchSlopSquare) {
                            handled = if (mIsDoubleTapping)
                                mDoubleTapListener!!.onDoubleTapScroll(currentDownEvent, ev, scrollX, scrollY)
                            else
                                mListener.onScroll(if (ev.pointerCount > 1) mCurrentPointerDownEvent else currentDownEvent, ev, scrollX, scrollY)
                            mLastMotionX = x
                            mLastMotionY = y
                            mAlwaysInTapRegion = false
                            mHandler.removeMessages(TAP)
                            mHandler.removeMessages(SHOW_PRESS)
                            mHandler.removeMessages(LONG_PRESS)
                        }
                        val mBiggerTouchSlopSquare = 20 * 20
                        if (distance > mBiggerTouchSlopSquare) {
                            mAlwaysInBiggerTapRegion = false
                        }
                    } else if (abs(scrollX) >= 1 || abs(scrollY) >= 1) {
                        handled = if (mIsDoubleTapping)
                            mDoubleTapListener!!.onDoubleTapScroll(mCurrentDownEvent, ev, scrollX, scrollY)
                        else
                            mListener.onScroll(if (ev.pointerCount > 1) mCurrentPointerDownEvent else mCurrentDownEvent, ev, scrollX, scrollY)
                        mLastMotionX = x
                        mLastMotionY = y
                    }
                }
            }

            MotionEvent.ACTION_UP -> {
                mStillDown = false
                val currentUpEvent = MotionEvent.obtain(ev)
                if (mIsDoubleTapping) {
                    // Finally, give the up event of the double-tap
                    handled = mDoubleTapListener!!.onDoubleTapEvent(ev)
                }
                if (mInLongPress) {
                    mHandler.removeMessages(TAP)
                    mInLongPress = false
                } else if (mAlwaysInTapRegion) {
                    handled = mListener.onSingleTapUp(ev)
                } else {
                    // A fling must travel the minimum tap distance
                    val velocityTracker = mVelocityTracker!!
                    velocityTracker.computeCurrentVelocity(1000, mMaximumFlingVelocity.toFloat())
                    val velocityY = velocityTracker.yVelocity
                    val velocityX = velocityTracker.xVelocity

                    handled = if (mIsDoubleTapping)
                        mDoubleTapListener!!.onDoubleTapFling(mCurrentDownEvent, ev, velocityX, velocityY)
                    else
                        mListener.onFling(mCurrentDownEvent, ev, velocityX, velocityY)
                }
                mPreviousUpEvent?.recycle()
                // Hold the event we obtained above - listeners may have changed the original.
                mPreviousUpEvent = currentUpEvent
                mVelocityTracker?.let {
                    it.recycle()
                    mVelocityTracker = null
                }
                mIsDoubleTapping = false
                mHandler.removeMessages(SHOW_PRESS)
                mHandler.removeMessages(LONG_PRESS)
                mListener.onUp(ev)
            }

            MotionEvent.ACTION_CANCEL -> cancel()
        }

        return handled
    }

    private fun cancel() {
        mHandler.removeMessages(SHOW_PRESS)
        mHandler.removeMessages(LONG_PRESS)
        mHandler.removeMessages(TAP)
        mVelocityTracker!!.recycle()
        mVelocityTracker = null
        mIsDoubleTapping = false
        mStillDown = false
        mAlwaysInTapRegion = false
        mAlwaysInBiggerTapRegion = false
        if (mInLongPress) {
            mInLongPress = false
        }
    }

    private fun isConsideredDoubleTap(firstDown: MotionEvent, firstUp: MotionEvent, secondDown: MotionEvent): Boolean {
        if (!mAlwaysInBiggerTapRegion) {
            return false
        }

        if (secondDown.eventTime - firstUp.eventTime > DOUBLE_TAP_TIMEOUT) {
            return false
        }

        val deltaX = firstDown.x.toInt() - secondDown.x.toInt()
        val deltaY = firstDown.y.toInt() - secondDown.y.toInt()
        return deltaX * deltaX + deltaY * deltaY < mDoubleTapSlopSquare
    }

    private fun dispatchLongPress() {
        mHandler.removeMessages(TAP)
        mInLongPress = true
        mListener.onLongPress(mCurrentDownEvent!!)
    }

    companion object {
        private val LONGPRESS_TIMEOUT = ViewConfiguration.getLongPressTimeout()
        private val TAP_TIMEOUT = ViewConfiguration.getTapTimeout()
        private val DOUBLE_TAP_TIMEOUT = ViewConfiguration.getDoubleTapTimeout()

        // constants for Message.what used by GestureHandler below
        private const val SHOW_PRESS = 1
        private const val LONG_PRESS = 2
        private const val TAP = 3
    }
}
