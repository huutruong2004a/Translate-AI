package com.example.translate

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

class OverlayView(context: Context) : View(context) {

    private val paintBox = Paint().apply {
        style = Paint.Style.FILL
        isAntiAlias = true
        alpha = 255 // Độ đậm 100% để che kín chữ gốc
    }

    private val textPaint = TextPaint().apply {
        isAntiAlias = true
        style = Paint.Style.FILL
        isFakeBoldText = true
    }

    // Giới hạn font size tối đa (tránh chữ tiêu đề quá to choán màn hình)
    private val MAX_FONT_SIZE = 60f

    private var blocks: ArrayList<ProcessedBlock> = ArrayList()

    data class ProcessedBlock(
        val finalBgRect: RectF,
        val staticLayout: StaticLayout,
        val bgColor: Int,
        val textColor: Int,
        val xOffset: Float,
        val yOffset: Float
    )

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun clear() {
        blocks.clear()
        invalidate()
    }

    fun updateData(jsonString: String) {
        val viewW = this.width.toFloat()
        val viewH = this.height.toFloat()
        if (viewW == 0f || viewH == 0f) return

        val newBlocks = ArrayList<ProcessedBlock>()
        try {
            val json = JSONObject(jsonString)
            val array = json.optJSONArray("blocks") ?: return

            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val rawText = item.optString("translated_text", item.optString("text"))
                if (rawText.trim().isEmpty()) continue

                val rawLeft = item.optDouble("left").toFloat()
                val rawTop = item.optDouble("top").toFloat()
                val rawWidth = item.optDouble("width").toFloat()
                val rawHeight = item.optDouble("height").toFloat()
                val rawBgColor = item.optInt("bg_color", Color.BLACK)

                // Lấy màu chữ chuẩn từ Service gửi xuống (thay vì tự đoán)
                val rawTextColor = item.optInt("text_color", Color.WHITE)

                val isVertical = item.optBoolean("is_vertical", false)
                val originalFontSize = item.optDouble("font_size", 20.0).toFloat()

                // Gán màu trực tiếp
                paintBox.color = rawBgColor
                textPaint.color = rawTextColor

                val finalBgRect = RectF(rawLeft, rawTop, rawLeft + rawWidth, rawTop + rawHeight)
                val padding = 10f

                var textToDraw = rawText
                var staticLayout: StaticLayout? = null

                if (isVertical) {
                    // --- XỬ LÝ CHỮ DỌC ---
                    textToDraw = rawText.replace(" ", "\n")
                    textPaint.textSize = originalFontSize // Giữ nguyên cỡ gốc

                    val requiredWidth = textPaint.textSize * 1.5f + padding * 2
                    val centerX = finalBgRect.centerX()
                    finalBgRect.left = centerX - requiredWidth / 2
                    finalBgRect.right = centerX + requiredWidth / 2
                    finalBgRect.bottom = max(finalBgRect.bottom, finalBgRect.top + rawHeight)

                    val layoutW = (finalBgRect.width() - padding * 2).toInt()
                    val safeLayoutW = if (layoutW < 1) 1 else layoutW
                    staticLayout = createStaticLayout(textToDraw, textPaint, safeLayoutW, 0.8f)
                } else {
                    // --- XỬ LÝ CHỮ NGANG (LATIN) ---

                    // 1. Cỡ chữ: Giới hạn trần để không quá khổng lồ
                    textPaint.textSize = min(originalFontSize, MAX_FONT_SIZE)
                    if (textPaint.textSize < 14f) textPaint.textSize = 14f

                    // 2. Tính toán độ mở rộng khung
                    val measuredLineW = textPaint.measureText(textToDraw)
                    val maxScreenW = viewW - 20f

                    // Cho phép khung giãn ra tối đa bằng màn hình để chứa hết chữ
                    var targetBoxWidth = max(rawWidth, min(measuredLineW + 20f, maxScreenW))

                    val centerX = rawLeft + rawWidth / 2
                    finalBgRect.left = centerX - targetBoxWidth / 2
                    finalBgRect.right = centerX + targetBoxWidth / 2

                    // Chống tràn màn hình
                    if (finalBgRect.left < 10f) {
                        finalBgRect.left = 10f
                        finalBgRect.right = finalBgRect.left + targetBoxWidth
                    }
                    if (finalBgRect.right > viewW - 10f) {
                        finalBgRect.right = viewW - 10f
                        finalBgRect.left = finalBgRect.right - targetBoxWidth
                    }

                    finalBgRect.top = rawTop

                    staticLayout = createStaticLayout(textToDraw, textPaint, finalBgRect.width().toInt(), 1.0f)
                }

                // Tự động giãn chiều cao theo nội dung thực tế
                val textHeight = staticLayout!!.height.toFloat()
                val contentHeight = textHeight + padding * 1.6f

                finalBgRect.bottom = finalBgRect.top + contentHeight

                // Inset âm để mở rộng vùng nền che kín chữ gốc
                finalBgRect.inset(-6f, -4f)

                // Căn giữa chữ vào khung
                val xOffset = finalBgRect.left + 6f + (finalBgRect.width() - 12f)/2 - staticLayout!!.width/2
                val yOffset = finalBgRect.top + 4f + (finalBgRect.height() - 8f)/2 - staticLayout!!.height/2

                newBlocks.add(ProcessedBlock(finalBgRect, staticLayout, rawBgColor, rawTextColor, xOffset, yOffset))
            }
            blocks = newBlocks
            invalidate()
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun createStaticLayout(text: String, paint: TextPaint, width: Int, spacingMult: Float): StaticLayout {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setLineSpacing(0f, spacingMult)
                .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                .build()
        } else {
            @Suppress("DEPRECATION")
            return StaticLayout(text, paint, width, Layout.Alignment.ALIGN_NORMAL, spacingMult, 0f, false)
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        super.onDraw(canvas)
        for (block in blocks) {
            paintBox.color = block.bgColor
            // Bo góc 12f cho mềm mại
            canvas.drawRoundRect(block.finalBgRect, 12f, 12f, paintBox)
            canvas.save()
            canvas.translate(block.xOffset, block.yOffset)
            textPaint.color = block.textColor
            block.staticLayout.draw(canvas)
            canvas.restore()
        }
    }

    // Hàm cũ (Giữ lại để tham khảo, không dùng trong logic chính nữa)
    private fun isBrightColor(color: Int): Boolean {
        if (color == Color.TRANSPARENT) return true
        val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
        return (0.299 * r + 0.587 * g + 0.114 * b) >= 128
    }
}