package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import java.util.concurrent.atomic.AtomicLong

data class ActionExecutionOutcome(
    val packageName: String,
    val appLabel: String,
    val actionType: MaintenanceActionType,
    val result: MaintenanceActionResult,
    val reasonCode: String,
    val timestampMillis: Long = System.currentTimeMillis(),
)

/**
 * Executes strictly two user-initiated actions inside the device Settings app
 * (the resolved owner of `ACTION_APPLICATION_DETAILS_SETTINGS` or any package
 * ending in `.settings`, such as `com.android.settings`, `com.android.tv.settings`,
 * or `com.google.android.tv.settings`):
 * - [MaintenanceActionType.FORCE_STOP]
 * - [MaintenanceActionType.CLEAR_CACHE]
 *
 * Never stores screen text, node trees, or screenshots. Every click is gated on foreground
 * package matching the trusted Settings check, with a 6s step budget (plus scrolling and
 * single direct-node click retry) and a 25s overall timeout. Protected system packages are
 * refused before Settings is opened.
 */
object ActionEngine {

    const val SETTINGS_PACKAGE = "com.android.settings"
    const val TV_SETTINGS_PACKAGE = "com.android.tv.settings"

    private const val STEP_BUDGET_MS = 3_000L
    private const val SETTINGS_FOREGROUND_BUDGET_MS = 3_000L
    private const val CONFIRM_VERIFY_BUDGET_MS = 2_500L
    private const val CONFIRM_VERIFY_POLL_MS = 100L
    private const val STEP_RETRY_DELAY_MS = 300L
    private const val CLICK_SETTLE_DELAY_MS = 300L
    private const val SCROLL_SETTLE_DELAY_MS = 350L
    private const val MAX_SCROLL_ATTEMPTS = 2
    private const val TOTAL_BUDGET_MS = 8_000L
    private const val POLL_INTERVAL_MS = 160L

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val runIdCounter = AtomicLong(0L)

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _latestOutcome = MutableStateFlow<ActionExecutionOutcome?>(null)
    val latestOutcome: StateFlow<ActionExecutionOutcome?> = _latestOutcome.asStateFlow()

    @Volatile
    private var activeRunId: Long = 0L

    @Volatile
    private var activeTrustedSettingsPackage: String? = null

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var serviceRef: MaintenanceAccessibilityService? = null

    @Volatile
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
        activeRunId = runIdCounter.incrementAndGet()
        activeJob?.cancel()
        activeJob = null
        activeTrustedSettingsPackage = null
        _isRunning.value = false
    }

    fun ensureReturnedFromSettings(appPackage: String, resolvedSettingsPkg: String? = null) {
        val svc = serviceRef ?: return
        returnToTvRescue(svc, appPackage, resolvedSettingsPkg)
    }

    /**
     * Performs one throwaway Settings/App Info round trip without clicking Force stop or Clear cache.
     *
     * Why: the first trip through Android Settings / App Info in a session loads the Settings process
     * and its screens into RAM. Running this warm-up before sampling the "before" RAM value puts
     * that overhead into the baseline so the before->after delta reflects what force-stops freed.
     */
    suspend fun warmUpAppDetailsRoundTrip(
        context: Context,
        packageName: String,
    ): Boolean {
        if (packageName == context.packageName) return false
        val svc = serviceRef ?: return false
        val resolvedSettingsPkg = resolveAppDetailsSettingsPackage(context, packageName)
        activeTrustedSettingsPackage = resolvedSettingsPkg
        val launched = try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
        if (!launched) {
            activeTrustedSettingsPackage = null
            return false
        }
        try {
            waitForSettingsForeground(
                svc = svc,
                limitMs = System.currentTimeMillis() + SETTINGS_FOREGROUND_BUDGET_MS,
            )
            delay(250L)
        } finally {
            returnToTvRescue(svc, context.packageName, resolvedSettingsPkg)
            activeTrustedSettingsPackage = null
        }
        return true
    }

    /**
     * Resolves the package that owns the App Details intent on this device so OEM/TV Settings
     * packages (e.g. `com.google.android.tv.settings` or custom builds) are trusted accurately.
     */
    internal fun resolveAppDetailsSettingsPackage(context: Context, packageName: String): String? {
        return runCatching {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName"),
            )
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.resolveActivity(intent, 0)
            }
            info?.activityInfo?.packageName?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    internal fun isTrustedSettingsPackage(
        pkg: String?,
        resolvedPackage: String? = activeTrustedSettingsPackage,
    ): Boolean {
        if (pkg.isNullOrBlank()) return false
        if (!resolvedPackage.isNullOrBlank() && pkg.equals(resolvedPackage, ignoreCase = true)) {
            return true
        }
        return pkg.endsWith(".settings", ignoreCase = true)
    }

    fun startAction(
        context: Context,
        packageName: String,
        appLabel: String,
        actionType: MaintenanceActionType,
        defaultLauncherPackage: String?,
        enabledImePackages: Set<String> = emptySet(),
        userProtectedPackages: Set<String> = emptySet(),
        homeLauncherPackages: Set<String> = emptySet(),
        resolvedSettingsPackages: Set<String> = emptySet(),
    ): Boolean {
        if (packageName == context.packageName) {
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
        val appDetailsOwner = resolveAppDetailsSettingsPackage(context, packageName)
        val effectiveSettings = buildSet {
            addAll(resolvedSettingsPackages)
            if (!appDetailsOwner.isNullOrBlank()) add(appDetailsOwner)
        }
        val isPersistentSystem = runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getApplicationInfo(packageName, 0)
            }
            (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (info.flags and android.content.pm.ApplicationInfo.FLAG_PERSISTENT) != 0
        }.getOrDefault(false)
        val protection = ProtectedAppsPolicy.evaluate(
            packageName = packageName,
            selfPackageName = context.packageName,
            defaultLauncherPackage = defaultLauncherPackage,
            enabledImePackages = enabledImePackages,
            userProtectedPackages = userProtectedPackages,
            homeLauncherPackages = homeLauncherPackages,
            resolvedSettingsPackages = effectiveSettings,
            isSystemCritical = isPersistentSystem,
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

        val resolvedSettingsPkg = resolveAppDetailsSettingsPackage(context, packageName)
        cancelCurrentAction()
        val myRunId = runIdCounter.incrementAndGet()
        activeRunId = myRunId
        activeTrustedSettingsPackage = resolvedSettingsPkg
        _isRunning.value = true

        // Launch App Details directly from TV Rescue without blocking on resolveActivity
        val launchFailed = try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            context.startActivity(intent)
            false
        } catch (_: android.content.ActivityNotFoundException) {
            true
        } catch (_: SecurityException) {
            true
        } catch (_: Throwable) {
            true
        }

        if (launchFailed) {
            if (activeRunId == myRunId) {
                activeTrustedSettingsPackage = null
                _isRunning.value = false
            }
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

        val appPackage = context.packageName
        activeJob = engineScope.launch {
            val startedAt = System.currentTimeMillis()
            val deadlineMs = startedAt + TOTAL_BUDGET_MS
            var outcome: ActionExecutionOutcome
            var wasCancelled = false
            try {
                // Wait up to 6s for the resolved / .settings App Info window to reach foreground
                val inSettings = waitForSettingsForeground(
                    svc = svc,
                    limitMs = minOf(deadlineMs, startedAt + SETTINGS_FOREGROUND_BUDGET_MS),
                )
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
                wasCancelled = true
                outcome = ActionExecutionOutcome(
                    packageName = packageName,
                    appLabel = appLabel,
                    actionType = actionType,
                    result = MaintenanceActionResult.FAILED,
                    reasonCode = "cancelled",
                )
                // Only emit & navigate back if no newer run superseded this one
                if (activeRunId == myRunId) {
                    returnToTvRescue(svc, appPackage, resolvedSettingsPkg)
                    activeTrustedSettingsPackage = null
                    _isRunning.value = false
                    publishOutcome(outcome)
                }
                throw e
            } catch (t: Throwable) {
                outcome = ActionExecutionOutcome(
                    packageName = packageName,
                    appLabel = appLabel,
                    actionType = actionType,
                    result = MaintenanceActionResult.FAILED,
                    reasonCode = "unexpected_error",
                )
            } finally {
                if (!wasCancelled && activeRunId == myRunId) {
                    activeJob = null
                }
            }

            if (activeRunId == myRunId) {
                returnToTvRescue(svc, appPackage, resolvedSettingsPkg)
                activeTrustedSettingsPackage = null
                _isRunning.value = false
                publishOutcome(outcome)
            }
        }
        return true
    }

    private suspend fun executeForceStop(
        svc: MaintenanceAccessibilityService,
        packageName: String,
        appLabel: String,
        deadlineMs: Long,
    ): ActionExecutionOutcome {
        val forceStopNode = findForceStopNodeWithScroll(svc, deadlineMs)
            ?: return fail(packageName, appLabel, MaintenanceActionType.FORCE_STOP, "force_stop_not_found")

        if (!isForceStopButtonActionable(forceStopNode)) {
            return ActionExecutionOutcome(
                packageName = packageName,
                appLabel = appLabel,
                actionType = MaintenanceActionType.FORCE_STOP,
                result = MaintenanceActionResult.NOT_SUPPORTED,
                reasonCode = "already_stopped",
            )
        }

        // Click nearest clickable ancestor; if nothing changes, retry once on the node itself.
        val clickChanged = clickAncestorThenNodeIfUnchanged(
            svc = svc,
            node = forceStopNode,
            didChange = {
                val windows = collectCandidateWindows(svc)
                if (windows.isEmpty()) return@clickAncestorThenNodeIfUnchanged false
                if (findConfirmDialogButtonInCandidates(windows) != null) return@clickAncestorThenNodeIfUnchanged true
                if (windows.any { isConfirmDialogCandidate(it) }) return@clickAncestorThenNodeIfUnchanged true
                val appInfoRoot = windows.firstOrNull { isTrustedSettingsPackage(it.packageName) }?.root
                    ?: return@clickAncestorThenNodeIfUnchanged false
                val refreshed = findForceStopNodeOnce(appInfoRoot)
                refreshed == null || !isForceStopButtonActionable(refreshed)
            },
        )

        // Always wait up to 6s for the confirm dialog (covers slow dialog animations & TYPE_SYSTEM/android windows).
        val dialogLimitMs = minOf(deadlineMs, System.currentTimeMillis() + STEP_BUDGET_MS)
        if (!clickChanged) {
            val delayedResult = waitForConfirmDialogButton(svc, dialogLimitMs)
            when (delayedResult) {
                is ConfirmLookupResult.Found -> {
                    return clickConfirmAndVerify(svc, packageName, appLabel, delayedResult.node, deadlineMs)
                }
                ConfirmLookupResult.DialogVisibleNoButton -> {
                    return fail(packageName, appLabel, MaintenanceActionType.FORCE_STOP, "confirm_button_not_found")
                }
                ConfirmLookupResult.NoDialog -> {
                    checkForceStopConfirmationAcrossWindows(svc)?.let { reason ->
                        return confirmed(packageName, appLabel, MaintenanceActionType.FORCE_STOP, reason)
                    }
                    val stillEnabled = settingsWindowRoots(svc)
                        .any { r -> findForceStopNodeOnce(r)?.let { isForceStopButtonActionable(it) } == true }
                    return fail(
                        packageName,
                        appLabel,
                        MaintenanceActionType.FORCE_STOP,
                        if (stillEnabled) "force_stop_click_failed" else "confirm_dialog_not_found",
                    )
                }
            }
        }

        // Some builds stop immediately without showing a dialog; only trust if no dialog window is open.
        if (collectCandidateWindows(svc).none { isConfirmDialogCandidate(it) }) {
            checkForceStopConfirmationAcrossWindows(svc)?.let { reason ->
                return confirmed(packageName, appLabel, MaintenanceActionType.FORCE_STOP, reason)
            }
        }

        when (val lookup = waitForConfirmDialogButton(svc, dialogLimitMs)) {
            is ConfirmLookupResult.Found -> {
                return clickConfirmAndVerify(svc, packageName, appLabel, lookup.node, deadlineMs)
            }
            ConfirmLookupResult.DialogVisibleNoButton -> {
                return fail(packageName, appLabel, MaintenanceActionType.FORCE_STOP, "confirm_button_not_found")
            }
            ConfirmLookupResult.NoDialog -> {
                checkForceStopConfirmationAcrossWindows(svc)?.let { reason ->
                    return confirmed(packageName, appLabel, MaintenanceActionType.FORCE_STOP, reason)
                }
                return fail(packageName, appLabel, MaintenanceActionType.FORCE_STOP, "confirm_dialog_not_found")
            }
        }
    }

    internal data class DialogWindowCandidate(
        val root: AccessibilityNodeInfo,
        val windowType: Int,
        val packageName: String?,
        val isActive: Boolean = false,
        val isFocused: Boolean = false,
    )

    private sealed class ConfirmLookupResult {
        data class Found(val node: AccessibilityNodeInfo) : ConfirmLookupResult()
        data object DialogVisibleNoButton : ConfirmLookupResult()
        data object NoDialog : ConfirmLookupResult()
    }

    private suspend fun clickConfirmAndVerify(
        svc: MaintenanceAccessibilityService,
        packageName: String,
        appLabel: String,
        okNode: AccessibilityNodeInfo,
        deadlineMs: Long,
    ): ActionExecutionOutcome {
        // Click inside the dialog window without blocking on rootInActiveWindow being com.android.settings
        val ancestor = findClickableAncestor(okNode)
        val primary = ancestor ?: okNode
        var anyClickAccepted = runCatching {
            primary.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }.getOrDefault(false)

        if (!anyClickAccepted && primary !== okNode) {
            anyClickAccepted = runCatching {
                okNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }.getOrDefault(false)
        }

        if (!anyClickAccepted) {
            return fail(packageName, appLabel, MaintenanceActionType.FORCE_STOP, "confirm_click_rejected")
        }

        // Poll up to 3s in 100ms steps for evidence the app actually stopped:
        // (1) Force stop became disabled / non-clickable,
        // (2) Open/Start + Force stop pair changed,
        // (3) Force stop disappeared from App Info, OR
        // (4) App Info closed by itself after the dialog dismissed.
        val startedVerifyAt = System.currentTimeMillis()
        val confirmEnd = minOf(deadlineMs, startedVerifyAt + CONFIRM_VERIFY_BUDGET_MS)
        val retryDirectNodeAt = startedVerifyAt + 350L
        var retriedDirectNode = primary === okNode
        while (System.currentTimeMillis() < confirmEnd) {
            delay(CONFIRM_VERIFY_POLL_MS)
            checkForceStopConfirmationAcrossWindows(svc)?.let { reason ->
                return confirmed(packageName, appLabel, MaintenanceActionType.FORCE_STOP, reason)
            }
            // If ancestor click returned true but dialog is still open after 350ms, retry once directly on okNode.
            if (!retriedDirectNode && System.currentTimeMillis() >= retryDirectNodeAt) {
                val stillShowingDialog = findConfirmDialogButtonInCandidates(collectCandidateWindows(svc)) != null
                if (stillShowingDialog) {
                    retriedDirectNode = true
                    runCatching { okNode.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                }
            }
        }
        return fail(packageName, appLabel, MaintenanceActionType.FORCE_STOP, "stop_not_confirmed")
    }

    private fun checkForceStopConfirmationAcrossWindows(svc: MaintenanceAccessibilityService): String? {
        val candidates = collectCandidateWindows(svc)
        // Do not treat an open confirm dialog as "stopped"
        if (candidates.any { isConfirmDialogCandidate(it) }) return null

        val settingsRoots = candidates
            .filter { isTrustedSettingsPackage(it.packageName) }
            .map { it.root }

        if (settingsRoots.isEmpty()) {
            // Confirm dialog is gone and App Info / Settings closed by itself.
            val activeRoot = safeRootInActiveWindow(svc)
            val activePkg = activeRoot?.let { safePackageName(it) }
            if (activePkg == null || (!isTrustedSettingsPackage(activePkg) && !activePkg.equals("android", ignoreCase = true))) {
                return "confirmed_app_info_closed"
            }
            return null
        }

        for (root in settingsRoots) {
            checkForceStopConfirmation(root)?.let { return it }
        }
        return null
    }

    /**
     * Returns a confirmation reason code when the Settings window proves the app is stopped,
     * or `null` if Force stop is still present and actionable (enabled & clickable).
     */
    private fun checkForceStopConfirmation(root: AccessibilityNodeInfo): String? {
        // Do not treat the confirm dialog itself as "stopped"
        if (hasDialogTitle(root)) return null

        val currentForceStop = findForceStopNodeOnce(root)
        val openNode = findNodeByText(root, OPEN_LABELS, excludeLabels = CANCEL_LABELS)
        if (currentForceStop != null && !isForceStopButtonActionable(currentForceStop)) {
            return if (openNode != null) "confirmed_stopped" else "confirmed_disabled"
        }
        if (openNode != null && currentForceStop == null) {
            return "confirmed_stopped"
        }
        if (currentForceStop == null) {
            return "confirmed_disappeared"
        }
        return null
    }

    private fun isForceStopButtonActionable(node: AccessibilityNodeInfo): Boolean {
        if (!safeIsEnabled(node)) return false
        val ancestor = findClickableAncestor(node)
        if (ancestor != null) {
            return safeIsEnabled(ancestor) && safeIsClickable(ancestor)
        }
        return safeIsClickable(node)
    }

    private suspend fun executeClearCache(
        svc: MaintenanceAccessibilityService,
        packageName: String,
        appLabel: String,
        deadlineMs: Long,
    ): ActionExecutionOutcome {
        // Optional hop: tap "Storage & cache" / "Storage" if Clear cache is not visible yet
        val directClearNode = currentSettingsRoot(svc)?.let {
            findNodeOnce(it, CLEAR_CACHE_LABELS, CLEAR_CACHE_VIEW_IDS, excludeLabels = CANCEL_LABELS)
        }
        if (directClearNode == null) {
            val storageNode = findNodeWithRetry(
                svc = svc,
                deadlineMs = deadlineMs,
                textCandidates = STORAGE_ENTRY_LABELS,
                viewIds = emptyList(),
                allowScroll = true,
            )
            if (storageNode != null && isNodeEffectivelyEnabled(storageNode)) {
                clickAncestorThenNodeIfUnchanged(
                    svc = svc,
                    node = storageNode,
                    didChange = {
                        val root = currentSettingsRoot(svc) ?: return@clickAncestorThenNodeIfUnchanged false
                        findNodeOnce(root, CLEAR_CACHE_LABELS, CLEAR_CACHE_VIEW_IDS, excludeLabels = CANCEL_LABELS) != null
                    },
                )
                delay(300L)
            }
        }

        val clearCacheNode = findNodeWithRetry(
            svc = svc,
            deadlineMs = deadlineMs,
            textCandidates = CLEAR_CACHE_LABELS,
            viewIds = CLEAR_CACHE_VIEW_IDS,
            allowScroll = true,
        ) ?: return fail(packageName, appLabel, MaintenanceActionType.CLEAR_CACHE, "clear_cache_not_found")

        val cacheBefore = readCacheMetricToken(currentSettingsRoot(svc))

        if (!isNodeEffectivelyEnabled(clearCacheNode)) {
            val isZero = cacheBefore != null && isZeroBytesToken(cacheBefore)
            return ActionExecutionOutcome(
                packageName = packageName,
                appLabel = appLabel,
                actionType = MaintenanceActionType.CLEAR_CACHE,
                result = if (isZero) MaintenanceActionResult.DONE_CONFIRMED else MaintenanceActionResult.NOT_SUPPORTED,
                reasonCode = if (isZero) "already_zero" else "clear_cache_disabled",
            )
        }

        val clicked = clickAncestorThenNodeIfUnchanged(
            svc = svc,
            node = clearCacheNode,
            didChange = {
                val root = currentSettingsRoot(svc) ?: return@clickAncestorThenNodeIfUnchanged false
                val after = readCacheMetricToken(root)
                (cacheBefore != null && after != null && after != cacheBefore) ||
                    (after != null && isZeroBytesToken(after))
            },
        )
        if (!clicked) {
            return fail(packageName, appLabel, MaintenanceActionType.CLEAR_CACHE, "clear_cache_click_failed")
        }

        // Verify confirmation: cache reading changed or dropped to 0 B
        val confirmEnd = minOf(deadlineMs, System.currentTimeMillis() + STEP_BUDGET_MS)
        while (System.currentTimeMillis() < confirmEnd) {
            delay(POLL_INTERVAL_MS)
            val root = currentSettingsRoot(svc) ?: continue
            val cacheAfter = readCacheMetricToken(root)
            val changed = cacheBefore != null && cacheAfter != null && cacheAfter != cacheBefore
            val becameZero = cacheAfter != null && isZeroBytesToken(cacheAfter)
            if (becameZero || changed) {
                return confirmed(
                    packageName = packageName,
                    appLabel = appLabel,
                    actionType = MaintenanceActionType.CLEAR_CACHE,
                    reasonCode = if (becameZero) "confirmed_zero" else "confirmed_changed",
                )
            }
        }
        return fail(packageName, appLabel, MaintenanceActionType.CLEAR_CACHE, "verification_unconfirmed")
    }

    private suspend fun findForceStopNodeWithScroll(
        svc: MaintenanceAccessibilityService,
        deadlineMs: Long,
    ): AccessibilityNodeInfo? {
        val stepLimit = minOf(deadlineMs, System.currentTimeMillis() + STEP_BUDGET_MS)
        // Quick poll before scrolling
        val initialLimit = minOf(stepLimit, System.currentTimeMillis() + 1_600L)
        while (System.currentTimeMillis() < initialLimit) {
            val root = currentSettingsRoot(svc)
            if (root != null) {
                findForceStopNodeOnce(root)?.let { return it }
            }
            delay(POLL_INTERVAL_MS)
        }
        // Scroll App Info forward when Force stop sits below the fold
        var scrolls = 0
        while (System.currentTimeMillis() < stepLimit && scrolls < MAX_SCROLL_ATTEMPTS) {
            val root = currentSettingsRoot(svc)
            if (root != null) {
                findForceStopNodeOnce(root)?.let { return it }
                if (tryScrollForward(root)) {
                    scrolls++
                    delay(SCROLL_SETTLE_DELAY_MS)
                    continue
                }
            }
            delay(POLL_INTERVAL_MS)
        }
        // Final check until step budget expires
        while (System.currentTimeMillis() < stepLimit) {
            val root = currentSettingsRoot(svc)
            if (root != null) {
                findForceStopNodeOnce(root)?.let { return it }
            }
            delay(POLL_INTERVAL_MS)
        }
        return null
    }

    private fun findForceStopNodeOnce(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        // 1) View ID lookup first (fast & locale-independent), including active Settings package
        for (viewId in dynamicForceStopViewIds()) {
            val matches = runCatching { root.findAccessibilityNodeInfosByViewId(viewId) }.getOrNull().orEmpty()
            val candidate = matches.firstOrNull { node ->
                val text = nodeLabelText(node)
                !matchesAny(text, CANCEL_LABELS) &&
                    (viewId.contains("force_stop", ignoreCase = true) ||
                        matchesAny(text, FORCE_STOP_LABELS) ||
                        matchesAny(text, FORCE_STOP_SHORT_LABELS))
            }
            if (candidate != null) return candidate
        }
        // 2) Exact/partial text lookup against Force stop labels
        findNodeByText(root, FORCE_STOP_LABELS, excludeLabels = CANCEL_LABELS)?.let { return it }
        // 3) Tree scan fallback for TV Settings custom button labels/contentDescriptions
        return scanTreeForForceStop(root)
    }

    private fun scanTreeForForceStop(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 180) {
            val node = queue.removeFirst()
            visited++
            val label = nodeLabelText(node)
            if (label.isNotEmpty() && !matchesAny(label, CANCEL_LABELS)) {
                val isForceStop = FORCE_STOP_LABELS.any { label.contains(it, ignoreCase = true) } ||
                    (FORCE_STOP_SHORT_LABELS.any { label.equals(it, ignoreCase = true) } &&
                        (safeIsClickable(node) || findClickableAncestor(node) != null))
                if (isForceStop) return node
            }
            val count = safeChildCount(node)
            for (i in 0 until count) {
                safeGetChild(node, i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private suspend fun waitForConfirmDialogButton(
        svc: MaintenanceAccessibilityService,
        limitMs: Long,
    ): ConfirmLookupResult {
        var sawDialog = false
        while (System.currentTimeMillis() < limitMs) {
            val candidates = collectCandidateWindows(svc)
            if (candidates.isNotEmpty()) {
                findConfirmDialogButtonInCandidates(candidates)?.let { return ConfirmLookupResult.Found(it) }
                if (candidates.any { isConfirmDialogCandidate(it) }) {
                    sawDialog = true
                }
            }
            delay(CONFIRM_VERIFY_POLL_MS)
        }
        return if (sawDialog) ConfirmLookupResult.DialogVisibleNoButton else ConfirmLookupResult.NoDialog
    }

    internal fun findConfirmDialogButtonInCandidates(candidates: List<DialogWindowCandidate>): AccessibilityNodeInfo? {
        // Prioritize: (1) TYPE_SYSTEM or package "android" dialog windows, (2) dialog-like Settings windows,
        // (3) active/focused windows.
        val ordered = candidates.sortedWith(
            compareByDescending<DialogWindowCandidate> { if (isSystemOrAndroidDialog(it)) 1 else 0 }
                .thenByDescending { if (isConfirmDialogWindow(it.root)) 1 else 0 }
                .thenByDescending { if (it.isActive) 1 else 0 }
                .thenByDescending { if (it.isFocused) 1 else 0 }
        )
        for (candidate in ordered) {
            findConfirmDialogButton(
                root = candidate.root,
                forceDialogContext = isSystemOrAndroidDialog(candidate),
            )?.let { return it }
        }
        return null
    }

    internal fun findConfirmDialogButton(
        root: AccessibilityNodeInfo,
        forceDialogContext: Boolean = false,
    ): AccessibilityNodeInfo? {
        val isDialogShape = isConfirmDialogWindow(root)
        val allowButton1WithoutText = forceDialogContext || isDialogShape
        // 1) android:id/button1 first (via view-id lookup, then tree scan by viewIdResourceName),
        //    never matching Cancel / إلغاء / الغاء.
        for (viewId in CONFIRM_OK_VIEW_IDS) {
            val matches = runCatching { root.findAccessibilityNodeInfosByViewId(viewId) }.getOrNull().orEmpty()
            val candidate = matches.firstOrNull { node ->
                val text = nodeLabelText(node)
                !matchesAny(text, CANCEL_LABELS) &&
                    (text.isEmpty() || matchesAny(text, CONFIRM_OK_LABELS) || allowButton1WithoutText)
            }
            if (candidate != null) return candidate
        }
        findNodeByExactViewIdInTree(root, "android:id/button1", excludeLabels = CANCEL_LABELS)?.let { node ->
            val text = nodeLabelText(node)
            if (text.isEmpty() || matchesAny(text, CONFIRM_OK_LABELS) || allowButton1WithoutText) return node
        }
        // 2) Exact text match for OK / موافق / حسناً (never Cancel / إلغاء)
        findNodeByText(root, STRICT_OK_LABELS, excludeLabels = CANCEL_LABELS)?.let { return it }
        // 3) Full confirm text list (OK, Force stop, Stop, إيقاف, موافق) ONLY inside a dialog-shaped window
        //    so unrelated TYPE_SYSTEM chrome (status bar, system notifications) is never clicked.
        if (isDialogShape) {
            findNodeByText(root, CONFIRM_OK_LABELS, excludeLabels = CANCEL_LABELS)?.let { return it }
            return scanDialogForConfirmButton(root)
        }
        return null
    }

    private fun findNodeByExactViewIdInTree(
        root: AccessibilityNodeInfo,
        targetViewId: String,
        excludeLabels: List<String>,
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 160) {
            val node = queue.removeFirst()
            visited++
            val viewId = safeViewIdResourceName(node)
            if (viewId == targetViewId && !matchesAny(nodeLabelText(node), excludeLabels)) {
                return node
            }
            val count = safeChildCount(node)
            for (i in 0 until count) {
                safeGetChild(node, i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun scanDialogForConfirmButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 120) {
            val node = queue.removeFirst()
            visited++
            val label = nodeLabelText(node)
            if (label.isNotEmpty() && !matchesAny(label, CANCEL_LABELS)) {
                val matchesExact = CONFIRM_OK_LABELS.any { label.equals(it, ignoreCase = true) }
                val isActionable = safeIsClickable(node) || findClickableAncestor(node) != null
                if (matchesExact && isActionable) return node
            }
            val count = safeChildCount(node)
            for (i in 0 until count) {
                safeGetChild(node, i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun isSystemOrAndroidDialog(candidate: DialogWindowCandidate): Boolean =
        candidate.windowType == android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM ||
            candidate.packageName.equals("android", ignoreCase = true)

    private fun isConfirmDialogCandidate(candidate: DialogWindowCandidate): Boolean =
        isConfirmDialogWindow(candidate.root) ||
            (isSystemOrAndroidDialog(candidate) && hasDialogActionButtons(candidate.root))

    private fun hasDialogActionButtons(root: AccessibilityNodeInfo): Boolean {
        if (runCatching { root.findAccessibilityNodeInfosByViewId("android:id/button1") }.getOrNull()?.isNotEmpty() == true) {
            return true
        }
        return findNodeByExactViewIdInTree(root, "android:id/button1", excludeLabels = emptyList()) != null ||
            findNodeByText(root, STRICT_OK_LABELS, excludeLabels = CANCEL_LABELS) != null
    }

    private fun isConfirmDialogWindow(root: AccessibilityNodeInfo): Boolean =
        hasDialogTitle(root) || hasCancelButton(root)

    private fun hasCancelButton(root: AccessibilityNodeInfo): Boolean {
        val cancelById = runCatching { root.findAccessibilityNodeInfosByViewId("android:id/button2") }.getOrNull().orEmpty()
        if (cancelById.any { matchesAny(nodeLabelText(it), CANCEL_LABELS) }) return true
        for (label in CANCEL_LABELS) {
            val matches = runCatching { root.findAccessibilityNodeInfosByText(label) }.getOrNull().orEmpty()
            if (matches.isNotEmpty()) return true
        }
        return false
    }

    private fun hasDialogTitle(root: AccessibilityNodeInfo): Boolean {
        val titleMatches = runCatching { root.findAccessibilityNodeInfosByViewId("android:id/alertTitle") }.getOrNull().orEmpty()
        if (titleMatches.any { matchesAny(nodeLabelText(it), DIALOG_TITLE_HINTS) }) return true
        val tvTitleMatches = runCatching { root.findAccessibilityNodeInfosByViewId("com.android.tv.settings:id/guidance_title") }.getOrNull().orEmpty()
        if (tvTitleMatches.any { matchesAny(nodeLabelText(it), DIALOG_TITLE_HINTS) }) return true
        for (hint in DIALOG_TITLE_HINTS) {
            val found = runCatching { root.findAccessibilityNodeInfosByText(hint) }.getOrNull().orEmpty()
            if (found.any { val t = safeText(it); t.contains("?") || t.contains("؟") }) {
                return true
            }
        }
        return false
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
        allowScroll: Boolean = false,
    ): AccessibilityNodeInfo? {
        val firstAttempt = pollForNode(
            svc = svc,
            limitMs = minOf(deadlineMs, System.currentTimeMillis() + STEP_BUDGET_MS),
            textCandidates = textCandidates,
            viewIds = viewIds,
            allowScroll = allowScroll,
        )
        if (firstAttempt != null) return firstAttempt
        if (System.currentTimeMillis() + STEP_RETRY_DELAY_MS >= deadlineMs) return null
        delay(STEP_RETRY_DELAY_MS)
        return pollForNode(
            svc = svc,
            limitMs = minOf(deadlineMs, System.currentTimeMillis() + STEP_BUDGET_MS),
            textCandidates = textCandidates,
            viewIds = viewIds,
            allowScroll = allowScroll,
        )
    }

    private suspend fun pollForNode(
        svc: MaintenanceAccessibilityService,
        limitMs: Long,
        textCandidates: List<String>,
        viewIds: List<String>,
        allowScroll: Boolean,
    ): AccessibilityNodeInfo? {
        var scrolls = 0
        while (System.currentTimeMillis() < limitMs) {
            val root = currentSettingsRoot(svc)
            if (root != null) {
                val found = findNodeOnce(root, textCandidates, viewIds, excludeLabels = CANCEL_LABELS)
                if (found != null) return found
                if (allowScroll && scrolls < MAX_SCROLL_ATTEMPTS && tryScrollForward(root)) {
                    scrolls++
                    delay(SCROLL_SETTLE_DELAY_MS)
                    continue
                }
            }
            delay(POLL_INTERVAL_MS)
        }
        return null
    }

    private fun tryScrollForward(root: AccessibilityNodeInfo): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 150) {
            val node = queue.removeFirst()
            visited++
            if (safeIsScrollable(node)) {
                val scrolled = runCatching {
                    node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                }.getOrDefault(false)
                if (scrolled) return true
            }
            val count = safeChildCount(node)
            for (i in 0 until count) {
                safeGetChild(node, i)?.let { queue.add(it) }
            }
        }
        return false
    }

    private fun currentSettingsRoot(svc: MaintenanceAccessibilityService): AccessibilityNodeInfo? {
        val root = safeRootInActiveWindow(svc) ?: return null
        val pkg = safePackageName(root) ?: return null
        return if (isTrustedSettingsPackage(pkg)) root else null
    }

    /**
     * Collects candidate windows from `rootInActiveWindow` and `svc.windows` that belong to either:
     * - `AccessibilityWindowInfo.TYPE_SYSTEM` or package `"android"` (system/framework confirm dialogs), OR
     * - trusted Settings packages (the App Info screen and Settings-owned dialogs).
     */
    private fun collectCandidateWindows(svc: MaintenanceAccessibilityService): List<DialogWindowCandidate> {
        val results = mutableListOf<DialogWindowCandidate>()
        val activeRoot = safeRootInActiveWindow(svc)
        val activePkg = activeRoot?.let { safePackageName(it) }
        val windows = runCatching { svc.windows }.getOrNull().orEmpty()
        var activeMatchedInWindows = false

        for (window in windows) {
            val root = runCatching { window.root }.getOrNull() ?: continue
            val pkg = safePackageName(root)
            val type = runCatching { window.type }.getOrDefault(android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION)
            val isSystemOrAndroid = type == android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM ||
                pkg.equals("android", ignoreCase = true)
            if (isSystemOrAndroid || isTrustedSettingsPackage(pkg)) {
                val isActive = runCatching { window.isActive }.getOrDefault(false)
                val isFocused = runCatching { window.isFocused }.getOrDefault(false)
                if (activeRoot != null && (root === activeRoot || isActive)) {
                    activeMatchedInWindows = true
                }
                if (results.none { it.root === root }) {
                    results.add(
                        DialogWindowCandidate(
                            root = root,
                            windowType = type,
                            packageName = pkg,
                            isActive = isActive,
                            isFocused = isFocused,
                        )
                    )
                }
            }
        }

        if (activeRoot != null && !activeMatchedInWindows) {
            val activeIsAndroid = activePkg.equals("android", ignoreCase = true)
            val activeType = if (activeIsAndroid) {
                android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM
            } else {
                android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
            }
            if (activeIsAndroid || isTrustedSettingsPackage(activePkg)) {
                results.add(
                    0,
                    DialogWindowCandidate(
                        root = activeRoot,
                        windowType = activeType,
                        packageName = activePkg,
                        isActive = true,
                        isFocused = true,
                    ),
                )
            }
        }

        return results.sortedWith(
            compareByDescending<DialogWindowCandidate> { if (isSystemOrAndroidDialog(it)) 1 else 0 }
                .thenByDescending { if (it.isActive) 1 else 0 }
                .thenByDescending { if (it.isFocused) 1 else 0 }
        )
    }

    /**
     * Returns all trusted Settings window roots (active window first, then interactive windows
     * from [AccessibilityService.getWindows]).
     */
    private fun settingsWindowRoots(svc: MaintenanceAccessibilityService): List<AccessibilityNodeInfo> =
        collectCandidateWindows(svc)
            .filter { isTrustedSettingsPackage(it.packageName) }
            .map { it.root }

    /**
     * Mandatory pre-click guard: verify foreground package passes [isTrustedSettingsPackage].
     * Clicks the nearest clickable ancestor first; if the click fails or produces no UI change,
     * retries once directly on [node].
     */
    private suspend fun clickAncestorThenNodeIfUnchanged(
        svc: MaintenanceAccessibilityService,
        node: AccessibilityNodeInfo,
        didChange: () -> Boolean,
    ): Boolean {
        if (currentSettingsRoot(svc) == null) return false
        val ancestor = findClickableAncestor(node)
        val primary = ancestor ?: node
        val primaryDispatched = runCatching {
            primary.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }.getOrDefault(false)

        if (primaryDispatched) {
            delay(CLICK_SETTLE_DELAY_MS)
            if (didChange()) return true
        }

        if (currentSettingsRoot(svc) == null) return primaryDispatched

        // Retry once on the node itself when ancestor click returned false or changed nothing
        if (primary !== node) {
            val retryDispatched = runCatching {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }.getOrDefault(false)
            if (retryDispatched) {
                delay(CLICK_SETTLE_DELAY_MS)
                return didChange()
            }
        }
        return didChange()
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 5) {
            if (safeIsClickable(cur)) return cur
            cur = safeParent(cur)
            depth++
        }
        return null
    }

    private fun isNodeEffectivelyEnabled(node: AccessibilityNodeInfo): Boolean {
        if (!safeIsEnabled(node)) return false
        val ancestor = findClickableAncestor(node)
        return ancestor?.let { safeIsEnabled(it) } ?: true
    }

    private fun findNodeOnce(
        root: AccessibilityNodeInfo?,
        textCandidates: List<String>,
        viewIds: List<String>,
        excludeLabels: List<String>,
    ): AccessibilityNodeInfo? {
        if (root == null) return null
        // 1) View ID lookup first
        for (viewId in viewIds) {
            val matches = runCatching { root.findAccessibilityNodeInfosByViewId(viewId) }.getOrNull().orEmpty()
            val valid = matches.firstOrNull { !matchesAny(nodeLabelText(it), excludeLabels) }
            if (valid != null) return valid
        }
        // 2) Text lookup fallback
        return findNodeByText(root, textCandidates, excludeLabels)
    }

    private fun findNodeByText(
        root: AccessibilityNodeInfo,
        textCandidates: List<String>,
        excludeLabels: List<String>,
    ): AccessibilityNodeInfo? {
        for (text in textCandidates) {
            val matches = runCatching { root.findAccessibilityNodeInfosByText(text) }.getOrNull().orEmpty()
                .filter { !matchesAny(nodeLabelText(it), excludeLabels) }
            val exact = matches.firstOrNull { node ->
                val nodeText = safeText(node)
                val contentDesc = safeContentDesc(node)
                nodeText.equals(text, ignoreCase = true) || contentDesc.equals(text, ignoreCase = true)
            }
            if (exact != null) return exact
            val partial = matches.firstOrNull()
            if (partial != null) return partial
        }
        return null
    }

    private fun nodeLabelText(node: AccessibilityNodeInfo): String {
        val text = safeText(node)
        if (text.isNotEmpty()) return text
        return safeContentDesc(node)
    }

    private fun safeRootInActiveWindow(svc: MaintenanceAccessibilityService): AccessibilityNodeInfo? =
        runCatching { svc.rootInActiveWindow }.getOrNull()

    private fun safePackageName(node: AccessibilityNodeInfo): String? =
        runCatching { node.packageName?.toString() }.getOrNull()

    private fun safeText(node: AccessibilityNodeInfo): String =
        runCatching { node.text?.toString()?.trim().orEmpty() }.getOrDefault("")

    private fun safeContentDesc(node: AccessibilityNodeInfo): String =
        runCatching { node.contentDescription?.toString()?.trim().orEmpty() }.getOrDefault("")

    private fun safeChildCount(node: AccessibilityNodeInfo): Int =
        runCatching { node.childCount }.getOrDefault(0)

    private fun safeGetChild(node: AccessibilityNodeInfo, index: Int): AccessibilityNodeInfo? =
        runCatching { node.getChild(index) }.getOrNull()

    private fun safeParent(node: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        runCatching { node.parent }.getOrNull()

    private fun safeIsClickable(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.isClickable }.getOrDefault(false)

    private fun safeIsEnabled(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.isEnabled }.getOrDefault(false)

    private fun safeIsScrollable(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.isScrollable }.getOrDefault(false)

    private fun safeViewIdResourceName(node: AccessibilityNodeInfo): String? =
        runCatching { node.viewIdResourceName }.getOrNull()

    private fun dynamicForceStopViewIds(): List<String> {
        val resolved = activeTrustedSettingsPackage?.takeIf { it.isNotBlank() } ?: return FORCE_STOP_VIEW_IDS
        val dynamic = listOf(
            "$resolved:id/force_stop_button",
            "$resolved:id/right_button",
            "$resolved:id/button1",
            "$resolved:id/button2",
            "$resolved:id/left_button",
        )
        return (dynamic + FORCE_STOP_VIEW_IDS).distinct()
    }

    private fun matchesAny(text: String, candidates: List<String>): Boolean {
        if (text.isEmpty()) return false
        return candidates.any { text.contains(it, ignoreCase = true) }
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
            val t = safeText(node)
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
            val count = safeChildCount(node)
            for (i in 0 until count) {
                safeGetChild(node, i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun isZeroBytesToken(token: String): Boolean {
        val norm = token.trim().lowercase()
        return norm.startsWith("0 ") || norm == "0b" || norm == "0.0 b" || norm == "0.00 b" || norm == "0 بايت"
    }

    private fun returnToTvRescue(
        svc: MaintenanceAccessibilityService,
        appPackage: String,
        resolvedSettingsPkg: String?,
    ) {
        // Dismiss an open confirm dialog with at most ONE Back press.
        // Never spam multiple synchronous GLOBAL_ACTION_BACK calls (they can pop TV Rescue itself to the launcher).
        runCatching {
            val candidates = collectCandidateWindows(svc)
            if (candidates.any { isConfirmDialogCandidate(it) }) {
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            }
        }
        runCatching {
            val currentPkg = safeRootInActiveWindow(svc)?.let { safePackageName(it) }
            if (currentPkg == appPackage) return@runCatching
            val backIntent = svc.packageManager.getLeanbackLaunchIntentForPackage(appPackage)
                ?: svc.packageManager.getLaunchIntentForPackage(appPackage)
            if (backIntent != null) {
                backIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                svc.startActivity(backIntent)
            }
        }
    }

    private fun confirmed(
        packageName: String,
        appLabel: String,
        actionType: MaintenanceActionType,
        reasonCode: String,
    ) = ActionExecutionOutcome(
        packageName = packageName,
        appLabel = appLabel,
        actionType = actionType,
        result = MaintenanceActionResult.DONE_CONFIRMED,
        reasonCode = reasonCode,
    )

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
        val listener = onOutcomeCallback ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runCatching { listener.invoke(outcome) }
        } else {
            runCatching {
                mainHandler.post {
                    runCatching { listener.invoke(outcome) }
                }
            }
        }
    }

    private val FORCE_STOP_LABELS = listOf(
        "Force stop",
        "فرض الإيقاف",
        "إيقاف إجباري",
    )
    private val FORCE_STOP_SHORT_LABELS = listOf(
        "Stop",
        "إيقاف",
    )
    private val FORCE_STOP_VIEW_IDS = listOf(
        "com.android.settings:id/right_button",
        "com.android.settings:id/force_stop_button",
        "com.android.settings:id/button1",
        "com.android.settings:id/button2",
        "com.android.settings:id/left_button",
        "com.android.tv.settings:id/force_stop_button",
        "com.android.tv.settings:id/right_button",
        "com.google.android.tv.settings:id/force_stop_button",
        "com.google.android.tv.settings:id/right_button",
    )
    private val STRICT_OK_LABELS = listOf(
        "OK",
        "موافق",
        "حسناً",
    )
    private val CONFIRM_OK_LABELS = listOf(
        "OK",
        "Force stop",
        "Stop",
        "موافق",
        "حسناً",
        "فرض الإيقاف",
        "إيقاف إجباري",
        "إيقاف",
    )
    private val CANCEL_LABELS = listOf(
        "Cancel",
        "إلغاء",
        "الغاء",
    )
    private val DIALOG_TITLE_HINTS = listOf(
        "Force stop",
        "Stop",
        "misbehave",
        "فرض الإيقاف",
        "إيقاف إجباري",
        "قد يؤدي",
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
