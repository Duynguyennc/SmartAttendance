package com.example.smartattendance.ui.scanner

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

class FaceBoxOverlay(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private val lock = Any()
    private val paint = Paint().apply {
        color = Color.GREEN // Màu của khung
        style = Paint.Style.STROKE
        strokeWidth = 5.0f // Độ dày
        isAntiAlias = true
    }

    private var faceBounds: Rect? = null

    // Hàm để ScannerActivity gửi tọa độ khuôn mặt vào đây
    fun updateFace(rect: Rect?) {
        synchronized(lock) {
            faceBounds = rect
        }
        postInvalidate() // Ra lệnh cho View vẽ lại ngay lập tức
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        synchronized(lock) {
            faceBounds?.let { rect ->
                // Vẽ khung vuông bao quanh khuôn mặt
                canvas.drawRect(rect, paint)
            }
        }
    }
}