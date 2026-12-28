package com.example.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Accessibility service strictly scoped to `com.android.settings` (configured in
 * `res/xml/maintenance_accessibility_config.xml`) without `isAccessibilityTool="true"`.
 *
 * Does NOT read, record, or transmit screen contents in the background. It only attaches to
 * [ActionEngine] so explicit user-triggered Force Stop and Clear Cache actions can execute on
 * an app chosen by the user.
 */
class MaintenanceAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        ActionEngine.attachService(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Deliberately no background reading or logging of events.
        // ActionEngine polls the active com.android.settings window only while a user action runs.
    }

    override fun onInterrupt() {
        ActionEngine.cancelCurrentAction()
    }

    override fun onDestroy() {
        ActionEngine.detachService(this)
        super.onDestroy()
    }
}
