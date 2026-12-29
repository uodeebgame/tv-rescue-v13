package com.example.domain.action

import com.egyphs.tvrescue.R

data class ProtectionDecision(
    val isProtected: Boolean,
    val reasonRes: Int? = null,
    val isImmutableCore: Boolean = false,
    val reasonCode: String? = null,
)

/**
 * Prevents Smart Memory Management, Quick Clean, and Bloatware actions from ever touching
 * essential Android TV subsystems (Settings, launchers/home, active IMEs, SystemUI,
 * Google Play Services/Store, system-critical/persistent packages, TV input framework,
 * Widevine DRM, Bluetooth/remote controls, or TV Rescue itself), plus user-pinned apps.
 */
object ProtectedAppsPolicy {

    private val CORE_PLAY_SERVICES_PACKAGES = setOf(
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.google.android.partnersetup",
    )

    private val PLAY_STORE_PACKAGES = setOf(
        "com.android.vending",
    )

    private val KNOWN_SETTINGS_PACKAGES = setOf(
        "com.android.settings",
        "com.android.tv.settings",
        "com.google.android.tv.settings",
    )

    private val KNOWN_LAUNCHER_PACKAGES = setOf(
        "com.google.android.tvlauncher",
        "com.google.android.apps.tv.launcherx",
        "com.google.android.leanbacklauncher",
        "com.android.launcher",
        "com.android.launcher2",
        "com.android.launcher3",
        "com.android.tv.launcher",
        "com.google.android.apps.nexuslauncher",
    )

    private val SYSTEM_UI_PACKAGES = setOf(
        "com.android.systemui",
    )

    private val CORE_TV_SYSTEM_PACKAGES = setOf(
        "android",
        "com.android.tv",
        "com.google.android.tv",
        "com.android.providers.tv",
        "com.android.bluetooth",
        "com.android.bluetoothmidiservice",
        "com.android.providers.media",
        "com.android.providers.downloads",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.shell",
        "com.android.phone",
        "com.android.keychain",
        "com.android.inputdevices",
        "com.android.certinstaller",
        "com.android.ext.services",
        "com.google.android.ext.services",
        "com.google.android.tv.remote.service",
        "com.android.webview",
        "com.google.android.webview",
    )

    private val DRM_PREFIXES = listOf(
        "com.android.drm",
        "com.widevine",
        "com.google.android.drm",
    )

    private val TV_INPUT_PREFIXES = listOf(
        "com.android.tv.tuner",
        "com.google.android.tv.tif",
        "com.android.tv.input",
    )

    private val SYSTEM_PROVIDER_PREFIX = "com.android.providers."

    fun evaluate(
        packageName: String,
        selfPackageName: String,
        defaultLauncherPackage: String?,
        enabledImePackages: Set<String> = emptySet(),
        userProtectedPackages: Set<String> = emptySet(),
        activeMediaPackages: Set<String> = emptySet(),
        homeLauncherPackages: Set<String> = emptySet(),
        resolvedSettingsPackages: Set<String> = emptySet(),
        isSystemCritical: Boolean = false,
    ): ProtectionDecision {
        val isHomeLauncher = (!defaultLauncherPackage.isNullOrBlank() && packageName == defaultLauncherPackage) ||
            packageName in homeLauncherPackages ||
            packageName in KNOWN_LAUNCHER_PACKAGES
        val isSettings = packageName in KNOWN_SETTINGS_PACKAGES ||
            packageName in resolvedSettingsPackages ||
            packageName.endsWith(".settings", ignoreCase = true)
        val isSystemUi = packageName in SYSTEM_UI_PACKAGES ||
            packageName.endsWith(".systemui", ignoreCase = true)
        return when {
            packageName == selfPackageName -> ProtectionDecision(
                isProtected = true,
                reasonRes = R.string.protected_reason_self,
                isImmutableCore = true,
                reasonCode = "self_app",
            )
            isSettings -> ProtectionDecision(
                isProtected = true,
                reasonRes = R.string.protected_reason_tv_core,
                isImmutableCore = true,
                reasonCode = "protected_settings",
            )
            isHomeLauncher -> ProtectionDecision(
                isProtected = true,
                reasonRes = R.string.protected_reason_launcher,
                isImmutableCore = true,
                reasonCode = "protected_launcher",
            )
            packageName in enabledImePackages -> ProtectionDecision(
                isProtected = true,
                reasonRes = R.string.protected_reason_ime,
                isImmutableCore = true,
                reasonCode = "protected_ime",
            )
            isSystemUi -> ProtectionDecision(
                isProtected = true,
                reasonRes = R.string.protected_reason_tv_core,
                isImmutableCore = true,
                reasonCode = "protected_system_ui",
            )
            packageName in CORE_PLAY_SERVICES_PACKAGES -> ProtectionDecision(
                isProtected = true,
                reasonRes = R.string.protected_reason_play_services,
                isImmutableCore = true,
                reasonCode = "protected_play_services",
            )
            packageName in PLAY_STORE_PACKAGES -> ProtectionDecision(
                isProtected = true,
                reasonRes = R.string.protected_reason_play_services,
                isImmutableCore = true,
                reasonCode = "protected_play_store",
            )
            isSystemCritical ||
                packageName in CORE_TV_SYSTEM_PACKAGES ||
                packageName.startsWith(SYSTEM_PROVIDER_PREFIX) ||
                TV_INPUT_PREFIXES.any { packageName.startsWith(it) } -> ProtectionDecision(
                isProtected = true,
                reasonRes = R.string.protected_reason_tv_core,
                isImmutableCore = true,
                reasonCode = "protected_system_critical",
            )
            DRM_PREFIXES.any { packageName.startsWith(it) } -> ProtectionDecision(
                isProtected = true,
                reasonRes = R.string.protected_reason_drm,
                isImmutableCore = true,
                reasonCode = "protected_drm",
            )
            packageName in activeMediaPackages -> ProtectionDecision(
                isProtected = true,
                reasonRes = R.string.protected_reason_active_media,
                isImmutableCore = false,
                reasonCode = "protected_active_media",
            )
            packageName in userProtectedPackages -> ProtectionDecision(
                isProtected = true,
                reasonRes = R.string.protected_reason_user_pinned,
                isImmutableCore = false,
                reasonCode = "protected_user_pinned",
            )
            else -> ProtectionDecision(isProtected = false)
        }
    }
}
