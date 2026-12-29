package com.example.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Accessibility service scoped at runtime by [ActionEngine] to the resolved App Details
 * Settings package (or any package ending in `.settings`), without `isAccessibilityTool="true"`.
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
        // ActionEngine polls the active Settings window only while a user action runs.
    }

    override fun onInterrupt() {
        ActionEngine.cancelCurrentAction()
    }

    override fun onDestroy() {
        ActionEngine.detachService(this)
        super.onDestroy()
    }
}
