package com.midframe.app

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * Tells the live test which app is in front and lets it show the overlay. It has no access
 * to window content. It turns itself off after every test, see [Live.end].
 */
class FrontAppService : AccessibilityService() {
    companion object {
        /** The running service, or null while it is off. Main thread only. */
        var instance: FrontAppService? = null
            private set
    }

    override fun onServiceConnected() {
        if (Live.wasCutShort(this)) {
            // The process died during a test and Android brought the service back.
            note("live: the process died during a test, service turned off")
            disableSelf()
            return
        }
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            Live.inFront(event.packageName?.toString(), event.className?.toString())
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        Live.end("the accessibility service was turned off")
        return false
    }
}
