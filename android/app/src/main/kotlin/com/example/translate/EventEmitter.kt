package com.example.translate

import android.os.Handler
import android.os.Looper
import io.flutter.plugin.common.EventChannel

object EventEmitter {
    private var eventSink: EventChannel.EventSink? = null
    private val handler = Handler(Looper.getMainLooper())

    fun setEventSink(sink: EventChannel.EventSink?) {
        eventSink = sink
    }

    fun emit(data: Any) {
        handler.post { eventSink?.success(data) }
    }
}