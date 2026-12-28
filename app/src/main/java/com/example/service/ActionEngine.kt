package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import com.example.domain.action.ProtectedAppsPolicy
import com.example.domain.model.MaintenanceActionResult
import com.example.domain.model.MaintenanceActionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ActionExecutionOutcome(
    val packageName: String,
    val appLabel: String,
    val actionType: MaintenanceActionType,
    val result: MaintenanceActionResult,
    val reasonCode: String,
    val timestampMillis: Long = System.currentTimeMillis(),
)

/**
 * Executes strictly two user-initiated actions inside Android Settings (`com.android.settings`):
 * - [MaintenanceActionType.FORCE_STOP]
 * - [MaintenanceActionType.CLEAR_CACHE]
 *
 * Never stores screen text, node trees, or screenshots. Every click is gated on foreground
 * package == `com.android.settings`, with a 3s step budget (+1 retry after 500ms) and a 15s
 * overall timeout. Protected system packages are refused before Settings is opened.
 */
object ActionEngine {

    const val SETTINGS_PACKAGE = "com.android.settings"
    private const val STEP_BUDGET_MS = 3_000L
    private const val STEP_RETRY_DELAY_MS = 500L
    private const val TOTAL_BUDGET_MS = 15_000L
    private const val POLL_INTERVAL_MS = 220L

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _latestOutcome = MutableStateFlow<ActionExecutionOutcome?>(null)
    val latestOutcome: StateFlow<ActionExecutionOutcome?> = _latestOutcome.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var serviceRef: MaintenanceAccessibilityService? = null

    private var onOutcomeCallback: ((ActionExecutionOutcome) -> Unit)? = null

    fun attachService(service: MaintenanceAccessibilityService) {
        serviceRef = service
    }

    fun detachService(service: MaintenanceAccessibilityService) {
        if (serviceRef === service) {
            cancelCurrentAction()
            serviceRef = null
        }
    }

    fun setOutcomeListener(listener: ((ActionExecutionOutcome) -> Unit)?) {
        onOutcomeCallback = listener
    }

    fun clearLatestOutcome() {
        _latestOutcome.value = null
    }

    fun cancelCurrentAction() {
        activeJob?.cancel()
        activeJob = null
        _isRunning.value = false
    }

    fun startAction(
        context: Context,
        packageName: String,
        appLabel: String,
        actionType: MaintenanceActionType,
        defaultLauncherPackage: String?,
        enabledImePackages: Set<String> = emptySet(),
        userProtectedPackages: Set<String> = emptySet(),
    ): Boolean {
        val protection = ProtectedAppsPolicy.evaluate(
            packageName = packageName,
            selfPackageName = context.packageName,
            defaultLauncherPackage = defaultLauncherPackage,
            enabledImePackages = enabledImePackages,
            userProtectedPackages = userProtectedPackages,
        )
        if (protection.isProtected) {
            publishOutcome(
                ActionExecutionOutcome(
                    packageName = packageName,
                    appLabel = appLabel,
                    actionType = actionType,
                    result = MaintenanceActionResult.NOT_SUPPORTED,
                    reasonCode = "protected_app",
                )
            )
            return false
        }

        val svc = serviceRef
        if (svc == null) {
            publishOutcome(
                ActionExecutionOutcome(
                    packageName = packageName,
                    appLabel = appLabel,
                    actionType = actionType,
                    result = MaintenanceActionResult.FAILED,
                    reasonCode = "service_not_enabled",
                )
            )
            return false
        }

        cancelCurrentAction()
        _isRunning.value = true

        // Launch App Details directly from TV Rescue (never navigate through Settings home)
        val launched = runCatching {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            context.startActivity(intent)
            true
        }.getOrDefault(false)

        if (!launched) {
            _isRunning.value = false
            publishOutcome(
                ActionExecutionOutcome(
                    packageName = packageName,
                    appLabel = appLabel,
                    actionType = actionType,
                    result = MaintenanceActionResult.NOT_SUPPORTED,
                    reasonCode = "app_details_unavailable",
                )
            )
            return false
        }

        activeJob = engineScope.launch {
            val startedAt = System.currentTimeMillis()
            val deadlineMs = startedAt + TOTAL_BUDGET_MS
            var outcome: ActionExecutionOutcome
            try {
                // Wait briefly for com.android.settings to reach foreground
                val inSettings = waitForSettingsForeground(svc, minOf(deadlineMs, startedAt + STEP_BUDGET_MS))
                outcome = if (!inSettings) {
                    ActionExecutionOutcome(
                        packageName = packageName,
                        appLabel = appLabel,
                        actionType = actionType,
                        result = MaintenanceActionResult.FAILED,
                        reasonCode = "settings_not_foreground",
                    )
                } else when (actionType) {
                    MaintenanceActionType.FORCE_STOP -> executeForceStop(svc, packageName, appLabel, deadlineMs)
                    MaintenanceActionType.CLEAR_CACHE -> executeClearCache(svc, packageName, appLabel, deadlineMs)
                }
            } catch (e: CancellationException) {
                outcome = ActionExecutionOutcome(
                    packageName = packageName,
                    appLabel = appLabel,
                    actionType = actionType,
                    result = MaintenanceActionResult.FAILED,
                    reasonCode = "cancelled",
                )
                returnToTvRescue(svc, context.packageName)
                _isRunning.value = false
                publishOutcome(outcome)
                throw e
            } catch (_: Throwable) {
                outcome = ActionExecutionOutcome(
                    packageName = packageName,
                    appLabel = appLabel,
                    actionType = actionType,
                    result = MaintenanceActionResult.FAILED,
                    reasonCode = "unexpected_error",
                )
            }

            returnToTvRescue(svc, context.packageName)
            _isRunning.value = false
            publishOutcome(outcome)
        }
        return true
    }

    private suspend fun executeForceStop(
        svc: MaintenanceAccessibilityService,
        packageName: String,
        appLabel: String,
        deadlineMs: Long,
    ): ActionExecutionOutcome {
        val forceStopNode = findNodeWithRetry(
            svc = svc,
            deadlineMs = deadlineMs,
            textCandidates = FORCE_STOP_LABELS,
            viewIds = FORCE_STOP_VIEW_IDS,
        ) ?: return fail(packageName, appLabel, MaintenanceActionType.FORCE_STOP, "force_stop_not_found")

        if (!forceStopNode.isEnabled) {
            return ActionExecutionOutcome(
                packageName = packageName,
                appLabel = appLabel,
                actionType = MaintenanceActionType.FORCE_STOP,
                result = MaintenanceActionResult.NOT_SUPPORTED,
                reasonCode = "force_stop_disabled",
            )
        }

        if (!verifySettingsAndClick(svc, forceStopNode)) {
            return fail(packageName, appLabel, MaintenanceActionType.FORCE_STOP, "force_stop_click_failed")
        }

        val okNode = findNodeWithRetry(
            svc = svc,
            deadlineMs = deadlineMs,
            textCandidates = CONFIRM_OK_LABELS,
            viewIds = CONFIRM_OK_VIEW_IDS,
        ) ?: return fail(packageName, appLabel, MaintenanceActionType.FORCE_STOP, "confirm_dialog_not_found")

        if (!verifySettingsAndClick(svc, okNode)) {
            return fail(packageName, appLabel, MaintenanceActionType.FORCE_STOP, "confirm_click_failed")
        }

        // Verify confirmation: Force stop node is now disabled OR Open/Start button appears
        val confirmEnd = minOf(deadlineMs, System.currentTimeMillis() + STEP_BUDGET_MS)
        while (System.currentTimeMillis() < confirmEnd) {
            delay(POLL_INTERVAL_MS)
            val root = currentSettingsRoot(svc) ?: continue
            val currentForceStop = findNodeOnce(root, FORCE_STOP_LABELS, FORCE_STOP_VIEW_IDS)
            if (currentForceStop != null && !currentForceStop.isEnabled) {
                return ActionExecutionOutcome(
                    packageName = packageName,
                    appLabel = appLabel,
                    actionType = MaintenanceActionType.FORCE_STOP,
                    result = MaintenanceActionResult.DONE_CONFIRMED,
                    reasonCode = "confirmed_disabled",
                )
            }
            val openNode = findNodeOnce(root, OPEN_LABELS, emptyList())
            if (currentForceStop == null && openNode != null) {
                return ActionExecutionOutcome(
                    packageName = packageName,
                    appLabel = appLabel,
                    actionType = MaintenanceActionType.FORCE_STOP,
                    result = MaintenanceActionResult.DONE_CONFIRMED,
                    reasonCode = "confirmed_stopped",
                )
            }
        }
        return fail(packageName, appLabel, MaintenanceActionType.FORCE_STOP, "verification_unconfirmed")
    }

    private suspend fun executeClearCache(
        svc: MaintenanceAccessibilityService,
        packageName: String,
        appLabel: String,
        deadlineMs: Long,
    ): ActionExecutionOutcome {
        // Optional hop: tap "Storage & cache" / "Storage" if Clear cache is not visible yet
        val directClearNode = findNodeOnce(
            root = currentSettingsRoot(svc),
            textCandidates = CLEAR_CACHE_LABELS,
            viewIds = CLEAR_CACHE_VIEW_IDS,
        )
        if (directClearNode == null) {
            val storageNode = findNodeWithRetry(
                svc = svc,
                deadlineMs = deadlineMs,
                textCandidates = STORAGE_ENTRY_LABELS,
                viewIds = emptyList(),
            )
            if (storageNode != null && storageNode.isEnabled) {
                verifySettingsAndClick(svc, storageNode)
                delay(300L)
            }
        }

        val clearCacheNode = findNodeWithRetry(
            svc = svc,
            deadlineMs = deadlineMs,
            textCandidates = CLEAR_CACHE_LABELS,
            viewIds = CLEAR_CACHE_VIEW_IDS,
        ) ?: return fail(packageName, appLabel, MaintenanceActionType.CLEAR_CACHE, "clear_cache_not_found")

        val cacheBefore = readCacheMetricToken(currentSettingsRoot(svc))

        if (!clearCacheNode.isEnabled) {
            val isZero = cacheBefore != null && isZeroBytesToken(cacheBefore)
            return ActionExecutionOutcome(
                packageName = packageName,
                appLabel = appLabel,
                actionType = MaintenanceActionType.CLEAR_CACHE,
                result = if (isZero) MaintenanceActionResult.DONE_CONFIRMED else MaintenanceActionResult.NOT_SUPPORTED,
                reasonCode = if (isZero) "already_zero" else "clear_cache_disabled",
            )
        }

        if (!verifySettingsAndClick(svc, clearCacheNode)) {
            return fail(packageName, appLabel, MaintenanceActionType.CLEAR_CACHE, "clear_cache_click_failed")
        }

        // Verify confirmation: cache reading changed or dropped to 0 B
        val confirmEnd = minOf(deadlineMs, System.currentTimeMillis() + STEP_BUDGET_MS)
        while (System.currentTimeMillis() < confirmEnd) {
            delay(POLL_INTERVAL_MS)
            val root = currentSettingsRoot(svc) ?: continue
            val cacheAfter = readCacheMetricToken(root)
            val btnAfter = findNodeOnce(root, CLEAR_CACHE_LABELS, CLEAR_CACHE_VIEW_IDS)
            val changed = cacheBefore != null && cacheAfter != null && cacheAfter != cacheBefore
            val becameZero = cacheAfter != null && isZeroBytesToken(cacheAfter)
            val becameDisabled = btnAfter != null && !btnAfter.isEnabled
            if (becameZero || changed || becameDisabled) {
                return ActionExecutionOutcome(
                    packageName = packageName,
                    appLabel = appLabel,
                    actionType = MaintenanceActionType.CLEAR_CACHE,
                    result = MaintenanceActionResult.DONE_CONFIRMED,
                    reasonCode = if (becameZero) "confirmed_zero" else "confirmed_changed",
                )
            }
        }
        return fail(packageName, appLabel, MaintenanceActionType.CLEAR_CACHE, "verification_unconfirmed")
    }

    private suspend fun waitForSettingsForeground(
        svc: MaintenanceAccessibilityService,
        limitMs: Long,
    ): Boolean {
        while (System.currentTimeMillis() < limitMs) {
            if (currentSettingsRoot(svc) != null) return true
            delay(POLL_INTERVAL_MS)
        }
        return false
    }

    private suspend fun findNodeWithRetry(
        svc: MaintenanceAccessibilityService,
        deadlineMs: Long,
        textCandidates: List<String>,
        viewIds: List<String>,
    ): AccessibilityNodeInfo? {
        val firstAttempt = pollForNode(svc, minOf(deadlineMs, System.currentTimeMillis() + STEP_BUDGET_MS), textCandidates, viewIds)
        if (firstAttempt != null) return firstAttempt
        if (System.currentTimeMillis() + STEP_RETRY_DELAY_MS >= deadlineMs) return null
        delay(STEP_RETRY_DELAY_MS)
        return pollForNode(svc, minOf(deadlineMs, System.currentTimeMillis() + STEP_BUDGET_MS), textCandidates, viewIds)
    }

    private suspend fun pollForNode(
        svc: MaintenanceAccessibilityService,
        limitMs: Long,
        textCandidates: List<String>,
        viewIds: List<String>,
    ): AccessibilityNodeInfo? {
        while (System.currentTimeMillis() < limitMs) {
            val root = currentSettingsRoot(svc)
            if (root != null) {
                val found = findNodeOnce(root, textCandidates, viewIds)
                if (found != null) return found
            }
            delay(POLL_INTERVAL_MS)
        }
        return null
    }

    private fun currentSettingsRoot(svc: MaintenanceAccessibilityService): AccessibilityNodeInfo? {
        val root = svc.rootInActiveWindow ?: return null
        return if (root.packageName?.toString() == SETTINGS_PACKAGE) root else null
    }

    /**
     * Mandatory pre-click guard: verify foreground package is still `com.android.settings`.
     */
    private fun verifySettingsAndClick(
        svc: MaintenanceAccessibilityService,
        node: AccessibilityNodeInfo,
    ): Boolean {
        if (currentSettingsRoot(svc) == null) return false
        val target = findClickableAncestor(node) ?: return false
        return runCatching { target.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isClickable) return cur
            cur = cur.parent
            depth++
        }
        return node
    }

    private fun findNodeOnce(
        root: AccessibilityNodeInfo?,
        textCandidates: List<String>,
        viewIds: List<String>,
    ): AccessibilityNodeInfo? {
        if (root == null) return null
        // 1) Text search first
        for (text in textCandidates) {
            val matches = runCatching { root.findAccessibilityNodeInfosByText(text) }.getOrNull().orEmpty()
            val exact = matches.firstOrNull { node ->
                val nodeText = node.text?.toString()?.trim().orEmpty()
                val contentDesc = node.contentDescription?.toString()?.trim().orEmpty()
                nodeText.equals(text, ignoreCase = true) || contentDesc.equals(text, ignoreCase = true)
            }
            if (exact != null) return exact
            val partial = matches.firstOrNull()
            if (partial != null) return partial
        }
        // 2) View ID fallback
        for (viewId in viewIds) {
            val matches = runCatching { root.findAccessibilityNodeInfosByViewId(viewId) }.getOrNull().orEmpty()
            if (matches.isNotEmpty()) return matches.first()
        }
        return null
    }

    /**
     * Reads only a temporary transient byte-size token next to the Cache label to confirm the
     * clear succeeded. Never stored, logged, or exposed outside this function.
     */
    private fun readCacheMetricToken(root: AccessibilityNodeInfo?): String? {
        if (root == null) return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seenCacheLabel = false
        var visited = 0
        while (queue.isNotEmpty() && visited < 120) {
            val node = queue.removeFirst()
            visited++
            val t = node.text?.toString()?.trim().orEmpty()
            if (t.isNotEmpty()) {
                if (t.contains("cache", ignoreCase = true) || t.contains("مؤقت")) {
                    seenCacheLabel = true
                    if (SIZE_TOKEN_REGEX.containsMatchIn(t)) {
                        return SIZE_TOKEN_REGEX.find(t)?.value
                    }
                } else if (seenCacheLabel && SIZE_TOKEN_REGEX.containsMatchIn(t)) {
                    return SIZE_TOKEN_REGEX.find(t)?.value
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun isZeroBytesToken(token: String): Boolean {
        val norm = token.trim().lowercase()
        return norm.startsWith("0 ") || norm == "0b" || norm == "0.0 b" || norm == "0.00 b" || norm == "0 بايت"
    }

    private fun returnToTvRescue(svc: MaintenanceAccessibilityService, appPackage: String) {
        runCatching {
            repeat(4) {
                val root = svc.rootInActiveWindow
                if (root?.packageName?.toString() != SETTINGS_PACKAGE) return
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                // Brief pause handled by blocking sleep-free check below isn't needed on Main
                // if we check package after bringing app to front.
            }
        }
        runCatching {
            val backIntent = svc.packageManager.getLeanbackLaunchIntentForPackage(appPackage)
                ?: svc.packageManager.getLaunchIntentForPackage(appPackage)
            if (backIntent != null) {
                backIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                svc.startActivity(backIntent)
            }
        }
    }

    private fun fail(
        packageName: String,
        appLabel: String,
        actionType: MaintenanceActionType,
        reasonCode: String,
    ) = ActionExecutionOutcome(
        packageName = packageName,
        appLabel = appLabel,
        actionType = actionType,
        result = MaintenanceActionResult.FAILED,
        reasonCode = reasonCode,
    )

    private fun publishOutcome(outcome: ActionExecutionOutcome) {
        _latestOutcome.value = outcome
        onOutcomeCallback?.invoke(outcome)
    }

    private val FORCE_STOP_LABELS = listOf(
        "Force stop",
        "فرض الإيقاف",
        "إيقاف إجباري",
    )
    private val FORCE_STOP_VIEW_IDS = listOf(
        "com.android.settings:id/right_button",
        "com.android.settings:id/force_stop_button",
        "com.android.settings:id/button1",
    )
    private val CONFIRM_OK_LABELS = listOf(
        "OK",
        "موافق",
        "حسناً",
    )
    private val CONFIRM_OK_VIEW_IDS = listOf(
        "android:id/button1",
    )
    private val OPEN_LABELS = listOf(
        "Open",
        "Start",
        "فتح",
        "تشغيل",
    )
    private val STORAGE_ENTRY_LABELS = listOf(
        "Storage & cache",
        "Storage",
        "التخزين وذاكرة التخزين المؤقت",
        "مساحة التخزين",
        "التخزين",
    )
    private val CLEAR_CACHE_LABELS = listOf(
        "Clear cache",
        "مسح ذاكرة التخزين المؤقت",
        "محو ذاكرة التخزين المؤقت",
        "مسح التخزين المؤقت",
    )
    private val CLEAR_CACHE_VIEW_IDS = listOf(
        "com.android.settings:id/clear_cache_button",
        "com.android.settings:id/button2",
    )
    private val SIZE_TOKEN_REGEX = Regex("\\d+(?:[.,]\\d+)?\\s*(?:B|KB|MB|GB|TB|بايت|ك\\.ب|م\\.ب|ج\\.ب)", RegexOption.IGNORE_CASE)
}
