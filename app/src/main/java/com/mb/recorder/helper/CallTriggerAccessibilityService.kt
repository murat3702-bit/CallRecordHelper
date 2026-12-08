package com.mb.recorder.helper

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

class CallTriggerAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString().orEmpty()
        if (pkg.isBlank()) return
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: CallTriggerAccessibilityService? = null
            private set

        fun isEnabled(): Boolean = instance != null
    }
}
