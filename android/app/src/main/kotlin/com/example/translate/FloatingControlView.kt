package com.example.translate

import android.content.Context
import android.graphics.Color
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.abs

class FloatingControlView(context: Context) : FrameLayout(context) {
    interface ActionListener {
        fun onToggle()
        fun onMove(x: Int, y: Int)
    }

    private val icon = ImageView(context)
    private var listener: ActionListener? = null
    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f

    init {
        val size = (50 * resources.displayMetrics.density).toInt()
        val params = LayoutParams(size, size)
        addView(icon, params)

        icon.setImageResource(android.R.drawable.ic_media_pause)
        icon.setBackgroundColor(Color.parseColor("#99000000"))
        icon.setPadding(20,20,20,20)

    }

    fun setOnActionListener(l: ActionListener) { listener = l }
    fun updateIcon(isPaused: Boolean) {
        icon.setImageResource(if (isPaused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                initialX = (layoutParams as android.view.WindowManager.LayoutParams).x
                initialY = (layoutParams as android.view.WindowManager.LayoutParams).y
                initialTouchX = event.rawX
                initialTouchY = event.rawY
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - initialTouchX).toInt()
                val dy = (event.rawY - initialTouchY).toInt()
                listener?.onMove(initialX + dx, initialY + dy)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (abs(event.rawX - initialTouchX) < 10 && abs(event.rawY - initialTouchY) < 10) {
                    listener?.onToggle()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}