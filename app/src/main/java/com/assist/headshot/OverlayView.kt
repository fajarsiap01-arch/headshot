package com.assist.headshot

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

class OverlayView(context: Context) : View(context) {
    private val box = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.RED; style = Paint.Style.STROKE; strokeWidth = 4f
    }
    private val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.YELLOW; style = Paint.Style.FILL; strokeWidth = 3f
    }

    @Volatile var target: Detection? = null
    var screenW = 1; var screenH = 1

    override fun onDraw(canvas: Canvas) {
        val t = target ?: return
        val x = t.x * screenW; val y = t.y * screenH
        val w = t.w * screenW; val h = t.h * screenH
        canvas.drawRect(x, y, x + w, y + h, box)
        val cx = x + w/2; val cy = y + h/2
        canvas.drawLine(cx - 24, cy, cx + 24, cy, cross)
        canvas.drawLine(cx, cy - 24, cx, cy + 24, cross)
    }
}