package com.example.translate

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class ScreenTranslatorService : Service() {

    companion object {
        const val CHANNEL_ID = "screen_translator_channel"
        const val NOTIF_ID = 1001
        const val ACTION_STOP = "action_stop_service"
        const val ACTION_TOGGLE_HIDE = "action_toggle_hide"
        var instance: ScreenTranslatorService? = null
    }

    data class TextBlockData(
        var text: String, val rect: Rect, var translatedText: String? = null,
        val isBold: Boolean = false, val fontSize: Float = 16f,
        val textColor: Int = Color.WHITE, val bgColor: Int = Color.BLACK,
        val isVertical: Boolean = false
    )

    private lateinit var mediaProjectionManager: MediaProjectionManager
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val uiHandler = Handler(Looper.getMainLooper())
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null

    private val textRecognizer = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())

    private var windowManager: WindowManager? = null
    private var overlayView: OverlayView? = null

    private var rulerWidth: Int = 0
    private var rulerHeight: Int = 0
    private var screenDensity: Int = 0

    private var isProcessing = AtomicBoolean(false)
    private var isHiddenByNotification = false

    @Volatile private var currentSessionId: Long = 0
    @Volatile private var shouldCaptureNow = false

    private val watchdogRunnable = Runnable { if (isProcessing.get()) isProcessing.set(false) }
    private val captureRunnable = Runnable { shouldCaptureNow = true }

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannel()
        startBackgroundThread()

        mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        measureScreenRuler()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        measureScreenRuler()
        if (mediaProjection != null) {
            stopMediaProjection()
            startCapture()
        }
    }

    private fun measureScreenRuler() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager!!.currentWindowMetrics
            val bounds = metrics.bounds
            rulerWidth = bounds.width()
            rulerHeight = bounds.height()
        } else {
            val metrics = android.util.DisplayMetrics()
            windowManager!!.defaultDisplay.getRealMetrics(metrics)
            rulerWidth = metrics.widthPixels
            rulerHeight = metrics.heightPixels
        }
        screenDensity = resources.displayMetrics.densityDpi
    }

    private fun startBackgroundThread() {
        if (backgroundThread == null) {
            backgroundThread = HandlerThread("OCR_Background_Thread")
            backgroundThread?.start()
            backgroundHandler = Handler(backgroundThread!!.looper)
        }
    }

    fun updateOverlay(jsonString: String) {
        if (isHiddenByNotification) return
        uiHandler.post {
            try {
                overlayView?.updateData(jsonString)
                overlayView?.visibility = View.VISIBLE
            } catch (e: Exception) {}
        }
    }

    fun notifyUserInteraction() {
        currentSessionId = System.currentTimeMillis()
        uiHandler.removeCallbacks(captureRunnable)
        uiHandler.removeCallbacks(watchdogRunnable)
        shouldCaptureNow = false
        isProcessing.set(false)
        uiHandler.postAtFrontOfQueue {
            try {
                overlayView?.visibility = View.GONE
                overlayView?.clear()
            } catch (e: Exception) {}
        }
        uiHandler.postDelayed(captureRunnable, 1000)
    }

    @SuppressLint("UnsafeOptInUsageError")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopCapture(); stopSelf(); return START_NOT_STICKY }
        else if (intent?.action == ACTION_TOGGLE_HIDE) { toggleHideManually(); updateNotification(); return START_STICKY }

        startForegroundServiceWithNotification()

        val resultCode = intent?.getIntExtra("resultCode", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data = intent?.getParcelableExtra<Intent>("data")

        if (resultCode == Activity.RESULT_OK && data != null) {
            stopMediaProjection()
            mediaProjection = mediaProjectionManager.getMediaProjection(resultCode, data)
            mediaProjection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { super.onStop(); stopCapture(); stopSelf() }
            }, uiHandler)
            setupOverlay()
            startCapture()
            uiHandler.postDelayed(captureRunnable, 1000)
        }
        return START_STICKY
    }

    private fun toggleHideManually() {
        isHiddenByNotification = !isHiddenByNotification
        uiHandler.post {
            if (isHiddenByNotification) {
                overlayView?.visibility = View.GONE
                overlayView?.clear()
                uiHandler.removeCallbacks(captureRunnable)
                shouldCaptureNow = false
            } else { notifyUserInteraction() }
        }
        updateNotification()
    }

    private fun startForegroundServiceWithNotification() {
        val notification = createNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, createNotification())
    }

    private fun createNotification(): Notification {
        val toggleIntent = Intent(this, ScreenTranslatorService::class.java).apply { action = ACTION_TOGGLE_HIDE }
        val togglePendingIntent = PendingIntent.getService(this, 0, toggleIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = Intent(this, ScreenTranslatorService::class.java).apply { action = ACTION_STOP }
        val stopPendingIntent = PendingIntent.getService(this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID).setContentTitle("Screen Translator").setContentText("Đang chạy").setSmallIcon(android.R.drawable.ic_menu_camera).setOngoing(true).addAction(android.R.drawable.ic_menu_view, "Bật/Tắt", togglePendingIntent).addAction(android.R.drawable.ic_menu_close_clear_cancel, "Thoát", stopPendingIntent).build()
    }

    private fun setupOverlay() {
        if (overlayView != null) return
        overlayView = OverlayView(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        windowManager?.addView(overlayView, params)
    }

    @SuppressLint("WrongConstant")
    private fun startCapture() {
        if (mediaProjection == null) return
        measureScreenRuler()
        imageReader = ImageReader.newInstance(rulerWidth, rulerHeight, PixelFormat.RGBA_8888, 3)
        virtualDisplay = mediaProjection?.createVirtualDisplay("ScreenCapture", rulerWidth, rulerHeight, screenDensity, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader?.surface, null, backgroundHandler)

        imageReader?.setOnImageAvailableListener({ reader ->
            if (!shouldCaptureNow) {
                try {
                    var img = reader.acquireLatestImage()
                    while (img != null) { img.close(); img = reader.acquireNextImage() }
                } catch (e: Exception) {}
                return@setOnImageAvailableListener
            }

            backgroundHandler?.post {
                if (shouldCaptureNow && !isProcessing.get()) {
                    val image = try { reader.acquireLatestImage() } catch (e: Exception) { null }
                    if (image != null) {
                        if (isProcessing.compareAndSet(false, true)) {
                            shouldCaptureNow = false
                            uiHandler.postDelayed(watchdogRunnable, 3000)
                            processImage(image)
                        } else { image.close() }
                    }
                }
            }
        }, backgroundHandler)
    }

    private fun imageToBitmap(image: Image): Bitmap? {
        try {
            val planes = image.planes
            val buffer = planes[0].buffer
            val pixelStride = planes[0].pixelStride
            val rowStride = planes[0].rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val bitmap = Bitmap.createBitmap(image.width + rowPadding / pixelStride, image.height, Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(buffer)
            val cropped = Bitmap.createBitmap(bitmap, 0, 0, rulerWidth, rulerHeight)
            if (cropped != bitmap) bitmap.recycle()
            return cropped
        } catch (e: Exception) { return null }
    }

    private fun processImage(image: Image) {
        val captureSessionId = currentSessionId
        var bitmap: Bitmap? = null

        try {
            bitmap = imageToBitmap(image)
            image.close()

            if (currentSessionId != captureSessionId || bitmap == null) {
                bitmap?.recycle()
                resetProcessingState()
                return
            }

            val imgW = bitmap.width
            val imgH = bitmap.height
            val inputImage = InputImage.fromBitmap(bitmap, 0)

            textRecognizer.process(inputImage).addOnSuccessListener { visionText ->
                if (currentSessionId != captureSessionId) return@addOnSuccessListener

                val rawBlocks = ArrayList<TextBlockData>()
                for (block in visionText.textBlocks) {
                    val frame = block.boundingBox ?: continue
                    val mappedRect = Rect(frame.left, frame.top, frame.right, frame.bottom)

                    if (mappedRect.height() < 5 || mappedRect.width() < 5) continue
                    if (!isValidText(block.text)) continue

                    val colors = extractColorsDominant(bitmap, mappedRect)

                    // --- FIX 1: TÍNH CỠ CHỮ CHUẨN XÁC ---
                    // Không lấy chiều cao cả khối, mà lấy chiều cao trung bình của các dòng
                    var avgLineHeight = mappedRect.height().toFloat()
                    if (block.lines.isNotEmpty()) {
                        var totalH = 0
                        for (line in block.lines) {
                            val lineBox = line.boundingBox
                            if (lineBox != null) totalH += lineBox.height()
                        }
                        avgLineHeight = (totalH / block.lines.size).toFloat()
                    }
                    // -------------------------------------

                    rawBlocks.add(TextBlockData(block.text, mappedRect, null, false, avgLineHeight, colors.second, colors.first))
                }

                // Gộp khối với tham số hợp lý hơn
                val merged = mergeTextBlocks2Pass(rawBlocks)

                val finalBlocks = merged.map {
                    if (!isCJK(it.text)) it.copy(isVertical = false) else it
                }

                val sorted = finalBlocks.sortedByDescending { it.rect.bottom }

                if (currentSessionId == captureSessionId) {
                    sendBlocksToFlutter(sorted, imgW, imgH)
                }
            }.addOnCompleteListener {
                bitmap.recycle()
                resetProcessingState()
            }.addOnFailureListener {
                bitmap.recycle()
                resetProcessingState()
            }

        } catch (e: Exception) {
            bitmap?.recycle()
            try { image.close() } catch (ex: Exception) {}
            resetProcessingState()
        }
    }

    private fun resetProcessingState() {
        isProcessing.set(false)
        uiHandler.removeCallbacks(watchdogRunnable)
    }

    private fun isValidText(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        if (isCJK(t)) return true
        if (t.length < 2) return false
        val urlPattern = Regex(".*(http|www\\.|\\.com|\\.net|\\.org|\\.vn|\\.info|\\.io|\\.html|\\.php|\\.jpg|\\.png|@).*")
        if (t.lowercase().matches(urlPattern)) return false
        if (t.matches(Regex("^[\\p{Punct}\\d\\s]+$"))) return false
        return true
    }

    private fun sendBlocksToFlutter(blocks: List<TextBlockData>, imgW: Int, imgH: Int) {
        val blocksJson = blocks.map { block ->
            val safeText = block.text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").trim()
            "{\"text\":\"$safeText\",\"translated_text\":\"${block.translatedText ?: safeText}\",\"left\":${block.rect.left},\"top\":${block.rect.top},\"width\":${block.rect.width()},\"height\":${block.rect.height()},\"bg_color\":${block.bgColor},\"text_color\":${block.textColor},\"font_size\":${block.fontSize},\"is_vertical\":${block.isVertical}}"
        }.joinToString(",")
        val finalJson = "{\"img_w\":$imgW, \"img_h\":$imgH, \"blocks\":[$blocksJson]}"
        EventEmitter.emit(finalJson)
    }

    private fun isCJK(text: String): Boolean {
        for (char in text) {
            val block = Character.UnicodeBlock.of(char)
            if (block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
                block == Character.UnicodeBlock.HIRAGANA ||
                block == Character.UnicodeBlock.KATAKANA ||
                block == Character.UnicodeBlock.HANGUL_SYLLABLES ||
                block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION ||
                block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS) {
                return true
            }
        }
        return false
    }

    private fun mergeTextBlocks2Pass(rawBlocks: List<TextBlockData>): List<TextBlockData> {
        if (rawBlocks.isEmpty()) return emptyList()

        val cjkBlocks = ArrayList<TextBlockData>()
        val latinBlocks = ArrayList<TextBlockData>()
        for (block in rawBlocks) {
            if (isCJK(block.text)) cjkBlocks.add(block) else latinBlocks.add(block)
        }
        val finalMerged = ArrayList<TextBlockData>()

        // 1. CJK (Giữ nguyên logic cũ vì ổn rồi)
        if (cjkBlocks.isNotEmpty()) {
            val sorted = cjkBlocks.sortedWith(compareBy({ -it.rect.right }, { it.rect.top }))
            val visited = BooleanArray(sorted.size)
            for (i in sorted.indices) {
                if (visited[i]) continue
                var current = sorted[i]
                visited[i] = true
                for (j in i + 1 until sorted.size) {
                    if (visited[j]) continue
                    val next = sorted[j]
                    val charWidth = current.rect.width().toFloat()
                    val xDiff = abs(current.rect.centerX() - next.rect.centerX())
                    val allowedXDiff = max(charWidth, next.rect.width().toFloat()) * 0.6
                    val vGap = next.rect.top - current.rect.bottom
                    val maxGap = max(current.rect.height(), next.rect.height()) * 3.0

                    if (xDiff < allowedXDiff && vGap < maxGap && vGap > -20) {
                        val newRect = Rect(min(current.rect.left, next.rect.left), current.rect.top, max(current.rect.right, next.rect.right), next.rect.bottom)
                        val newText = current.text + next.text
                        current = current.copy(text = newText, rect = newRect, isVertical = true)
                        visited[j] = true
                    }
                }
                finalMerged.add(current.copy(isVertical = true))
            }
        }

        // 2. LATIN (CẦN SỬA ĐỂ TÁCH ĐOẠN VĂN)
        if (latinBlocks.isNotEmpty()) {
            // PASS 1: GỘP NGANG (Giữ nguyên)
            val sortedY = latinBlocks.sortedWith(compareBy({ it.rect.top }, { it.rect.left }))
            val mergedHorizontal = ArrayList<TextBlockData>()
            val visitedH = BooleanArray(sortedY.size)

            for (i in sortedY.indices) {
                if (visitedH[i]) continue
                var current = sortedY[i]
                visitedH[i] = true

                for (j in i + 1 until sortedY.size) {
                    if (visitedH[j]) continue
                    val next = sortedY[j]
                    val centerY1 = current.rect.centerY()
                    val centerY2 = next.rect.centerY()
                    val heightAvg = (current.rect.height() + next.rect.height()) / 2

                    if (abs(centerY1 - centerY2) < heightAvg / 2) {
                        val gapX = next.rect.left - current.rect.right
                        if (gapX < heightAvg * 2.5 && gapX > -50) {
                            val newRect = Rect(current.rect.left, min(current.rect.top, next.rect.top), next.rect.right, max(current.rect.bottom, next.rect.bottom))
                            val newText = current.text + " " + next.text
                            current = current.copy(text = newText, rect = newRect)
                            visitedH[j] = true
                        }
                    }
                }
                mergedHorizontal.add(current)
            }

            // PASS 2: GỘP DỌC (NỚI LỎNG ĐIỀU KIỆN)
            val sortedPass2 = mergedHorizontal.sortedWith(compareBy({ it.rect.top }, { it.rect.left }))
            val visitedV = BooleanArray(sortedPass2.size)

            for (i in sortedPass2.indices) {
                if (visitedV[i]) continue
                var current = sortedPass2[i]
                visitedV[i] = true

                for (j in i + 1 until sortedPass2.size) {
                    if (visitedV[j]) continue
                    val next = sortedPass2[j]

                    val vGap = next.rect.top - current.rect.bottom
                    val lineHeight = current.fontSize // Dùng fontSize đã tính chuẩn ở bước trên

                    // --- NỚI LỎNG: Cho phép khoảng cách dòng lớn hơn ---
                    // 1.3 lần chiều cao dòng là khoảng cách chuẩn của Paragraph
                    val allowedGap = lineHeight * 1.3

                    // Check lề trái
                    val alignDiff = abs(next.rect.left - current.rect.left)
                    val allowedAlign = lineHeight * 0.8 // Nới lỏng check lề chút xíu

                    // Check cỡ chữ (vẫn phải giữ để không gộp Tiêu đề)
                    val sizeRatio = min(current.fontSize, next.fontSize) / max(current.fontSize, next.fontSize)

                    if (vGap < allowedGap && vGap > -lineHeight/2 &&
                        alignDiff < allowedAlign &&
                        sizeRatio > 0.75) { // Chênh lệch cỡ chữ < 25% là gộp

                        val newRect = Rect(min(current.rect.left, next.rect.left), current.rect.top, max(current.rect.right, next.rect.right), next.rect.bottom)
                        val newText = current.text + " " + next.text
                        // Giữ fontSize của dòng trên
                        current = current.copy(text = newText, rect = newRect)
                        visitedV[j] = true
                    }
                }
                finalMerged.add(current)
            }
        }
        return finalMerged
    }

    private fun extractColorsDominant(bitmap: Bitmap, rect: Rect): Pair<Int, Int> {
        try {
            val w = bitmap.width
            val h = bitmap.height
            val pad = 2
            val left = (rect.left - pad).coerceIn(0, w - 1)
            val top = (rect.top - pad).coerceIn(0, h - 1)
            val right = (rect.right + pad).coerceIn(0, w - 1)
            val bottom = (rect.bottom + pad).coerceIn(0, h - 1)

            val bgPixels = ArrayList<Int>()
            bgPixels.add(bitmap.getPixel(left, top))
            bgPixels.add(bitmap.getPixel(right, top))
            bgPixels.add(bitmap.getPixel(left, bottom))
            bgPixels.add(bitmap.getPixel(right, bottom))
            bgPixels.add(bitmap.getPixel((left + right) / 2, top))
            bgPixels.add(bitmap.getPixel((left + right) / 2, bottom))
            bgPixels.add(bitmap.getPixel(left, (top + bottom) / 2))
            bgPixels.add(bitmap.getPixel(right, (top + bottom) / 2))

            var rBg = 0; var gBg = 0; var bBg = 0
            for (px in bgPixels) {
                rBg += Color.red(px)
                gBg += Color.green(px)
                bBg += Color.blue(px)
            }
            val finalBgColor = Color.rgb(rBg / bgPixels.size, gBg / bgPixels.size, bBg / bgPixels.size)
            val bgLum = calculateLuminance(finalBgColor)

            val centerX = rect.centerX().coerceIn(0, w - 1)
            val centerY = rect.centerY().coerceIn(0, h - 1)
            var bestTextColor = if (bgLum > 128) Color.BLACK else Color.WHITE
            var maxDiff = 0.0

            for (dy in -2..2) {
                for (dx in -2..2) {
                    val pxX = (centerX + dx).coerceIn(0, w - 1)
                    val pxY = (centerY + dy).coerceIn(0, h - 1)
                    val pxColor = bitmap.getPixel(pxX, pxY)
                    val diff = colorDifference(pxColor, finalBgColor)
                    if (diff > maxDiff) {
                        maxDiff = diff
                        bestTextColor = pxColor
                    }
                }
            }

            if (maxDiff < 40.0) {
                bestTextColor = if (bgLum > 128) Color.BLACK else Color.WHITE
            }

            return Pair(finalBgColor, bestTextColor)
        } catch (e: Exception) { return Pair(Color.WHITE, Color.BLACK) }
    }

    private fun calculateLuminance(color: Int): Double {
        return (Color.red(color) * 0.299 + Color.green(color) * 0.587 + Color.blue(color) * 0.114)
    }

    private fun colorDifference(c1: Int, c2: Int): Double {
        val r = Color.red(c1) - Color.red(c2)
        val g = Color.green(c1) - Color.green(c2)
        val b = Color.blue(c1) - Color.blue(c2)
        return sqrt((r*r + g*g + b*b).toDouble())
    }

    private fun stopMediaProjection() {
        try {
            virtualDisplay?.release(); virtualDisplay = null
            imageReader?.setOnImageAvailableListener(null, null); imageReader?.close(); imageReader = null
            mediaProjection?.stop(); mediaProjection = null
        } catch (e: Exception) {}
    }

    private fun stopCapture() {
        stopMediaProjection()
        try {
            uiHandler.removeCallbacks(captureRunnable)
            uiHandler.removeCallbacks(watchdogRunnable)
            if (overlayView != null) { windowManager?.removeView(overlayView); overlayView = null }
            backgroundThread?.quitSafely()
            backgroundThread = null; backgroundHandler = null; instance = null
        } catch (e: Exception) {}
    }

    override fun onDestroy() { stopCapture(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(CHANNEL_ID, "Screen Translator", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(channel)
        }
    }
}