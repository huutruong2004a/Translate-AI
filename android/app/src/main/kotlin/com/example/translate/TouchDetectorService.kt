package com.example.translate

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.util.Log

class TouchDetectorService : AccessibilityService() {
    companion object {
        var instance: TouchDetectorService? = null
    }

    override fun onServiceConnected() { instance = this }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        // --- FIX QUAN TRỌNG: CHẶN VÒNG LẶP VÔ TẬN ---
        // Nếu sự kiện thay đổi màn hình đến từ chính App này (do vẽ Overlay)
        // Thì LỜ ĐI NGAY LẬP TỨC.
        if (event.packageName != null && event.packageName.toString().contains("com.example.translate")) {
            return
        }

        // Chỉ bắt các hành động thực sự của người dùng
        val eventType = event.eventType
        if (eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START ||
            eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_END ||
            // Vẫn bắt content changed của app khác (ví dụ web tải xong), nhưng đã lọc app mình ở trên
            eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {

            // Báo cho Service chính: "Có biến! Ẩn Overlay đi, chờ tĩnh rồi chụp lại"
            ScreenTranslatorService.instance?.notifyUserInteraction()
        }
    }

    override fun onInterrupt() {}
}