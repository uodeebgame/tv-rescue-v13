package com.example.data.system

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import com.example.service.MaintenanceAccessibilityService

enum class RestartExecutionOutcome {
    DIRECT_REBOOT_TRIGGERED,
    OPENED_SYSTEM_RESTART_UI,
    UNAVAILABLE,
}

enum class UsageAccessLaunchOutcome {
    OPENED_USAGE_ACCESS,
    FELL_BACK_TO_APP_SETTINGS,
    UNAVAILABLE,
}

enum class IntentLaunchResult {
    LAUNCHED,
    NO_HANDLER,
    BLOCKED,
    FAILED,
}

enum class AccessibilitySettingsLaunchOutcome {
    OPENED_ACCESSIBILITY,
    OPENED_ACCESSIBILITY_NO_SERVICE_LIST,
    OPENED_SETTINGS_FALLBACK,
    NO_HANDLER,
    BLOCKED,
    FAILED,
}

data class AccessibilitySettingsLaunchResult(
    val outcome: AccessibilitySettingsLaunchOutcome,
    val detail: String? = null,
)

class SystemActionBridge(private val context: Context) {

    fun launchIntentDetailed(activity: Activity?, intent: Intent): Pair<IntentLaunchResult, String?> {
        return try {
            if (activity != null) {
                activity.startActivity(intent)
            } else {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
            IntentLaunchResult.LAUNCHED to null
        } catch (e: ActivityNotFoundException) {
            IntentLaunchResult.NO_HANDLER to (e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName)
        } catch (e: SecurityException) {
            IntentLaunchResult.BLOCKED to (e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName)
        } catch (t: Throwable) {
            val detail = listOfNotNull(
                t.javaClass.simpleName,
                t.message?.takeIf { it.isNotBlank() },
            ).joinToString(": ")
            IntentLaunchResult.FAILED to detail
        }
    }

    fun launchIntent(activity: Activity?, intent: Intent): IntentLaunchResult =
        launchIntentDetailed(activity, intent).first

    /**
     * Resolves TV Rescue's real AccessibilityService [ComponentName] from the manifest, falling
     * back to the runtime `packageName` + [MaintenanceAccessibilityService] class name.
     */
    fun expectedAccessibilityComponentName(): ComponentName {
        val fallback = ComponentName(context.packageName, MaintenanceAccessibilityService::class.java.name)
        return runCatching {
            val queryIntent = Intent(AccessibilityService.SERVICE_INTERFACE).setPackage(context.packageName)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.queryIntentServices(queryIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.queryIntentServices(queryIntent, 0)
            }
            val exact = resolved.firstOrNull {
                it.serviceInfo?.name == MaintenanceAccessibilityService::class.java.name
            }?.serviceInfo
            val target = exact ?: resolved.firstOrNull()?.serviceInfo
            if (target != null && !target.packageName.isNullOrBlank() && !target.name.isNullOrBlank()) {
                ComponentName(target.packageName, target.name)
            } else {
                fallback
            }
        }.getOrDefault(fallback)
    }

    fun isAccessibilityServiceRegisteredInSystem(): Boolean {
        val expected = expectedAccessibilityComponentName()
        return try {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
            val installed = am.getInstalledAccessibilityServiceList().orEmpty()
            installed.any { matchesAccessibilityComponent(it, expected) }
        } catch (_: Throwable) {
            false
        }
    }

    fun isAccessibilityServiceEnabled(): Boolean {
        val expected = expectedAccessibilityComponentName()
        return try {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            val enabledByManager = am
                ?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .orEmpty()
                .any { matchesAccessibilityComponent(it, expected) }
            if (enabledByManager) return true

            // Fallback to Settings.Secure in case AccessibilityManager lags right after returning from Settings
            val raw = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty()
            raw.split(':')
                .mapNotNull { entry -> ComponentName.unflattenFromString(entry.trim()) }
                .any { componentMatches(it, expected) }
        } catch (_: Throwable) {
            false
        }
    }

    private fun matchesAccessibilityComponent(info: AccessibilityServiceInfo, expected: ComponentName): Boolean {
        val svcInfo = info.resolveInfo?.serviceInfo
        if (svcInfo != null && !svcInfo.packageName.isNullOrBlank() && !svcInfo.name.isNullOrBlank()) {
            if (componentMatches(ComponentName(svcInfo.packageName, svcInfo.name), expected)) {
                return true
            }
        }
        val byId = runCatching { ComponentName.unflattenFromString(info.id) }.getOrNull()
        return byId != null && componentMatches(byId, expected)
    }

    private fun componentMatches(actual: ComponentName, expected: ComponentName): Boolean {
        if (!actual.packageName.equals(expected.packageName, ignoreCase = false)) return false
        val actualClass = if (actual.className.startsWith(".")) {
            "${actual.packageName}${actual.className}"
        } else {
            actual.className
        }
        val expectedClass = if (expected.className.startsWith(".")) {
            "${expected.packageName}${expected.className}"
        } else {
            expected.className
        }
        return actualClass == expectedClass
    }

    fun openAccessibilitySettingsDetailed(activity: Activity?): AccessibilitySettingsLaunchResult {
        val (a11yResult, a11yDetail) = launchIntentDetailed(
            activity,
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
        )
        if (a11yResult == IntentLaunchResult.LAUNCHED) {
            return if (isAccessibilityServiceRegisteredInSystem()) {
                AccessibilitySettingsLaunchResult(AccessibilitySettingsLaunchOutcome.OPENED_ACCESSIBILITY)
            } else {
                AccessibilitySettingsLaunchResult(
                    outcome = AccessibilitySettingsLaunchOutcome.OPENED_ACCESSIBILITY_NO_SERVICE_LIST,
                    detail = expectedAccessibilityComponentName().flattenToString(),
                )
            }
        }

        val (fallbackResult, fallbackDetail) = launchIntentDetailed(
            activity,
            Intent(Settings.ACTION_SETTINGS),
        )
        if (fallbackResult == IntentLaunchResult.LAUNCHED) {
            return AccessibilitySettingsLaunchResult(
                outcome = AccessibilitySettingsLaunchOutcome.OPENED_SETTINGS_FALLBACK,
                detail = a11yDetail ?: a11yResult.name,
            )
        }

        val outcome = when (a11yResult) {
            IntentLaunchResult.NO_HANDLER -> AccessibilitySettingsLaunchOutcome.NO_HANDLER
            IntentLaunchResult.BLOCKED -> AccessibilitySettingsLaunchOutcome.BLOCKED
            else -> AccessibilitySettingsLaunchOutcome.FAILED
        }
        return AccessibilitySettingsLaunchResult(
            outcome = outcome,
            detail = a11yDetail ?: fallbackDetail ?: a11yResult.name,
        )
    }

    fun openAccessibilitySettingsWithResult(activity: Activity?): IntentLaunchResult {
        return when (openAccessibilitySettingsDetailed(activity).outcome) {
            AccessibilitySettingsLaunchOutcome.OPENED_ACCESSIBILITY,
            AccessibilitySettingsLaunchOutcome.OPENED_ACCESSIBILITY_NO_SERVICE_LIST,
            AccessibilitySettingsLaunchOutcome.OPENED_SETTINGS_FALLBACK,
            -> IntentLaunchResult.LAUNCHED
            AccessibilitySettingsLaunchOutcome.NO_HANDLER -> IntentLaunchResult.NO_HANDLER
            AccessibilitySettingsLaunchOutcome.BLOCKED -> IntentLaunchResult.BLOCKED
            AccessibilitySettingsLaunchOutcome.FAILED -> IntentLaunchResult.FAILED
        }
    }

    fun openAccessibilitySettings(activity: Activity?): Boolean =
        openAccessibilitySettingsWithResult(activity) == IntentLaunchResult.LAUNCHED

    @Suppress("DEPRECATION")
    fun hasUsageStatsAccess(): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName,
                )
            } else {
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName,
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Throwable) {
            false
        }
    }

    fun canResolveUsageAccessSettings(): Boolean = firstResolvable(usageAccessCandidates()) != null

    fun openUsageAccessSettings(activity: Activity?): Boolean =
        openUsageAccessSettingsWithFallback(activity) != UsageAccessLaunchOutcome.UNAVAILABLE

    fun openUsageAccessSettingsWithFallback(activity: Activity?): UsageAccessLaunchOutcome {
        if (launchIntent(activity, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) == IntentLaunchResult.LAUNCHED) {
            return UsageAccessLaunchOutcome.OPENED_USAGE_ACCESS
        }
        if (launchIntent(activity, Intent(Settings.ACTION_APPLICATION_SETTINGS)) == IntentLaunchResult.LAUNCHED) {
            return UsageAccessLaunchOutcome.FELL_BACK_TO_APP_SETTINGS
        }
        return if (launchIntent(activity, Intent(Settings.ACTION_SETTINGS)) == IntentLaunchResult.LAUNCHED) {
            UsageAccessLaunchOutcome.FELL_BACK_TO_APP_SETTINGS
        } else {
            UsageAccessLaunchOutcome.UNAVAILABLE
        }
    }

    fun openUsageAccessSettingsWithResult(activity: Activity?): IntentLaunchResult =
        launchFirstWithResult(activity, usageAccessCandidates())

    /**
     * Routes directly to Android TV's Internal Storage / Apps Settings (where Cached Data and
     * per-app storage controls live).
     */
    fun canOfferStorageSettings(): Boolean = firstResolvable(storageSettingsCandidates()) != null

    fun buildStorageSettingsIntent(): Intent? = firstResolvable(storageSettingsCandidates())

    fun openStorageSettingsWithResult(activity: Activity?): IntentLaunchResult =
        launchFirstWithResult(activity, storageSettingsCandidates())

    fun canResolveAppDetails(packageName: String): Boolean {
        return try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName"),
            )
            intent.resolveActivity(context.packageManager) != null
        } catch (_: Throwable) {
            false
        }
    }

    fun openAppDetailsWithResult(activity: Activity?, packageName: String): IntentLaunchResult {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName"),
        )
        return launchIntent(activity, intent)
    }

    fun openAppDetails(activity: Activity?, packageName: String): Boolean =
        openAppDetailsWithResult(activity, packageName) == IntentLaunchResult.LAUNCHED

    fun canResolveAllAppsSettings(): Boolean = firstResolvable(allAppsSettingsCandidates()) != null

    fun openAllAppsSettingsWithResult(activity: Activity?): IntentLaunchResult =
        launchFirstWithResult(activity, allAppsSettingsCandidates())

    fun openAllAppsSettings(activity: Activity?): Boolean =
        openAllAppsSettingsWithResult(activity) == IntentLaunchResult.LAUNCHED

    fun canResolveTvSettings(): Boolean = firstResolvable(tvSettingsCandidates()) != null

    fun openDeviceSettingsForRestartOrUpdateWithResult(activity: Activity?): IntentLaunchResult =
        launchFirstWithResult(activity, tvRestartCandidates())

    fun openDeviceSettingsForRestartOrUpdate(activity: Activity?): Boolean =
        openDeviceSettingsForRestartOrUpdateWithResult(activity) == IntentLaunchResult.LAUNCHED

    fun executeConfirmedRestartWithResult(activity: Activity?): IntentLaunchResult =
        launchFirstWithResult(activity, tvRestartCandidates())

    fun executeConfirmedRestart(activity: Activity?): RestartExecutionOutcome =
        if (executeConfirmedRestartWithResult(activity) == IntentLaunchResult.LAUNCHED) {
            RestartExecutionOutcome.OPENED_SYSTEM_RESTART_UI
        } else {
            RestartExecutionOutcome.UNAVAILABLE
        }

    fun launchUninstallPromptWithResult(activity: Activity?, packageName: String): IntentLaunchResult {
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
        return launchIntent(activity, intent)
    }

    fun launchUninstallPrompt(activity: Activity?, packageName: String): Boolean =
        launchUninstallPromptWithResult(activity, packageName) == IntentLaunchResult.LAUNCHED

    fun openDeveloperOptionsWithResult(activity: Activity?): IntentLaunchResult =
        launchFirstWithResult(
            activity,
            listOf(
                Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
                Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
                Intent(Settings.ACTION_SETTINGS),
            ),
        )

    fun openDeveloperOptions(activity: Activity?): Boolean =
        openDeveloperOptionsWithResult(activity) == IntentLaunchResult.LAUNCHED

    fun openNetworkSettingsWithResult(activity: Activity?): IntentLaunchResult =
        launchFirstWithResult(
            activity,
            listOf(
                Intent(Settings.ACTION_WIFI_SETTINGS),
                Intent(Settings.ACTION_WIRELESS_SETTINGS),
                Intent(Settings.ACTION_SETTINGS),
            ),
        )

    fun openNetworkSettings(activity: Activity?): Boolean =
        openNetworkSettingsWithResult(activity) == IntentLaunchResult.LAUNCHED

    fun launchAppByPackageWithResult(activity: Activity?, packageName: String): IntentLaunchResult {
        val pm = context.packageManager
        val leanback = runCatching { pm.getLeanbackLaunchIntentForPackage(packageName) }.getOrNull()
        val normal = runCatching { pm.getLaunchIntentForPackage(packageName) }.getOrNull()
        val intent = leanback ?: normal ?: return IntentLaunchResult.NO_HANDLER
        return launchIntent(activity, intent)
    }

    fun launchAppByPackage(activity: Activity?, packageName: String): Boolean =
        launchAppByPackageWithResult(activity, packageName) == IntentLaunchResult.LAUNCHED

    fun canResolvePlayStoreUpdates(): Boolean = firstResolvable(playStoreCandidates()) != null

    fun openPlayStoreUpdatesWithResult(activity: Activity?): IntentLaunchResult {
        val candidates = playStoreCandidates()
        if (candidates.isEmpty()) return IntentLaunchResult.NO_HANDLER
        return launchFirstWithResult(activity, candidates)
    }

    fun openPlayStoreUpdates(activity: Activity?): Boolean =
        openPlayStoreUpdatesWithResult(activity) == IntentLaunchResult.LAUNCHED

    private fun usageAccessCandidates(): List<Intent> = listOf(
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
        Intent(Settings.ACTION_APPLICATION_SETTINGS),
        Intent(Settings.ACTION_SECURITY_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )

    private fun storageSettingsCandidates(): List<Intent> = listOf(
        Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
        Intent(Settings.ACTION_MEMORY_CARD_SETTINGS),
        Intent(Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )

    private fun allAppsSettingsCandidates(): List<Intent> = listOf(
        Intent(Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS),
        Intent(Settings.ACTION_APPLICATION_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )

    private fun tvRestartCandidates(): List<Intent> = listOf(
        Intent("android.settings.SYSTEM_SETTINGS"),
        Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )

    private fun tvSettingsCandidates(): List<Intent> = listOf(
        Intent(Settings.ACTION_SETTINGS),
        Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
    )

    private fun playStoreCandidates(): List<Intent> {
        val playLaunchIntent = try {
            context.packageManager.getLaunchIntentForPackage("com.android.vending")
        } catch (_: Throwable) {
            null
        }
        val myAppsIntent = Intent("com.google.android.finsky.VIEW_MY_DOWNLOADS").apply {
            setPackage("com.android.vending")
        }
        return listOfNotNull(playLaunchIntent, myAppsIntent)
    }

    private fun firstResolvable(intents: List<Intent>): Intent? {
        return try {
            intents.firstOrNull { it.resolveActivity(context.packageManager) != null }
        } catch (_: Throwable) {
            null
        }
    }

    private fun launchFirstWithResult(activity: Activity?, intents: List<Intent>): IntentLaunchResult {
        var worstFailure = IntentLaunchResult.NO_HANDLER
        for (intent in intents) {
            val result = launchIntent(activity, intent)
            if (result == IntentLaunchResult.LAUNCHED) return IntentLaunchResult.LAUNCHED
            if (result == IntentLaunchResult.BLOCKED) {
                worstFailure = IntentLaunchResult.BLOCKED
            } else if (result == IntentLaunchResult.FAILED && worstFailure == IntentLaunchResult.NO_HANDLER) {
                worstFailure = IntentLaunchResult.FAILED
            }
        }
        return worstFailure
    }
}
