package com.focusguard.app.service

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs

/**
 * Floating Reels/Shorts counter, like BrainPal's bubble. Drawn as a TYPE_ACCESSIBILITY_OVERLAY window from the
 * accessibility service, so it needs no "display over other apps" permission and dies with the service.
 * Draggable (position remembered); tap to show "12 of 20 today".
 */
class ReelsCounterBubble(private val service: AccessibilityService) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val prefs = service.getSharedPreferences("bubble", Context.MODE_PRIVATE)
    private val density = service.resources.displayMetrics.density
    private var view: CounterView? = null

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        val dm = service.resources.displayMetrics
        x = prefs.getInt("x", dm.widthPixels - (72 * dm.density).toInt())
        y = prefs.getInt("y", (dm.heightPixels * 0.30f).toInt())
    }

    val isShowing get() = view != null

    /** Shows (or updates) the bubble. [limit] 0 = no allowance set (just counting). */
    fun show(count: Long, limit: Int) {
        val v = view ?: CounterView(service).also {
            it.setOnTouchListener(DragListener())
            try {
                wm.addView(it, params)
            } catch (e: Exception) {
                return
            }
            view = it
        }
        v.update(count, limit)
    }

    fun hide() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
    }

    private inner class DragListener : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false
        private val slop = ViewConfiguration.get(service).scaledTouchSlop

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        params.x = (startX + dx).toInt()
                        params.y = (startY + dy).toInt()
                        runCatching { wm.updateViewLayout(v, params) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        prefs.edit().putInt("x", params.x).putInt("y", params.y).apply()
                    } else {
                        (v as CounterView).toggleExpanded()
                        runCatching { wm.updateViewLayout(v, params) }
                    }
                }
            }
            return true
        }
    }

    /** Circle with today's count and a ring filling toward the limit; expands to a pill with text on tap. */
    private inner class CounterView(ctx: Context) : View(ctx) {
        private var count = 0L
        private var limit = 0
        private var expanded = false
        private val size = (56 * density).toInt()
        private val ring = 4 * density

        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E6221F2D") }
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ring; color = Color.parseColor("#3B3749") }
        private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ring; strokeCap = Paint.Cap.ROUND }
        private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#C9C4D6"); textSize = 12 * density }

        fun update(c: Long, l: Int) {
            count = c; limit = l
            contentDescription = label()
            requestLayout(); invalidate()
        }

        fun toggleExpanded() {
            expanded = !expanded
            requestLayout(); invalidate()
        }

        private fun label() = if (limit > 0) "$count of $limit Reels & Shorts today" else "$count Reels & Shorts today"

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = if (expanded) size + (small.measureText(label()) + 24 * density).toInt() else size
            setMeasuredDimension(w, size)
        }

        override fun onDraw(c: Canvas) {
            val r = size / 2f
            // Background: circle, or pill when expanded.
            c.drawRoundRect(RectF(0f, 0f, width.toFloat(), size.toFloat()), r, r, bg)
            val inset = ring / 2 + 3 * density
            val oval = RectF(inset, inset, size - inset, size - inset)
            c.drawArc(oval, 0f, 360f, false, track)
            if (limit > 0) {
                val f = (count.toFloat() / limit).coerceIn(0f, 1f)
                arc.color = when {
                    count >= limit -> Color.parseColor("#FF6B81")      // limit reached
                    f >= 0.8f -> Color.parseColor("#FF9F43")           // almost there
                    else -> Color.parseColor("#A78BFA")                // accent
                }
                if (f > 0f) c.drawArc(oval, -90f, 360f * f, false, arc)
            }
            val text = if (count > 999) "999+" else count.toString()
            num.textSize = (if (text.length >= 3) 15 else 19) * density
            c.drawText(text, r, r - (num.descent() + num.ascent()) / 2, num)
            if (expanded) c.drawText(label(), size + 4 * density, r - (small.descent() + small.ascent()) / 2, small)
        }
    }
}
