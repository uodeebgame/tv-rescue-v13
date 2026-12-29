package com.example

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Looper
import android.os.storage.StorageManager
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.room.Room
import com.egyphs.tvrescue.R
import com.example.data.local.db.LocalMaintenanceRepository
import com.example.data.local.db.TvRescueDatabase
import com.example.data.system.AccessibilitySettingsLaunchOutcome
import com.example.data.system.AndroidDeviceTelemetryAdapter
import com.example.data.system.OwnCacheCleaner
import com.example.data.system.SystemActionBridge
import com.example.data.system.TweaksAndSafManager
import com.example.design.TvRescueTheme
import com.example.domain.action.HeadroomAnalyzer
import com.example.domain.action.OemBloatwareCatalog
import com.example.domain.action.ProtectedAppsPolicy
import com.example.domain.model.ActionProvenance
import com.example.domain.model.ActionState
import com.example.domain.model.AnimationScaleOption
import com.example.domain.model.AppActivityStatus
import com.example.domain.model.AppCandidate
import com.example.domain.model.AppCategory
import com.example.domain.model.AppFilter
import com.example.domain.model.AppLocaleOption
import com.example.domain.model.BloatwareSafety
import com.example.domain.model.CapabilityMode
import com.example.domain.model.CloseAppsQueueState
import com.example.domain.model.DeepScanActionType
import com.example.domain.model.DeviceSnapshot
import com.example.domain.model.DnsServerProbe
import com.example.domain.model.HandoffType
import com.example.domain.model.KernelMemoryAudit
import com.example.domain.model.MaintenanceActionResult
import com.example.domain.model.MaintenanceActionType
import com.example.domain.model.MaintenanceModulesState
import com.example.domain.model.NetworkDiagnostics
import com.example.domain.model.QuickCleanAppDiagnostic
import com.example.domain.model.QuickCleanAppOutcomeStatus
import com.example.domain.model.RescueCoreState
import com.example.domain.model.RescueDelta
import com.example.domain.model.RescueOutcomeType
import com.example.service.ActionEngine
import com.example.service.ActionExecutionOutcome
import com.example.domain.model.RescueProgressState
import com.example.domain.model.RescueResult
import com.example.domain.model.RescueStepState
import com.example.domain.model.RescueUiState
import com.example.domain.model.SpeedUpTweaksState
import com.example.domain.model.StorageCategoryItem
import com.example.domain.model.StreamingVerdict
import com.example.domain.model.SystemPermissionsStatus
import com.example.domain.model.ThermalStatusBand
import com.example.domain.model.UiText
import com.example.domain.model.UnusedAppCandidate
import com.example.domain.model.UserSymptom
import com.example.feature.apps.AppsScreen
import com.example.feature.bloatware.BloatwareScreen
import com.example.feature.deepscan.DeepScanScreen
import com.example.feature.details.DetailsScreen
import com.example.feature.home.HomeScreen
import com.example.feature.network.NetworkScreen
import com.example.feature.rescue.RescueScreen
import com.example.feature.rescue.RescueViewModel
import com.example.feature.restart.RestartScreen
import com.example.feature.storage.StorageScreen
import com.example.feature.tweaks.TweaksScreen
import com.example.navigation.TvNavGraph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h720dp-land")
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        runBlocking {
            com.example.data.local.LocalPreferencesRepository(
                ApplicationProvider.getApplicationContext()
            ).resetForTesting()
        }
    }

    @Test
    fun `read English and Arabic localized strings keep clean TV Rescue branding and updated labels`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("TV Rescue", context.getString(R.string.app_name))
        assertEquals("TV RESCUE", context.getString(R.string.brand_lockup_title))
        assertEquals("RESCUE MY TV", context.getString(R.string.rescue_my_tv))
        assertEquals("Deep Scan", context.getString(R.string.nav_deep_scan))
        assertEquals("Close Apps", context.getString(R.string.orbit_step_apps))
        assertEquals("Available Memory", context.getString(R.string.orbit_step_ram))
        assertEquals("Own Files", context.getString(R.string.orbit_step_own_files))
        assertEquals("TV Storage", context.getString(R.string.orbit_step_system_cache))
        assertEquals("Restart", context.getString(R.string.orbit_step_restart))
        assertEquals("System Info", context.getString(R.string.orbit_step_updates))
        assertEquals("OPEN TV STORAGE SETTINGS", context.getString(R.string.storage_manage_cta))
        assertEquals("OPEN TV SETTINGS", context.getString(R.string.open_device_settings))
        assertEquals("OPEN PLAY STORE", context.getString(R.string.open_play_updates))
        assertEquals("MEMORY", context.getString(R.string.home_wing_ram_title))
        assertEquals("CACHE CLEAN", context.getString(R.string.home_wing_cache_title))
        assertEquals("ACTIVE APPS", context.getString(R.string.home_wing_apps_title))
        assertEquals("DEEP SCAN", context.getString(R.string.home_wing_scan_title))
        assertEquals("START TV RESCUE", context.getString(R.string.home_start_rescue_title))
        assertEquals(
            "Available memory: 128 MB · 12.0 KB own cache cleaned",
            context.getString(R.string.result_closed_summary, "128 MB", "12.0 KB"),
        )

        val arConfig = Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("ar"))
        }
        val arContext = context.createConfigurationContext(arConfig)
        assertEquals("TV RESCUE", arContext.getString(R.string.brand_lockup_title))
        assertEquals("إنقاذ التلفاز الآن", arContext.getString(R.string.rescue_my_tv))
        assertEquals("فحص شامل", arContext.getString(R.string.nav_deep_scan))
        assertEquals("إغلاق التطبيقات", arContext.getString(R.string.orbit_step_apps))
        assertEquals("فتح إعدادات التخزين في التلفاز", arContext.getString(R.string.storage_manage_cta))
        assertEquals("غير متاح على هذا التلفاز", arContext.getString(R.string.not_available_on_tv))
    }

    @Test
    fun `own cache cleaner scans and deletes temp files with progress callbacks`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cleaner = OwnCacheCleaner(context)

        val tempFile = File(context.cacheDir, "tv_rescue_temp.bin")
        tempFile.writeBytes(ByteArray(2048) { 1 })
        val codeTempFile = File(context.codeCacheDir, "shader_temp.bin")
        codeTempFile.writeBytes(ByteArray(1024) { 2 })
        assertTrue(tempFile.exists())
        assertTrue(codeTempFile.exists())

        val seenProgressPaths = mutableListOf<String>()
        val firstClean = cleaner.clear { progress ->
            seenProgressPaths.add(progress.currentPath)
        }
        assertTrue(firstClean.deletedBytes >= 3072L)
        assertTrue(firstClean.filesScanned >= 2)
        assertTrue(firstClean.filesDeleted >= 2)
        assertTrue(seenProgressPaths.isNotEmpty())
        assertEquals(0, firstClean.failures)
        assertFalse(tempFile.exists())
        assertFalse(codeTempFile.exists())

        val secondClean = cleaner.clear()
        assertEquals(0L, secondClean.deletedBytes)
        assertEquals(0, secondClean.filesDeleted)
        assertEquals(0, secondClean.failures)
    }

    @Test
    fun `system action bridge resolves internal storage settings and never uses ACTION_MANAGE_STORAGE`() {
        val app = ApplicationProvider.getApplicationContext<Application>()

        val shadowPm = Shadows.shadowOf(app.packageManager)
        val settingsComponent = ComponentName("com.android.tv.settings", "com.android.tv.settings.SettingsActivity")
        shadowPm.addActivityIfNotPresent(settingsComponent)
        shadowPm.addIntentFilterForActivity(
            settingsComponent,
            IntentFilter(Settings.ACTION_INTERNAL_STORAGE_SETTINGS).apply { addCategory("android.intent.category.DEFAULT") },
        )
        shadowPm.addIntentFilterForActivity(
            settingsComponent,
            IntentFilter(Settings.ACTION_SETTINGS).apply { addCategory("android.intent.category.DEFAULT") },
        )

        Shadows.shadowOf(app).checkActivities(true)
        val bridge = SystemActionBridge(app)
        assertFalse(bridge.openAppDetails(null, "com.nonexistent.tv.package"))
        assertFalse(bridge.canResolvePlayStoreUpdates())

        assertTrue(bridge.canOfferStorageSettings())
        val storageIntent = bridge.buildStorageSettingsIntent()
        assertNotNull(storageIntent)
        assertEquals(Settings.ACTION_INTERNAL_STORAGE_SETTINGS, storageIntent?.action)
        assertNotEquals(StorageManager.ACTION_MANAGE_STORAGE, storageIntent?.action)
        assertTrue(bridge.canResolveTvSettings())
    }

    @Test
    fun `home screen single surface shows memory in use clean now details and accessibility prompt without clutter`() {
        var cleanedNow = false
        var openedDetails = false
        var openedA11y = false

        val stateHolder = mutableStateOf(
            RescueUiState(
                snapshot = DeviceSnapshot(
                    capturedAtMillis = 1000L,
                    memoryAvailableBytes = 960L * 1024 * 1024,
                    memoryTotalBytes = 2048L * 1024 * 1024,
                    memoryLowThresholdBytes = 240L * 1024 * 1024,
                    isLowMemoryFlag = false,
                    isLowRamDevice = true,
                    storageAvailableBytes = 4200L * 1024 * 1024,
                    storageTotalBytes = 8192L * 1024 * 1024,
                    allocatableCacheBytes = null,
                    ownCacheBytes = 0L,
                    capabilityMode = CapabilityMode.STANDARD_TV,
                    canLaunchAllCacheClear = false,
                    canLaunchStorageSettings = true,
                    thermalStatus = ThermalStatusBand.COOL,
                ),
                permissionsStatus = SystemPermissionsStatus(
                    hasUsageStatsAccess = false,
                    hasAccessibilityService = false,
                ),
            )
        )

        composeRule.setContent {
            TvRescueTheme {
                HomeScreen(
                    uiState = stateHolder.value,
                    onCleanNow = { cleanedNow = true },
                    onOpenDetails = { openedDetails = true },
                    onOpenAccessibilitySetup = { openedA11y = true },
                )
            }
        }

        // Clutter removed from Home
        composeRule.onNodeWithTag("home_hud_telemetry").assertDoesNotExist()
        composeRule.onNodeWithTag("home_health_score_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("home_tier_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("refresh_telemetry_button").assertDoesNotExist()
        composeRule.onNodeWithTag("language_quick_toggle").assertDoesNotExist()
        composeRule.onNodeWithTag("nav_menu_button").assertDoesNotExist()
        composeRule.onNodeWithTag("home_wing_ram").assertDoesNotExist()
        composeRule.onNodeWithTag("home_wing_cache").assertDoesNotExist()
        composeRule.onNodeWithTag("home_wing_apps").assertDoesNotExist()
        composeRule.onNodeWithTag("home_wing_scan").assertDoesNotExist()
        composeRule.onNodeWithTag("home_play_orb_button").assertDoesNotExist()

        // Single surface: memory readout + thin bar + Clean now + Details + 1-step Accessibility
        composeRule.onNodeWithText("Memory in use").assertIsDisplayed()
        composeRule.onNodeWithTag("home_ram_readout").assertIsDisplayed()
        composeRule.onNodeWithTag("home_ram_usage_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("home_clean_now_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithTag("home_details_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithTag("home_accessibility_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("home_accessibility_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()

        assertTrue(cleanedNow)
        assertTrue(openedDetails)
        assertTrue(openedA11y)

        // When Accessibility is enabled, the prompt disappears
        stateHolder.value = stateHolder.value.copy(
            permissionsStatus = SystemPermissionsStatus(hasAccessibilityService = true),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_accessibility_strip").assertDoesNotExist()
    }

    @Test
    fun `rescue screen full-width stage renders health impact strip without aside and routes actions accurately`() {
        var clickedExternalSystemCleanup = false
        var openedInAppStorage = false
        var openedDeepScan = false
        var clickedCloseQueue = false
        var clickedCleanCache = false
        var launchedPkg: String? = null
        var dismissed = false
        var ranAgain = false
        var returnedHome = false

        val beforeSnap = DeviceSnapshot(
            capturedAtMillis = 900L,
            memoryAvailableBytes = 640L * 1024 * 1024,
            memoryTotalBytes = 2048L * 1024 * 1024,
            memoryLowThresholdBytes = 240L * 1024 * 1024,
            isLowMemoryFlag = false,
            isLowRamDevice = true,
            storageAvailableBytes = 3100L * 1024 * 1024,
            storageTotalBytes = 8192L * 1024 * 1024,
            allocatableCacheBytes = 120L * 1024 * 1024,
            ownCacheBytes = 4096L,
            capabilityMode = CapabilityMode.STANDARD_TV,
            canLaunchAllCacheClear = false,
            canLaunchStorageSettings = true,
            thermalStatus = ThermalStatusBand.COOL,
        )
        val afterSnap = beforeSnap.copy(
            capturedAtMillis = 1200L,
            memoryAvailableBytes = 768L * 1024 * 1024,
            ownCacheBytes = 0L,
        )

        val fakeState = RescueUiState(
            snapshot = afterSnap,
            baselineSnapshot = beforeSnap,
            candidateApps = listOf(
                AppCandidate(
                    packageName = "com.example.stream",
                    label = "StreamTV",
                    category = AppCategory.STREAMING,
                    isSystemApp = false,
                    lastUpdateTimeMillis = 1000L,
                    supportsAppDetails = true,
                    apkFootprintBytes = 42L * 1024L * 1024L,
                    isLikelyActive = true,
                )
            ),
            steps = listOf(
                RescueStepState(1, R.string.orbit_step_apps, ActionState.DONE, ActionProvenance.AUTOMATIC, detailText = UiText.Plain("Closed 2 apps"), metricBadge = "2"),
                RescueStepState(2, R.string.orbit_step_ram, ActionState.DONE, ActionProvenance.AUTOMATIC, detailText = UiText.Plain("+128 MB reclaimed"), metricBadge = "+128 MB"),
                RescueStepState(3, R.string.orbit_step_own_files, ActionState.DONE, ActionProvenance.AUTOMATIC, detailText = UiText.Plain("Removed 4.0 KB"), metricBadge = "4.0 KB"),
                RescueStepState(4, R.string.orbit_step_system_cache, ActionState.WAITING_FOR_USER, ActionProvenance.SYSTEM_MEDIATED, detailText = UiText.Plain("120 MB reclaimable"), metricBadge = "120 MB"),
                RescueStepState(5, R.string.orbit_step_restart, ActionState.DONE, ActionProvenance.AUTOMATIC, detailText = UiText.Resource(R.string.restart_not_needed), metricBadge = "OK"),
                RescueStepState(6, R.string.orbit_step_updates, ActionState.DONE, ActionProvenance.SYSTEM_MEDIATED, detailText = UiText.Resource(R.string.updates_ready_detail), metricBadge = "Ready"),
            ),
            result = RescueResult(
                outcomeType = RescueOutcomeType.SYSTEM_CACHE_AVAILABLE,
                completedActions = listOf("Check"),
                skippedActions = emptyList(),
                ownCacheBeforeBytes = 4096L,
                ownCacheDeletedBytes = 4096L,
                ownCacheFailures = 0,
                ownCacheFilesScanned = 1,
                ownCacheFilesDeleted = 1,
                allocatableCacheBytes = 120L * 1024L * 1024L,
                discoveredAppsCount = 1,
                activeAppsCount = 1,
                processesSignaledCount = 2,
            ),
            feedbackMessageRes = R.string.storage_unavailable_fallback,
        )

        composeRule.setContent {
            TvRescueTheme {
                RescueScreen(
                    uiState = fakeState,
                    onCancelRescue = {},
                    onRunAgain = { ranAgain = true },
                    onRefreshTelemetry = {},
                    onCleanOwnCache = { clickedCleanCache = true },
                    onOpenSystemCleanup = { clickedExternalSystemCleanup = true },
                    onOpenAppRecovery = {},
                    onStartCloseAppsQueue = { clickedCloseQueue = true },
                    onLaunchCurrentQueueApp = {},
                    onSkipCurrentQueueApp = {},
                    onFinishCloseAppsQueue = {},
                    onLaunchAppDetails = { pkg -> launchedPkg = pkg },
                    onOpenRestartGuide = {},
                    onReturnHome = { returnedHome = true },
                    onDismissFeedback = { dismissed = true },
                    onOpenStorage = { openedInAppStorage = true },
                    onOpenDeepScan = { openedDeepScan = true },
                )
            }
        }

        composeRule.onNodeWithTag("rescue_health_summary_strip").assertDoesNotExist()
        composeRule.onNodeWithTag("dismiss_feedback_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithTag("orbit_node_4").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithTag("orbit_node_3").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithTag("quick_app_chip_com.example.stream").assertDoesNotExist()
        composeRule.onNodeWithTag("rescue_close_apps_queue_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithTag("rescue_deep_scan_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithTag("run_rescue_again_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithTag("result_return_home_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()

        assertTrue(dismissed)
        assertTrue(openedInAppStorage)
        assertTrue(openedDeepScan)
        assertFalse(clickedExternalSystemCleanup)
        assertTrue(clickedCloseQueue)
        assertTrue(clickedCleanCache)
        assertEquals(null, launchedPkg)
        assertTrue(ranAgain)
        assertTrue(returnedHome)
    }

    @Test
    fun `deep scan screen displays health score 2x2 metrics and routes finding actions`() {
        val snap = DeviceSnapshot(
            capturedAtMillis = 1000L,
            memoryAvailableBytes = 260L * 1024 * 1024,
            memoryTotalBytes = 2048L * 1024 * 1024,
            memoryLowThresholdBytes = 240L * 1024 * 1024,
            isLowMemoryFlag = false,
            isLowRamDevice = true,
            storageAvailableBytes = 650L * 1024 * 1024,
            storageTotalBytes = 8192L * 1024 * 1024,
            allocatableCacheBytes = 64L * 1024 * 1024,
            ownCacheBytes = 8192L,
            ownCacheFileCount = 2,
            capabilityMode = CapabilityMode.STANDARD_TV,
            canLaunchAllCacheClear = false,
            canLaunchStorageSettings = true,
            thermalStatus = ThermalStatusBand.SEVERE,
            runningProcessesCount = 6,
            systemUptimeMillis = 90 * 60_000L,
            isPowerSaveMode = false,
        )
        val apps = listOf(
            AppCandidate(
                packageName = "com.example.stream",
                label = "StreamTV",
                category = AppCategory.STREAMING,
                isSystemApp = false,
                lastUpdateTimeMillis = 1000L,
                supportsAppDetails = true,
                apkFootprintBytes = 50L * 1024 * 1024,
                isLikelyActive = true,
                isNotForceStopped = true,
                cacheBytes = 96L * 1024 * 1024,
                dataBytes = 140L * 1024 * 1024,
            ),
        )
        val kernel = KernelMemoryAudit(
            pageCacheBytes = 320L * 1024 * 1024,
            buffersBytes = 24L * 1024 * 1024,
            reclaimableSlabBytes = 64L * 1024 * 1024,
            swapTotalBytes = 1024L * 1024 * 1024,
            swapFreeBytes = 128L * 1024 * 1024,
            cpuLoad1m = "1.82",
            cpuLoad5m = "1.45",
            cpuCores = 4,
            thermalHeadroomFraction = 0.78f,
            deviceModel = "Shield TV",
            androidVersion = "Android 14",
        )
        val report = HeadroomAnalyzer.buildDeepScanReport(
            snapshot = snap,
            permissions = SystemPermissionsStatus(hasUsageStatsAccess = true),
            discoveredApps = apps,
            kernelAudit = kernel,
        )
        val executedActions = mutableListOf<Pair<DeepScanActionType, String?>>()
        var managedAppPackage: String? = null
        var rescanned = false

        composeRule.setContent {
            TvRescueTheme {
                DeepScanScreen(
                    uiState = RescueUiState(
                        snapshot = snap,
                        permissionsStatus = SystemPermissionsStatus(hasUsageStatsAccess = true),
                        deepScanReport = report,
                    ),
                    onStartDeepScan = { rescanned = true },
                    onExecuteFindingAction = { action, targetPkg -> executedActions += action to targetPkg },
                    onOpenAppDetails = { pkg -> managedAppPackage = pkg },
                    onDismissFeedback = {},
                )
            }
        }

        composeRule.onNodeWithTag("deep_scan_score_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("deep_scan_thermal_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("deep_scan_hw_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("deep_scan_mem_card").assertIsDisplayed()
        composeRule.onNodeWithTag("deep_scan_thermal_card").assertIsDisplayed()
        composeRule.onNodeWithTag("deep_scan_storage_card").assertIsDisplayed()
        composeRule.onNodeWithTag("deep_scan_consumers_card").assertIsDisplayed()
        composeRule.onNodeWithTag("deep_scan_manage_app_com.example.stream").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithTag("deep_scan_rescan_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithTag("deep_scan_finding_swap_pressure").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("deep_scan_finding_app_cache_hog").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("deep_scan_action_mem_critical")
            .performScrollTo()
            .performTouchInput { click() }
        composeRule.waitForIdle()

        assertTrue(rescanned)
        assertEquals("com.example.stream", managedAppPackage)
        assertTrue(executedActions.any { it.first == DeepScanActionType.CLOSE_ACTIVE_APPS })
    }

    @Test
    fun `apps screen shows Usage Access banner when active filter lacks permission and supports close all`() {
        var clickedCloseBgNow = false
        var clickedGrantUsage = false

        val appsState = RescueUiState(
            appFilter = AppFilter.ACTIVE,
            candidateApps = listOf(
                AppCandidate("com.example.stream", "StreamTV", AppCategory.STREAMING, false, 1000L, true, isLikelyActive = true),
            ),
            permissionsStatus = SystemPermissionsStatus(
                hasUsageStatsAccess = false,
                canOpenAllAppsSettings = false,
            ),
        )

        composeRule.setContent {
            TvRescueTheme {
                AppsScreen(
                    uiState = appsState,
                    onSelectFilter = {},
                    onSelectApp = {},
                    onOpenAppControls = {},
                    onOpenAllAppsSettings = {},
                    onCloseBackgroundAppsNow = { clickedCloseBgNow = true },
                    onRefreshTelemetry = {},
                    onDismissFeedback = {},
                    loadAppIcon = { null },
                    onGrantUsageAccess = { clickedGrantUsage = true },
                )
            }
        }

        composeRule.onNodeWithTag("apps_usage_access_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("apps_grant_usage_access_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithTag("apps_close_bg_now_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithTag("open_all_apps_button").assertDoesNotExist()
        composeRule.waitForIdle()
        assertTrue(clickedGrantUsage)
        assertTrue(clickedCloseBgNow)
    }

    @Test
    fun `restart screen shows manual remote restart guidance and opens device settings without fake reboot button`() {
        var openedSettings = false

        composeRule.setContent {
            TvRescueTheme {
                RestartScreen(
                    uiState = RescueUiState(
                        permissionsStatus = SystemPermissionsStatus(canOpenTvSettings = true),
                    ),
                    onOpenDeviceSettings = { openedSettings = true },
                    onOpenPlayUpdates = {},
                    onRefreshTelemetry = {},
                    onDismissFeedback = {},
                )
            }
        }

        composeRule.onNodeWithTag("restart_now_button").assertDoesNotExist()
        composeRule.onNodeWithTag("restart_confirm_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("open_device_settings_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()
        assertTrue(openedSettings)
    }

    @Test
    fun `storage screen shows storage settings button only when resolvable`() {
        var openedSettings = false
        val storageState = RescueUiState(
            snapshot = DeviceSnapshot(
                capturedAtMillis = 1000L,
                memoryAvailableBytes = 900L * 1024 * 1024,
                memoryTotalBytes = 2048L * 1024 * 1024,
                memoryLowThresholdBytes = 240L * 1024 * 1024,
                isLowMemoryFlag = false,
                isLowRamDevice = true,
                storageAvailableBytes = 2000L * 1024 * 1024,
                storageTotalBytes = 8192L * 1024 * 1024,
                allocatableCacheBytes = 120L * 1024 * 1024,
                ownCacheBytes = 4096L,
                capabilityMode = CapabilityMode.STANDARD_TV,
                canLaunchAllCacheClear = false,
                canLaunchStorageSettings = true,
            ),
            permissionsStatus = SystemPermissionsStatus(canOpenStorageSettings = true),
        )

        composeRule.setContent {
            TvRescueTheme {
                StorageScreen(
                    uiState = storageState,
                    onCleanOwnCache = {},
                    onOpenSystemCleanup = {},
                    onOpenManageStorage = { openedSettings = true },
                    onRefreshTelemetry = {},
                    onDismissFeedback = {},
                )
            }
        }

        composeRule.onNodeWithTag("storage_manage_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()
        assertTrue(openedSettings)
    }

    @Test
    fun `rescue screen renders system confirmation state and reduce motion mode cleanly`() {
        val confirmationState = RescueUiState(
            pendingHandoff = HandoffType.APP_CONTROLS,
            reduceMotion = true,
            largeTextMode = true,
            steps = RescueViewModel.idleOrbitalStepTemplates(),
        )
        assertEquals(RescueCoreState.SYSTEM_CONFIRMATION, confirmationState.rescueCoreState)

        composeRule.setContent {
            TvRescueTheme(reduceMotion = true, largeTextMode = true) {
                RescueScreen(
                    uiState = confirmationState,
                    onCancelRescue = {},
                    onRunAgain = {},
                    onRefreshTelemetry = {},
                    onCleanOwnCache = {},
                    onOpenSystemCleanup = {},
                    onOpenAppRecovery = {},
                    onStartCloseAppsQueue = {},
                    onLaunchCurrentQueueApp = {},
                    onSkipCurrentQueueApp = {},
                    onFinishCloseAppsQueue = {},
                    onLaunchAppDetails = {},
                    onOpenRestartGuide = {},
                    onReturnHome = {},
                    onDismissFeedback = {},
                )
            }
        }

        composeRule.onNodeWithTag("core_system_confirmation").assertIsDisplayed()
        composeRule.onNodeWithTag("orbit_node_6").assertIsDisplayed()
    }

    @Test
    fun `rescue screen renders guided close-all queue actions`() {
        var launchedCurrent = false
        var skippedCurrent = false
        var finishedQueue = false

        val runningQueueState = RescueUiState(
            isRescueRunning = false,
            progress = RescueProgressState(
                phaseIndex = 6,
                totalPhases = 6,
                progressFraction = 1f,
                statusText = UiText.Resource(R.string.progress_complete),
                filesScannedSoFar = 3,
                bytesCleanedSoFar = 8192L,
                appsScannedSoFar = 2,
                activeAppsFoundSoFar = 2,
                processesSignaledSoFar = 2,
            ),
            result = RescueResult(
                outcomeType = RescueOutcomeType.FROZEN_APP,
                completedActions = listOf("Cleared"),
                skippedActions = emptyList(),
                ownCacheBeforeBytes = 8192L,
                ownCacheDeletedBytes = 8192L,
                ownCacheFailures = 0,
                discoveredAppsCount = 2,
                activeAppsCount = 2,
                processesSignaledCount = 2,
            ),
            closeAppsQueue = CloseAppsQueueState(
                queue = listOf(
                    AppCandidate("com.example.stream", "StreamTV", AppCategory.STREAMING, false, 1000L, true, isLikelyActive = true),
                    AppCandidate("com.example.game", "ArcadeTV", AppCategory.GAME, false, 900L, true, isLikelyActive = true),
                ),
                currentIndex = 0,
                isActive = true,
            ),
        )

        composeRule.setContent {
            TvRescueTheme {
                RescueScreen(
                    uiState = runningQueueState,
                    onCancelRescue = {},
                    onRunAgain = {},
                    onRefreshTelemetry = {},
                    onCleanOwnCache = {},
                    onOpenSystemCleanup = {},
                    onOpenAppRecovery = {},
                    onStartCloseAppsQueue = {},
                    onLaunchCurrentQueueApp = { launchedCurrent = true },
                    onSkipCurrentQueueApp = { skippedCurrent = true },
                    onFinishCloseAppsQueue = { finishedQueue = true },
                    onLaunchAppDetails = {},
                    onOpenRestartGuide = {},
                    onReturnHome = {},
                    onDismissFeedback = {},
                )
            }
        }

        composeRule.onNodeWithTag("queue_launch_app_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithTag("queue_skip_app_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.onNodeWithTag("queue_finish_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()

        assertTrue(launchedCurrent)
        assertTrue(skippedCurrent)
        assertTrue(finishedQueue)
    }

    @Test
    fun `rescue view model runs live 6 phases deep scan restart confirm and sticky queue without demo mode`() {
        val app = ApplicationProvider.getApplicationContext<Application>()

        val shadowPm = Shadows.shadowOf(app.packageManager)
        val ytPkg = "com.google.android.youtube.tv"
        val ytInfo = android.content.pm.PackageInfo().apply {
            packageName = ytPkg
            versionName = "2.0"
            applicationInfo = android.content.pm.ApplicationInfo().apply {
                packageName = ytPkg
                flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM
                category = android.content.pm.ApplicationInfo.CATEGORY_VIDEO
                name = "YouTube TV"
            }
        }
        shadowPm.installPackage(ytInfo)
        val comp = ComponentName(ytPkg, "$ytPkg.MainActivity")
        shadowPm.addActivityIfNotPresent(comp)
        shadowPm.addIntentFilterForActivity(
            comp,
            IntentFilter(android.content.Intent.ACTION_MAIN).apply {
                addCategory(android.content.Intent.CATEGORY_LEANBACK_LAUNCHER)
            },
        )

        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        Shadows.shadowOf(am).setProcesses(
            listOf(
                ActivityManager.RunningAppProcessInfo(ytPkg, 2222, arrayOf(ytPkg)).apply {
                    importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
                }
            )
        )

        val tempFile = File(app.cacheDir, "vm_real_cache.tmp")
        tempFile.writeBytes(ByteArray(4096) { 7 })

        val vm = RescueViewModel(app)
        val observedPhases = mutableListOf<Int>()
        val mainLooper = Shadows.shadowOf(Looper.getMainLooper())

        // Verify quick language toggle + accessibility preference persistence
        vm.toggleQuickLanguage()
        vm.setReduceMotion(true)
        vm.setLargeTextMode(true)
        vm.setSoundMuted(true)
        val prefDeadline = System.currentTimeMillis() + 3000L
        while ((vm.uiState.value.locale != AppLocaleOption.ARABIC ||
                !vm.uiState.value.reduceMotion ||
                !vm.uiState.value.largeTextMode ||
                !vm.uiState.value.soundMuted) &&
            System.currentTimeMillis() < prefDeadline
        ) {
            mainLooper.idleFor(50, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        assertEquals(AppLocaleOption.ARABIC, vm.uiState.value.locale)
        assertTrue(vm.uiState.value.reduceMotion)
        assertTrue(vm.uiState.value.largeTextMode)
        assertTrue(vm.uiState.value.soundMuted)

        // Verify Deep Scan populates real DeepScanReport distinct from Rescue
        vm.startDeepScan()
        val deepDeadline = System.currentTimeMillis() + 6000L
        while ((vm.uiState.value.isDeepScanning || vm.uiState.value.deepScanReport == null) &&
            System.currentTimeMillis() < deepDeadline
        ) {
            mainLooper.idleFor(60, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        assertNotNull(vm.uiState.value.deepScanReport)
        assertTrue(vm.uiState.value.deepScanReport!!.totalDiscoveredApps >= 1)
        assertTrue(vm.uiState.value.deepScanReport!!.kernelAudit.cpuCores >= 1)
        assertTrue(vm.uiState.value.deepScanReport!!.kernelAudit.deviceModel.isNotBlank())

        // Verify Rescue flow runs all 6 phases and cleans own temp files
        vm.startRescue(UserSymptom.SLOW_TV)
        val deadline = System.currentTimeMillis() + 10000L
        while (vm.uiState.value.result == null && System.currentTimeMillis() < deadline) {
            mainLooper.idleFor(80, TimeUnit.MILLISECONDS)
            val phase = vm.uiState.value.progress.phaseIndex
            if (phase > 0 && observedPhases.lastOrNull() != phase) {
                observedPhases.add(phase)
            }
            Thread.sleep(10)
        }
        mainLooper.idleFor(300, TimeUnit.MILLISECONDS)

        val state = vm.uiState.value
        val result = state.result
        assertNotNull(result)
        assertEquals(6, state.steps.size)
        assertTrue(observedPhases.containsAll(listOf(1, 2, 3, 4, 5, 6)))
        assertEquals(1f, state.progress.progressFraction)
        assertTrue(state.progress.filesScannedSoFar >= 1)
        assertTrue(state.progress.bytesCleanedSoFar >= 4096L)
        assertTrue(result!!.ownCacheDeletedBytes >= 4096L)
        assertFalse(tempFile.exists())
        assertFalse(state.isRescueRunning)
        assertEquals(RescueCoreState.COMPLETE, state.rescueCoreState)

        // Verify Sticky Queue lifecycle
        vm.startCloseAppsQueue()
        val queueDeadline = System.currentTimeMillis() + 3000L
        while (!vm.uiState.value.closeAppsQueue.isActive && System.currentTimeMillis() < queueDeadline) {
            mainLooper.idleFor(50, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        assertTrue(vm.uiState.value.closeAppsQueue.isActive)
        val firstPkg = vm.uiState.value.closeAppsQueue.currentApp?.packageName
        assertNotNull(firstPkg)
        vm.skipCurrentQueueApp()
        assertTrue(vm.uiState.value.closeAppsQueue.skippedPackages.contains(firstPkg))
        vm.finishCloseAppsQueue()
        assertFalse(vm.uiState.value.closeAppsQueue.isActive)

        // Verify Restart confirmation dialog state toggles
        vm.openRestartConfirmDialog()
        assertTrue(vm.uiState.value.showRestartConfirmDialog)
        vm.dismissRestartConfirmDialog()
        assertFalse(vm.uiState.value.showRestartConfirmDialog)
    }

    @Test
    fun `tv buttons and cards invoke onClick exactly once per pointer click`() {
        var iconClicks = 0
        var pillClicks = 0
        var primaryClicks = 0
        var secondaryClicks = 0
        var cardClicks = 0

        composeRule.setContent {
            TvRescueTheme {
                androidx.compose.foundation.layout.Column {
                    com.example.design.TvIconActionButton(
                        icon = Icons.Rounded.Home,
                        contentDescription = "menu",
                        onClick = { iconClicks++ },
                        testTag = "test_icon_btn",
                    )
                    com.example.design.TvSubtleUtilityPillButton(
                        label = "Pill",
                        icon = null,
                        onClick = { pillClicks++ },
                        testTag = "test_pill_btn",
                    )
                    com.example.design.TvPrimaryActionButton(
                        label = "Primary",
                        icon = Icons.Rounded.Home,
                        onClick = { primaryClicks++ },
                        testTag = "test_primary_btn",
                    )
                    com.example.design.TvSecondaryActionButton(
                        label = "Secondary",
                        icon = null,
                        onClick = { secondaryClicks++ },
                        testTag = "test_secondary_btn",
                    )
                    com.example.design.TvFocusableCard(
                        onClick = { cardClicks++ },
                        testTag = "test_card_btn",
                    ) {
                        androidx.tv.material3.Text("Card")
                    }
                }
            }
        }

        composeRule.onNodeWithTag("test_icon_btn").performTouchInput { click() }
        composeRule.onNodeWithTag("test_pill_btn").performTouchInput { click() }
        composeRule.onNodeWithTag("test_primary_btn").performTouchInput { click() }
        composeRule.onNodeWithTag("test_secondary_btn").performTouchInput { click() }
        composeRule.onNodeWithTag("test_card_btn").performTouchInput { click() }
        composeRule.waitForIdle()

        assertEquals("iconClicks", 1, iconClicks)
        assertEquals("pillClicks", 1, pillClicks)
        assertEquals("primaryClicks", 1, primaryClicks)
        assertEquals("secondaryClicks", 1, secondaryClicks)
        assertEquals("cardClicks", 1, cardClicks)
    }

    @Test
    fun `nav graph routes deep scan active apps wing close background apps and cache wing cleanly`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = Shadows.shadowOf(app.packageManager)

        fun registerApp(pkg: String, label: String, flags: Int, category: Int) {
            val info = android.content.pm.PackageInfo().apply {
                packageName = pkg
                versionName = "1.0"
                applicationInfo = android.content.pm.ApplicationInfo().apply {
                    packageName = pkg
                    this.flags = flags
                    this.category = category
                    name = label
                }
            }
            shadowPm.installPackage(info)
            val comp = ComponentName(pkg, "$pkg.MainActivity")
            shadowPm.addActivityIfNotPresent(comp)
            shadowPm.addIntentFilterForActivity(
                comp,
                IntentFilter(android.content.Intent.ACTION_MAIN).apply {
                    addCategory(android.content.Intent.CATEGORY_LEANBACK_LAUNCHER)
                },
            )
        }

        registerApp("com.google.android.youtube.tv", "YouTube TV", android.content.pm.ApplicationInfo.FLAG_SYSTEM, android.content.pm.ApplicationInfo.CATEGORY_VIDEO)
        registerApp("org.videolan.vlc", "VLC", 0, android.content.pm.ApplicationInfo.CATEGORY_VIDEO)

        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        Shadows.shadowOf(am).setMemoryInfo(
            ActivityManager.MemoryInfo().apply {
                totalMem = 3072L * 1024 * 1024
                availMem = 1200L * 1024 * 1024
                threshold = 240L * 1024 * 1024
                lowMemory = false
            }
        )
        Shadows.shadowOf(am).setProcesses(
            listOf(
                ActivityManager.RunningAppProcessInfo("com.google.android.youtube.tv", 4100, arrayOf("com.google.android.youtube.tv")).apply {
                    importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
                }
            )
        )

        val vm = RescueViewModel(app)
        vm.settleDelayMillis = 40L
        vm.setSoundMuted(true)
        vm.setReduceMotion(true)

        val mainLooper = Shadows.shadowOf(Looper.getMainLooper())
        val setupDeadline = System.currentTimeMillis() + 3000L
        while (vm.uiState.value.candidateApps.isEmpty() && System.currentTimeMillis() < setupDeadline) {
            mainLooper.idleFor(50, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }

        composeRule.setContent {
            val state by vm.uiState.collectAsState()
            TvRescueTheme(reduceMotion = state.reduceMotion) {
                TvNavGraph(
                    uiState = state,
                    viewModel = vm,
                    launchSystemIntentForResult = {},
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Open Details -> Hardware audit (DeepScanScreen) and verify Back returns to Details
        composeRule.onNodeWithTag("home_details_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("details_list").assertIsDisplayed()
        composeRule.onNodeWithTag("details_row_audit").assertIsDisplayed().performTouchInput { click() }
        val deepDeadline = System.currentTimeMillis() + 5000L
        while ((vm.uiState.value.isDeepScanning || vm.uiState.value.deepScanReport == null) &&
            System.currentTimeMillis() < deepDeadline
        ) {
            mainLooper.idleFor(60, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("deep_scan_score_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_back").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("details_list").assertIsDisplayed()

        // 2. Details -> Apps opens AppsScreen with all TV apps and filter controls
        composeRule.onNodeWithTag("details_row_apps").assertIsDisplayed().performTouchInput { click() }
        mainLooper.idleFor(200, TimeUnit.MILLISECONDS)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("app_filter_active").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()
        assertEquals(AppFilter.ACTIVE, vm.uiState.value.appFilter)
        composeRule.onNodeWithTag("apps_close_bg_now_button").assertIsDisplayed()
        composeRule.onNodeWithTag("app_candidate_com.google.android.youtube.tv").assertIsDisplayed()

        // 3. Empty filter ("GAMES") offers SHOW ALL TV APPS CTA and restores full list
        composeRule.onNodeWithTag("app_filter_games").performTouchInput { click() }
        composeRule.waitForIdle()
        assertEquals(AppFilter.GAMES, vm.uiState.value.appFilter)
        composeRule.onNodeWithTag("apps_show_all_filter_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()
        assertEquals(AppFilter.ALL, vm.uiState.value.appFilter)
        composeRule.onNodeWithTag("apps_candidate_list")
            .performScrollToNode(hasTestTag("app_candidate_org.videolan.vlc"))
        composeRule.onNodeWithTag("app_candidate_org.videolan.vlc").assertIsDisplayed()

        // 4. Clicking "CLOSE ALL BACKGROUND APPS" executes closure and navigates to RescueScreen results (no log overlay!)
        composeRule.onNodeWithTag("apps_close_bg_now_button").performTouchInput { click() }
        val closeDeadline = System.currentTimeMillis() + 6000L
        while ((vm.uiState.value.isRescueRunning || vm.uiState.value.result == null) &&
            System.currentTimeMillis() < closeDeadline
        ) {
            mainLooper.idleFor(100, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        composeRule.waitForIdle()

        assertNotNull(vm.uiState.value.result)
        assertNotNull(vm.uiState.value.result!!.settledAtMillis)
        composeRule.onNodeWithTag("system_log_overlay").assertDoesNotExist()
        composeRule.onNodeWithTag("rescue_health_summary_strip").assertDoesNotExist()
        composeRule.onNodeWithTag("result_return_home_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()

        // 5. Home -> Details -> Storage opens StorageScreen, then Back returns to Details -> Back returns to Home
        composeRule.onNodeWithTag("home_details_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("details_row_storage").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("storage_clean_own_cache_button").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_back").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("details_list").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_back").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()

        // 6. Accessibility OFF: Clean now must NOT pretend to clean; shows 1-step prompt & reason
        vm.isAccessibilityEnabledOverrideForTest = false
        val previousResult = vm.uiState.value.result
        composeRule.onNodeWithTag("home_clean_now_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()
        assertTrue(vm.uiState.value.quickCleanA11yPromptActive)
        composeRule.onNodeWithTag("home_accessibility_strip").assertIsDisplayed()
        composeRule.onNodeWithText("Turn on Accessibility to stop apps.", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(previousResult, vm.uiState.value.result)

        // 7. Accessibility ON: freezes "before" RAM at press time, force-stops queue (skips blocked), shows real delta
        val beforeMemAvail = 1200L * 1024 * 1024
        val afterMemAvail = 1900L * 1024 * 1024
        Shadows.shadowOf(am).setMemoryInfo(
            ActivityManager.MemoryInfo().apply {
                totalMem = 3072L * 1024 * 1024
                availMem = beforeMemAvail
                threshold = 240L * 1024 * 1024
                lowMemory = false
            }
        )
        vm.refreshTelemetry()
        val refreshDeadline = System.currentTimeMillis() + 3000L
        while (vm.uiState.value.isRefreshing && System.currentTimeMillis() < refreshDeadline) {
            mainLooper.idleFor(50, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        composeRule.waitForIdle()

        val attemptedPackages = mutableListOf<String>()
        vm.isAccessibilityEnabledOverrideForTest = true
        vm.quickCleanForceStopExecutorForTest = { app ->
            attemptedPackages.add(app.packageName)
            // Simulate Android actually releasing RAM after stopping YouTube TV
            Shadows.shadowOf(am).setMemoryInfo(
                ActivityManager.MemoryInfo().apply {
                    totalMem = 3072L * 1024 * 1024
                    availMem = afterMemAvail
                    threshold = 240L * 1024 * 1024
                    lowMemory = false
                }
            )
            if (app.packageName == "com.google.android.youtube.tv") {
                ActionExecutionOutcome(
                    packageName = app.packageName,
                    appLabel = app.label,
                    actionType = MaintenanceActionType.FORCE_STOP,
                    result = MaintenanceActionResult.DONE_CONFIRMED,
                    reasonCode = "confirmed_disabled",
                )
            } else {
                ActionExecutionOutcome(
                    packageName = app.packageName,
                    appLabel = app.label,
                    actionType = MaintenanceActionType.FORCE_STOP,
                    result = MaintenanceActionResult.NOT_SUPPORTED,
                    reasonCode = "force_stop_disabled",
                )
            }
        }

        composeRule.onNodeWithTag("home_clean_now_button").assertIsDisplayed().performTouchInput { click() }
        val ramDeadline = System.currentTimeMillis() + 6000L
        while ((vm.uiState.value.isRescueRunning || vm.uiState.value.isRamCleaning || vm.uiState.value.result === previousResult) &&
            System.currentTimeMillis() < ramDeadline
        ) {
            mainLooper.idleFor(100, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        composeRule.waitForIdle()

        assertTrue(attemptedPackages.contains("com.google.android.youtube.tv"))
        assertEquals(beforeMemAvail, vm.uiState.value.quickCleanBeforeSnapshot?.memoryAvailableBytes)
        assertEquals(beforeMemAvail, vm.uiState.value.result?.delta?.baselineSnapshot?.memoryAvailableBytes)
        assertEquals(afterMemAvail, vm.uiState.value.result?.delta?.currentSnapshot?.memoryAvailableBytes)
        assertEquals(1, vm.uiState.value.result?.processesSignaledCount)
        composeRule.onNodeWithTag("home_result_card").assertIsDisplayed()
        composeRule.onNodeWithTag("home_result_delta", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("700 MB freed", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_result_counts", useUnmergedTree = true).assertIsDisplayed()
        // If VLC was queued and skipped due to force_stop_disabled, its exact reason line is visible
        if (vm.uiState.value.quickCleanSkippedDetails.isNotEmpty()) {
            composeRule.onNodeWithTag("home_result_skip_reasons", useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    fun `home screen shows cleaning state and honest before after deltas without fake freed claims`() {
        val beforeSnap = DeviceSnapshot(
            capturedAtMillis = 1000L,
            memoryAvailableBytes = 600L * 1024 * 1024,
            memoryTotalBytes = 3072L * 1024 * 1024,
            memoryLowThresholdBytes = 200L * 1024 * 1024,
            isLowMemoryFlag = false,
            isLowRamDevice = false,
            storageAvailableBytes = 4000L * 1024 * 1024,
            storageTotalBytes = 8192L * 1024 * 1024,
            allocatableCacheBytes = null,
            ownCacheBytes = 0L,
            capabilityMode = CapabilityMode.STANDARD_TV,
            canLaunchAllCacheClear = false,
            canLaunchStorageSettings = true,
            thermalStatus = ThermalStatusBand.COOL,
        )
        val afterFreedSnap = beforeSnap.copy(
            capturedAtMillis = 2000L,
            memoryAvailableBytes = 1500L * 1024 * 1024,
        )
        val afterSameSnap = beforeSnap.copy(capturedAtMillis = 2000L)
        val afterMoreUsedSnap = beforeSnap.copy(
            capturedAtMillis = 2000L,
            memoryAvailableBytes = 400L * 1024 * 1024,
        )

        val activeState = mutableStateOf(
            RescueUiState(
                snapshot = beforeSnap,
                isRamCleaning = false,
                isCacheCleaning = false,
                isRescueRunning = false,
            )
        )

        composeRule.setContent {
            TvRescueTheme {
                HomeScreen(
                    uiState = activeState.value,
                    onCleanNow = {},
                    onOpenDetails = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Clean now").assertIsDisplayed()
        composeRule.onNodeWithTag("home_result_card").assertDoesNotExist()

        // Active clean shows queue progress (app name + remaining count) and suppresses stale result
        activeState.value = activeState.value.copy(
            isRamCleaning = true,
            quickCleanCurrentApp = "YouTube TV",
            quickCleanRemainingCount = 2,
            quickCleanTotalCount = 3,
            ramCleanProgress = 0.33f,
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Cleaning…").assertIsDisplayed()
        composeRule.onNodeWithTag("home_clean_progress").assertIsDisplayed()
        composeRule.onNodeWithText("Stopping YouTube TV", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("2 left", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_result_card").assertDoesNotExist()

        // Freed RAM shows frozen before -> after, positive delta, and real stopped/skipped counts
        val freedDelta = RescueDelta(
            baselineSnapshot = beforeSnap,
            currentSnapshot = afterFreedSnap,
            visitedHandoff = null,
            verifiedAtMillis = 2000L,
        )
        activeState.value = activeState.value.copy(
            snapshot = afterFreedSnap,
            quickCleanBeforeSnapshot = beforeSnap,
            quickCleanCurrentApp = null,
            quickCleanRemainingCount = 0,
            quickCleanStoppedCount = 2,
            quickCleanSkippedCount = 1,
            quickCleanSkippedDetails = listOf("Chrome - force_stop_not_found"),
            isRamCleaning = false,
            latestDelta = freedDelta,
            result = RescueResult(
                outcomeType = RescueOutcomeType.RECOVERED,
                completedActions = listOf("com.a", "com.b"),
                skippedActions = listOf("com.android.chrome"),
                ownCacheBeforeBytes = 0L,
                ownCacheDeletedBytes = 0L,
                ownCacheFailures = 0,
                delta = freedDelta,
                processesSignaledCount = 2,
                appsClosedPackages = listOf("com.a", "com.b"),
                settledAtMillis = 2000L,
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_result_card").assertIsDisplayed()
        composeRule.onNodeWithText("900 MB freed", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("2 stopped · 1 skipped", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_result_skip_reasons", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Chrome - force_stop_not_found", useUnmergedTree = true).assertIsDisplayed()

        // Zero change renders neutral "No change"
        val zeroDelta = freedDelta.copy(currentSnapshot = afterSameSnap)
        activeState.value = activeState.value.copy(
            result = activeState.value.result!!.copy(delta = zeroDelta),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("No change", useUnmergedTree = true).assertIsDisplayed()

        // Negative delta renders honest "more used"
        val moreUsedDelta = freedDelta.copy(currentSnapshot = afterMoreUsedSnap)
        activeState.value = activeState.value.copy(
            result = activeState.value.result!!.copy(delta = moreUsedDelta),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("200 MB more used", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `android telemetry adapter and active filter reflect live running processes and exclude stopped or idle apps`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = Shadows.shadowOf(app.packageManager)

        fun registerTvApp(
            pkg: String,
            label: String,
            flags: Int,
            category: Int,
        ) {
            val info = android.content.pm.PackageInfo().apply {
                packageName = pkg
                versionName = "1.0"
                applicationInfo = android.content.pm.ApplicationInfo().apply {
                    packageName = pkg
                    this.flags = flags
                    this.category = category
                    name = label
                }
            }
            shadowPm.installPackage(info)
            val comp = ComponentName(pkg, "$pkg.MainActivity")
            shadowPm.addActivityIfNotPresent(comp)
            shadowPm.addIntentFilterForActivity(
                comp,
                IntentFilter(android.content.Intent.ACTION_MAIN).apply {
                    addCategory(android.content.Intent.CATEGORY_LEANBACK_LAUNCHER)
                },
            )
        }

        // Preinstalled TV streaming app actively running in OS process list -> active!
        registerTvApp(
            pkg = "com.google.android.youtube.tv",
            label = "YouTube TV",
            flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM,
            category = android.content.pm.ApplicationInfo.CATEGORY_VIDEO,
        )
        // Third-party user streaming app that is NOT in running processes -> NOT active!
        registerTvApp(
            pkg = "com.example.idleplayer",
            label = "Idle Player",
            flags = 0,
            category = android.content.pm.ApplicationInfo.CATEGORY_VIDEO,
        )
        // Force-stopped app -> NOT active even if stale process info existed
        registerTvApp(
            pkg = "com.example.stoppedplayer",
            label = "Stopped Player",
            flags = android.content.pm.ApplicationInfo.FLAG_STOPPED,
            category = android.content.pm.ApplicationInfo.CATEGORY_VIDEO,
        )
        // Core TV settings utility -> NOT active kill candidate
        registerTvApp(
            pkg = "com.android.tv.settings",
            label = "Settings",
            flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM,
            category = android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED,
        )

        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        Shadows.shadowOf(am).setProcesses(
            listOf(
                ActivityManager.RunningAppProcessInfo("com.google.android.youtube.tv", 3001, arrayOf("com.google.android.youtube.tv")).apply {
                    importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
                },
                ActivityManager.RunningAppProcessInfo("com.example.stoppedplayer", 3002, arrayOf("com.example.stoppedplayer")).apply {
                    importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_BACKGROUND
                },
                ActivityManager.RunningAppProcessInfo("com.android.tv.settings", 3003, arrayOf("com.android.tv.settings")).apply {
                    importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_BACKGROUND
                },
            )
        )

        val adapter = AndroidDeviceTelemetryAdapter(
            context = app,
            ownCacheCleaner = OwnCacheCleaner(app),
            systemActionBridge = SystemActionBridge(app),
        )
        val discovered = adapter.discoverCandidateApps()

        val yt = discovered.firstOrNull { it.packageName == "com.google.android.youtube.tv" }
        val idle = discovered.firstOrNull { it.packageName == "com.example.idleplayer" }
        val stopped = discovered.firstOrNull { it.packageName == "com.example.stoppedplayer" }
        val settings = discovered.firstOrNull { it.packageName == "com.android.tv.settings" }

        assertNotNull(yt)
        assertTrue("Running TV streaming app should be active", yt!!.isLikelyActive)
        assertNotNull(idle)
        assertFalse("Idle app with no running process or usage signal must NOT be guessed active", idle!!.isLikelyActive)
        assertNotNull(stopped)
        assertFalse("FLAG_STOPPED app must not be marked active", stopped!!.isLikelyActive)
        assertNotNull(settings)
        assertFalse("Core settings package must not be marked active", settings!!.isLikelyActive)

        composeRule.setContent {
            TvRescueTheme {
                AppsScreen(
                    uiState = RescueUiState(
                        candidateApps = discovered,
                        appFilter = AppFilter.ACTIVE,
                    ),
                    onSelectFilter = {},
                    onSelectApp = {},
                    onOpenAppControls = {},
                    onOpenAllAppsSettings = {},
                    onRefreshTelemetry = {},
                    onDismissFeedback = {},
                    loadAppIcon = { null },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("app_candidate_com.google.android.youtube.tv").assertIsDisplayed()
        composeRule.onNodeWithTag("app_candidate_com.example.idleplayer").assertDoesNotExist()
        composeRule.onNodeWithTag("app_candidate_com.example.stoppedplayer").assertDoesNotExist()
    }

    @Test
    fun `apps screen active filter falls back to unstopped apps when Usage Access is off and Android hides processes`() {
        val candidates = listOf(
            AppCandidate(
                packageName = "com.example.unstopped",
                label = "Unstopped Stream",
                category = AppCategory.STREAMING,
                isSystemApp = false,
                lastUpdateTimeMillis = 1000L,
                supportsAppDetails = true,
                isLikelyActive = false,
                activityStatus = com.example.domain.model.AppActivityStatus.UNSTOPPED,
                isNotForceStopped = true,
            ),
            AppCandidate(
                packageName = "com.example.forcestopped",
                label = "Stopped Stream",
                category = AppCategory.STREAMING,
                isSystemApp = false,
                lastUpdateTimeMillis = 900L,
                supportsAppDetails = true,
                isLikelyActive = false,
                activityStatus = com.example.domain.model.AppActivityStatus.FORCE_STOPPED,
                isNotForceStopped = false,
            ),
        )

        composeRule.setContent {
            TvRescueTheme {
                AppsScreen(
                    uiState = RescueUiState(
                        candidateApps = candidates,
                        appFilter = AppFilter.ACTIVE,
                        permissionsStatus = SystemPermissionsStatus(hasUsageStatsAccess = false),
                    ),
                    onSelectFilter = {},
                    onSelectApp = {},
                    onOpenAppControls = {},
                    onOpenAllAppsSettings = {},
                    onRefreshTelemetry = {},
                    onDismissFeedback = {},
                    loadAppIcon = { null },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("apps_usage_access_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("apps_start_close_queue_button").assertIsDisplayed()
        composeRule.onNodeWithTag("app_candidate_com.example.unstopped").assertIsDisplayed()
        composeRule.onNodeWithTag("app_candidate_com.example.forcestopped").assertDoesNotExist()
    }

    @Test
    fun `orbital rescue stage has zero bounding-box overlap between header, center circle, 6 nodes, and populated 5-button bottom actions`() {
        val state = RescueUiState(
            isRescueRunning = false,
            steps = RescueViewModel.idleOrbitalStepTemplates(),
            candidateApps = listOf(
                AppCandidate("com.stream.tv", "Stream TV", AppCategory.STREAMING, false, 1L, true, isLikelyActive = true),
                AppCandidate("com.game.tv", "Arcade TV", AppCategory.GAME, false, 1L, true, isLikelyActive = true),
            ),
            result = RescueResult(
                outcomeType = RescueOutcomeType.RECOVERED,
                completedActions = listOf("Close Apps: 2"),
                skippedActions = emptyList(),
                ownCacheBeforeBytes = 1024L,
                ownCacheDeletedBytes = 1024L,
                ownCacheFailures = 0,
                discoveredAppsCount = 4,
                activeAppsCount = 2,
                processesSignaledCount = 2,
            ),
        )
        composeRule.setContent {
            TvRescueTheme(reduceMotion = true) {
                RescueScreen(
                    uiState = state,
                    onCancelRescue = {},
                    onRunAgain = {},
                    onRefreshTelemetry = {},
                    onCleanOwnCache = {},
                    onOpenSystemCleanup = {},
                    onOpenAppRecovery = {},
                    onStartCloseAppsQueue = {},
                    onLaunchCurrentQueueApp = {},
                    onSkipCurrentQueueApp = {},
                    onFinishCloseAppsQueue = {},
                    onLaunchAppDetails = {},
                    onOpenRestartGuide = {},
                    onReturnHome = {},
                    onDismissFeedback = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("rescue_health_summary_strip").assertDoesNotExist()
        composeRule.onNodeWithTag("refresh_telemetry_button").assertDoesNotExist()
        composeRule.onNodeWithText("TV READY").assertDoesNotExist()
        composeRule.onNodeWithTag("rescue_close_apps_queue_button").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_app_chip_com.stream.tv").assertDoesNotExist()
        composeRule.onNodeWithTag("rescue_deep_scan_button").assertIsDisplayed()
        composeRule.onNodeWithTag("run_rescue_again_button").assertIsDisplayed()
        composeRule.onNodeWithTag("result_return_home_button").assertIsDisplayed()

        val headerBackRect = composeRule.onNodeWithTag("nav_back").fetchSemanticsNode().boundsInRoot
        val centerRect = composeRule.onNodeWithTag("orbit_center_stage").fetchSemanticsNode().boundsInRoot
        val bottomRect = composeRule.onNodeWithTag("rescue_bottom_actions").fetchSemanticsNode().boundsInRoot
        assertFalse("Center orbit must not overlap bottom actions", centerRect.overlaps(bottomRect))
        assertFalse("Header must not overlap center orbit", headerBackRect.overlaps(centerRect))

        val nodeRects = (1..6).map { idx ->
            composeRule.onNodeWithTag("orbit_node_$idx").fetchSemanticsNode().boundsInRoot
        }
        nodeRects.forEachIndexed { i, rect ->
            assertFalse("Orbit node ${i + 1} must not overlap header", rect.overlaps(headerBackRect))
            assertFalse("Orbit node ${i + 1} must not overlap center stage", rect.overlaps(centerRect))
            assertFalse("Orbit node ${i + 1} must not overlap bottom actions", rect.overlaps(bottomRect))
            for (j in (i + 1) until nodeRects.size) {
                assertFalse("Orbit node ${i + 1} must not overlap node ${j + 1}", rect.overlaps(nodeRects[j]))
            }
        }
    }

    @Test
    fun `weighted health score applies exact 30-25-15-10-10-10 weights and prioritized recommendations`() {
        val snap = DeviceSnapshot(
            capturedAtMillis = 1000L,
            memoryAvailableBytes = 150L * 1024L * 1024L,
            memoryTotalBytes = 1000L * 1024L * 1024L,
            memoryLowThresholdBytes = 100L * 1024L * 1024L,
            isLowMemoryFlag = false,
            isLowRamDevice = true,
            storageAvailableBytes = 500L * 1024L * 1024L,
            storageTotalBytes = 10_000L * 1024L * 1024L, // 5% free (<20%!)
            allocatableCacheBytes = 0L,
            ownCacheBytes = 0L,
            ownCacheFileCount = 0,
            capabilityMode = CapabilityMode.STANDARD_TV,
            canLaunchAllCacheClear = false,
            canLaunchStorageSettings = true,
            thermalStatus = ThermalStatusBand.COOL,
            systemUptimeMillis = 72L * 3_600_000L,
        )
        val kernelAudit = KernelMemoryAudit(psiSomeAvg10 = 15f)
        val breakdown = HeadroomAnalyzer.computeWeightedHealthScore(
            snapshot = snap,
            activeAppsCount = 4,
            unstoppedAppsCount = 5,
            kernelAudit = kernelAudit,
            networkDiagnostics = NetworkDiagnostics(isConnected = true, streamingVerdict = StreamingVerdict.READY_4K),
        )!!

        val expected = kotlin.math.round(
            breakdown.storageScore * 0.30 +
                breakdown.backgroundScore * 0.25 +
                breakdown.ramPsiScore * 0.15 +
                breakdown.thermalScore * 0.10 +
                breakdown.uptimeScore * 0.10 +
                breakdown.networkScore * 0.10
        ).toInt().coerceIn(0, 100)
        assertEquals(expected, breakdown.overallScore)

        val recs = HeadroomAnalyzer.buildPriorityRecommendations(
            snapshot = snap,
            activeAppsCount = 4,
            unstoppedAppsCount = 5,
            kernelAudit = kernelAudit,
            networkDiagnostics = NetworkDiagnostics(isConnected = true),
            tweaksState = SpeedUpTweaksState(),
            hasUsageStatsAccess = false,
        )
        assertTrue(recs.any { it.id == "rec_storage_low" })
        assertTrue(recs.any { it.id == "rec_bg_apps" })
    }

    @Test
    fun `protected apps policy protects core tv packages and user-pinned apps persisted in Room`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, TvRescueDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LocalMaintenanceRepository(db)
            repo.setAppProtected("com.example.userfav", "User Fav", protect = true)

            val selfDecision = ProtectedAppsPolicy.evaluate(
                packageName = context.packageName,
                selfPackageName = context.packageName,
                defaultLauncherPackage = "com.google.android.tvlauncher",
            )
            assertTrue(selfDecision.isProtected && selfDecision.isImmutableCore)

            val launcherDecision = ProtectedAppsPolicy.evaluate(
                packageName = "com.google.android.tvlauncher",
                selfPackageName = context.packageName,
                defaultLauncherPackage = "com.google.android.tvlauncher",
            )
            assertTrue(launcherDecision.isProtected && launcherDecision.isImmutableCore)

            val userPinnedDecision = ProtectedAppsPolicy.evaluate(
                packageName = "com.example.userfav",
                selfPackageName = context.packageName,
                defaultLauncherPackage = "com.google.android.tvlauncher",
                userProtectedPackages = setOf("com.example.userfav"),
            )
            assertTrue(userPinnedDecision.isProtected)
            assertFalse(userPinnedDecision.isImmutableCore)

            val targets = HeadroomAnalyzer.selectSmartMemoryTargets(
                listOf(
                    AppCandidate("com.google.android.tvlauncher", "Launcher", AppCategory.UTILITY, true, 0L, true, isProtected = true, isLikelyActive = true),
                    AppCandidate("com.example.userfav", "User Fav", AppCategory.STREAMING, false, 0L, true, isProtected = true, isLikelyActive = true),
                    AppCandidate("com.example.heavy", "Heavy App", AppCategory.STREAMING, false, 0L, true, isProtected = false, isLikelyActive = true),
                )
            )
            assertEquals(listOf("com.example.heavy"), targets.map { it.packageName })
        } finally {
            db.close()
        }
    }

    @Test
    fun `bloatware catalog and room backup store work end to end without shell gateway`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, TvRescueDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        try {
            val repo = LocalMaintenanceRepository(db)
            val entry = OemBloatwareCatalog.lookup("com.sony.dtv.demos", isImmutableCore = false)
            assertNotNull(entry)
            assertEquals(BloatwareSafety.SAFE, entry!!.safety)

            repo.saveBloatwareBackup("com.sony.dtv.demos", "Sony Demo", "Sony")
            val backups = repo.getBloatwareBackupsOnce()
            assertEquals(1, backups.size)
            repo.removeBloatwareBackup("com.sony.dtv.demos")
            assertTrue(repo.getBloatwareBackupsOnce().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `network and storage low-target banner screens render interactive actions without tier setup`() {
        val sampleState = RescueUiState(
            snapshot = DeviceSnapshot(
                capturedAtMillis = 1000L,
                memoryAvailableBytes = 800L * 1024L * 1024L,
                memoryTotalBytes = 2048L * 1024L * 1024L,
                memoryLowThresholdBytes = 200L * 1024L * 1024L,
                isLowMemoryFlag = false,
                isLowRamDevice = false,
                storageAvailableBytes = 800L * 1024L * 1024L,
                storageTotalBytes = 8192L * 1024L * 1024L,
                allocatableCacheBytes = 64L * 1024L * 1024L,
                ownCacheBytes = 4096L,
                ownCacheFileCount = 1,
                capabilityMode = CapabilityMode.STANDARD_TV,
                canLaunchAllCacheClear = false,
                canLaunchStorageSettings = true,
                thermalStatus = ThermalStatusBand.COOL,
            ),
            modules = MaintenanceModulesState(
                storageFreePercent = 10,
                storageBelow20Percent = true,
                storageCategories = listOf(
                    StorageCategoryItem("apps", R.string.storage_cat_apps, 2_000_000_000L),
                    StorageCategoryItem("free", R.string.storage_cat_free, 800_000_000L),
                ),
                unusedApps = listOf(
                    UnusedAppCandidate("com.example.oldgame", "Old Game", 42, 320_000_000L, true),
                ),
                networkDiagnostics = NetworkDiagnostics(
                    isConnected = true,
                    isWifi = true,
                    transportLabel = "Wi-Fi",
                    downloadMbps = 34.5,
                    latencyMs = 18L,
                    jitterMs = 3L,
                    streamingVerdict = StreamingVerdict.READY_4K,
                    dnsProbes = listOf(
                        DnsServerProbe("cloudflare", "Cloudflare 1.1.1.1", "1.1.1.1", "one.one.one.one", 14L, true),
                    ),
                ),
                speedUpTweaks = SpeedUpTweaksState(hasSnapshotBackup = true),
            ),
        )

        var benchmarkTriggered = false
        var safPickTriggered = false
        var uninstallPkg: String? = null
        val activeScreen = mutableStateOf(0)

        composeRule.setContent {
            TvRescueTheme {
                when (activeScreen.value) {
                    0 -> StorageScreen(
                        uiState = sampleState,
                        onCleanOwnCache = {},
                        onOpenSystemCleanup = {},
                        onOpenManageStorage = {},
                        onRefreshTelemetry = {},
                        onDismissFeedback = {},
                        onPickSafFolder = { safPickTriggered = true },
                        onUninstallPackage = { uninstallPkg = it },
                    )
                    else -> NetworkScreen(
                        uiState = sampleState,
                        onRunBenchmark = { benchmarkTriggered = true },
                        onApplyPrivateDns = {},
                        onOpenNetworkSettings = {},
                        onDismissFeedback = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("storage_low_warning_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("storage_category_breakdown").assertIsDisplayed()
        composeRule.onNodeWithTag("storage_saf_scan_button").performTouchInput { click() }
        composeRule.onNodeWithTag("storage_uninstall_com.example.oldgame").performTouchInput { click() }
        assertTrue(safPickTriggered)
        assertEquals("com.example.oldgame", uninstallPkg)

        activeScreen.value = 1
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("network_verdict_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("network_run_benchmark_button").performTouchInput { click() }
        composeRule.onNodeWithTag("dns_option_cloudflare").assertIsDisplayed()
        assertTrue(benchmarkTriggered)
    }

    @Test
    fun `clicking Own Files orbit node cleans real cache and shows visible feedback banner even when already clean`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = RescueViewModel(app)
        val mainLooper = Shadows.shadowOf(Looper.getMainLooper())

        val tempFile = File(app.cacheDir, "own_files_click_test.tmp")
        tempFile.writeBytes(ByteArray(4096) { 3 })
        assertTrue(tempFile.exists())

        composeRule.setContent {
            val state by vm.uiState.collectAsState()
            TvRescueTheme(reduceMotion = true) {
                RescueScreen(
                    uiState = state,
                    onCancelRescue = {},
                    onRunAgain = {},
                    onRefreshTelemetry = vm::refreshTelemetry,
                    onCleanOwnCache = vm::cleanOwnCacheStandalone,
                    onOpenSystemCleanup = {},
                    onOpenAppRecovery = {},
                    onStartCloseAppsQueue = {},
                    onLaunchCurrentQueueApp = {},
                    onSkipCurrentQueueApp = {},
                    onFinishCloseAppsQueue = {},
                    onLaunchAppDetails = {},
                    onOpenRestartGuide = {},
                    onReturnHome = {},
                    onDismissFeedback = vm::clearFeedbackMessage,
                )
            }
        }
        composeRule.waitForIdle()

        // Click via touch input on "Own Files" (orbit_node_3) while cache file exists
        composeRule.onNodeWithTag("orbit_node_3").assertIsDisplayed().performTouchInput { click() }

        val cleanDeadline = System.currentTimeMillis() + 5000L
        while ((vm.uiState.value.isCacheCleaning || vm.uiState.value.feedbackText == null) &&
            System.currentTimeMillis() < cleanDeadline
        ) {
            mainLooper.idleFor(50, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        composeRule.waitForIdle()

        assertFalse("Temp cache file must be deleted by clicking Own Files", tempFile.exists())
        composeRule.onNodeWithTag("feedback_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("feedback_banner_text").assertTextContains("4.0 KB", substring = true)

        // Dismiss feedback banner, then click Own Files again via D-pad/accessibility performClick() when cache is 0 B
        composeRule.onNodeWithTag("dismiss_feedback_button").performTouchInput { click() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("feedback_banner").assertDoesNotExist()

        composeRule.onNodeWithTag("orbit_node_3").performClick()

        val reCleanDeadline = System.currentTimeMillis() + 5000L
        while ((vm.uiState.value.isCacheCleaning || vm.uiState.value.feedbackText == null) &&
            System.currentTimeMillis() < reCleanDeadline
        ) {
            mainLooper.idleFor(50, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("feedback_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("feedback_banner_text").assertTextContains("0 B", substring = true)
    }

    @Test
    fun `action engine resolves dynamic settings package and trusts resolved or dot-settings packages only`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = Shadows.shadowOf(app.packageManager)
        val oemDetails = ComponentName("com.vendor.tv.appsettings", "com.vendor.tv.appsettings.DetailsActivity")
        shadowPm.addActivityIfNotPresent(oemDetails)
        shadowPm.addIntentFilterForActivity(
            oemDetails,
            IntentFilter(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                addCategory("android.intent.category.DEFAULT")
                addDataScheme("package")
            },
        )

        val resolvedPkg = ActionEngine.resolveAppDetailsSettingsPackage(app, "com.google.android.youtube.tv")
        assertEquals("com.vendor.tv.appsettings", resolvedPkg)
        assertTrue(ActionEngine.isTrustedSettingsPackage("com.vendor.tv.appsettings", resolvedPkg))
        assertTrue(ActionEngine.isTrustedSettingsPackage("com.android.settings", resolvedPkg))
        assertTrue(ActionEngine.isTrustedSettingsPackage("com.android.tv.settings", resolvedPkg))
        assertTrue(ActionEngine.isTrustedSettingsPackage("com.google.android.tv.settings", resolvedPkg))
        assertFalse(ActionEngine.isTrustedSettingsPackage("com.android.chrome", resolvedPkg))
        assertFalse(ActionEngine.isTrustedSettingsPackage(null, resolvedPkg))
    }

    @Test
    fun `clean now survives executor exception keeps home alive and surfaces step error reason`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = Shadows.shadowOf(app.packageManager)
        val ytComponent = ComponentName("com.google.android.youtube.tv", "com.google.android.youtube.tv.MainActivity")
        shadowPm.addActivityIfNotPresent(ytComponent)
        shadowPm.addIntentFilterForActivity(
            ytComponent,
            IntentFilter("android.intent.action.MAIN").apply {
                addCategory("android.intent.category.LEANBACK_LAUNCHER")
            },
        )

        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        Shadows.shadowOf(am).setMemoryInfo(
            ActivityManager.MemoryInfo().apply {
                totalMem = 3072L * 1024 * 1024
                availMem = 1200L * 1024 * 1024
                threshold = 240L * 1024 * 1024
                lowMemory = false
            }
        )

        val vm = RescueViewModel(app).apply {
            settleDelayMillis = 0L
            isAccessibilityEnabledOverrideForTest = true
            quickCleanForceStopExecutorForTest = {
                throw IllegalStateException("simulated_a11y_stale_node")
            }
        }
        val mainLooper = Shadows.shadowOf(Looper.getMainLooper())

        composeRule.setContent {
            val state by vm.uiState.collectAsState()
            TvRescueTheme(reduceMotion = true) {
                HomeScreen(
                    uiState = state,
                    onCleanNow = vm::runQuickClean,
                    onOpenDetails = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("home_clean_now_button").assertIsDisplayed().performTouchInput { click() }

        val deadline = System.currentTimeMillis() + 5000L
        while ((vm.uiState.value.isRescueRunning || vm.uiState.value.isRamCleaning || vm.uiState.value.result == null) &&
            System.currentTimeMillis() < deadline
        ) {
            mainLooper.idleFor(50, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        composeRule.waitForIdle()

        assertFalse(vm.uiState.value.isRescueRunning)
        assertFalse(vm.uiState.value.isRamCleaning)
        assertNotNull(vm.uiState.value.result)
        assertTrue(
            vm.uiState.value.quickCleanSkippedDetails.any { it.contains("step_error:IllegalStateException") }
        )
        composeRule.onNodeWithTag("home_result_card").assertIsDisplayed()
        composeRule.onNodeWithTag("home_result_skip_reasons", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `accessibility component check matches manifest and turn on chip launches settings with explicit feedback`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val bridge = SystemActionBridge(app)
        val expected = bridge.expectedAccessibilityComponentName()
        assertEquals(app.packageName, expected.packageName)
        assertEquals("com.example.service.MaintenanceAccessibilityService", expected.className)

        // Wrong service enabled -> must stay false
        Settings.Secure.putString(
            app.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            "com.other.app/com.other.app.OtherService",
        )
        assertFalse(bridge.isAccessibilityServiceEnabled())

        // Exact manifest component enabled in Settings.Secure -> must detect as enabled
        Settings.Secure.putString(
            app.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            expected.flattenToString(),
        )
        assertTrue(bridge.isAccessibilityServiceEnabled())

        // Clear for launch-path assertions
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "")

        val shadowPm = Shadows.shadowOf(app.packageManager)
        Shadows.shadowOf(app).checkActivities(true)

        // Neither Accessibility nor Settings available -> explicit NO_HANDLER with detail
        val missingRes = bridge.openAccessibilitySettingsDetailed(null)
        assertEquals(AccessibilitySettingsLaunchOutcome.NO_HANDLER, missingRes.outcome)
        assertNotNull(missingRes.detail)

        // Only generic Settings available -> explicit fallback outcome (never silent)
        val settingsComponent = ComponentName("com.android.tv.settings", "com.android.tv.settings.MainSettings")
        shadowPm.addActivityIfNotPresent(settingsComponent)
        shadowPm.addIntentFilterForActivity(
            settingsComponent,
            IntentFilter(Settings.ACTION_SETTINGS).apply { addCategory("android.intent.category.DEFAULT") },
        )
        val fallbackRes = bridge.openAccessibilitySettingsDetailed(null)
        assertEquals(AccessibilitySettingsLaunchOutcome.OPENED_SETTINGS_FALLBACK, fallbackRes.outcome)
        assertNotNull(fallbackRes.detail)

        // Register ACTION_ACCESSIBILITY_SETTINGS and press Home "Turn on" chip via TvNavGraph
        shadowPm.addIntentFilterForActivity(
            settingsComponent,
            IntentFilter(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply { addCategory("android.intent.category.DEFAULT") },
        )
        val vm = RescueViewModel(app)
        composeRule.setContent {
            val state by vm.uiState.collectAsState()
            TvRescueTheme(reduceMotion = true) {
                TvNavGraph(
                    uiState = state,
                    viewModel = vm,
                    launchSystemIntentForResult = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_accessibility_button").assertIsDisplayed().performTouchInput { click() }
        composeRule.waitForIdle()

        val startedIntent = Shadows.shadowOf(app).nextStartedActivity
        // Drain prior fallback intents and assert an ACTION_ACCESSIBILITY_SETTINGS intent was launched
        val launchedActions = mutableListOf<String?>()
        var next = startedIntent
        while (next != null) {
            launchedActions.add(next.action)
            next = Shadows.shadowOf(app).nextStartedActivity
        }
        assertTrue(launchedActions.contains(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        composeRule.onNodeWithTag("feedback_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("feedback_banner_text").assertTextContains("Opening Android Settings...", substring = true)
    }

    private fun fakeNode(
        label: String? = null,
        viewId: String? = null,
        clickable: Boolean = true,
        nodesById: Map<String, List<AccessibilityNodeInfo>> = emptyMap(),
        nodesByText: Map<String, List<AccessibilityNodeInfo>> = emptyMap(),
        children: List<AccessibilityNodeInfo> = emptyList(),
    ): AccessibilityNodeInfo = object : AccessibilityNodeInfo() {
        override fun getText(): CharSequence? = label
        override fun getContentDescription(): CharSequence? = null
        override fun getViewIdResourceName(): String? = viewId
        override fun isClickable(): Boolean = clickable
        override fun isEnabled(): Boolean = true
        override fun getChildCount(): Int = children.size
        override fun getChild(index: Int): AccessibilityNodeInfo? = children.getOrNull(index)
        override fun getParent(): AccessibilityNodeInfo? = null
        override fun findAccessibilityNodeInfosByViewId(id: String): MutableList<AccessibilityNodeInfo> =
            nodesById[id]?.toMutableList() ?: mutableListOf()
        override fun findAccessibilityNodeInfosByText(text: String): MutableList<AccessibilityNodeInfo> =
            nodesByText.entries
                .filter { (k, _) -> k.contains(text, ignoreCase = true) || text.contains(k, ignoreCase = true) }
                .flatMap { it.value }
                .toMutableList()
    }

    @Test
    fun `confirm dialog button lookup prefers button1 and excludes cancel labels`() {
        // 1) Prefers android:id/button1 ("OK") over android:id/button2 ("Cancel")
        val okButton = fakeNode(label = "OK", viewId = "android:id/button1")
        val cancelButton = fakeNode(label = "Cancel", viewId = "android:id/button2")
        val titleNode = fakeNode(label = "Force stop?", viewId = "android:id/alertTitle")
        val enDialog = fakeNode(
            nodesById = mapOf(
                "android:id/alertTitle" to listOf(titleNode),
                "android:id/button1" to listOf(okButton),
                "android:id/button2" to listOf(cancelButton),
            ),
            nodesByText = mapOf(
                "OK" to listOf(okButton),
                "Cancel" to listOf(cancelButton),
            ),
        )
        assertSame(okButton, ActionEngine.findConfirmDialogButton(enDialog))

        // 2) Rejects Cancel / إلغاء even if placed under android:id/button1
        val mislabeledCancelEn = fakeNode(label = "Cancel", viewId = "android:id/button1")
        val mislabeledCancelAr = fakeNode(label = "إلغاء", viewId = "android:id/button1")
        val cancelOnlyDialog = fakeNode(
            nodesById = mapOf(
                "android:id/alertTitle" to listOf(titleNode),
                "android:id/button1" to listOf(mislabeledCancelEn, mislabeledCancelAr),
                "android:id/button2" to listOf(mislabeledCancelAr),
            ),
            nodesByText = mapOf(
                "Cancel" to listOf(mislabeledCancelEn),
                "إلغاء" to listOf(mislabeledCancelAr),
            ),
        )
        assertNull(ActionEngine.findConfirmDialogButton(cancelOnlyDialog))

        // 3) Matches Arabic "إيقاف" inside a Force stop dialog when button1 id is missing
        val arStop = fakeNode(label = "إيقاف")
        val arCancel = fakeNode(label = "إلغاء")
        val arDialog = fakeNode(
            nodesByText = mapOf(
                "إيقاف" to listOf(arStop),
                "إلغاء" to listOf(arCancel),
            ),
            children = listOf(arCancel, arStop),
        )
        assertSame(arStop, ActionEngine.findConfirmDialogButton(arDialog))

        // 4) Does not treat regular App Info "Force stop" button as a confirm button when no dialog is shown
        val appInfoForceStop = fakeNode(label = "Force stop")
        val appInfoRoot = fakeNode(
            nodesByText = mapOf("Force stop" to listOf(appInfoForceStop)),
            children = listOf(appInfoForceStop),
        )
        assertNull(ActionEngine.findConfirmDialogButton(appInfoRoot))
    }

    @Test
    fun `confirm dialog candidate selection prioritizes TYPE_SYSTEM and android package windows`() {
        val appInfoButton = fakeNode(label = "OK", viewId = "com.android.settings:id/button1")
        val appInfoWindow = ActionEngine.DialogWindowCandidate(
            root = fakeNode(
                nodesByText = mapOf("OK" to listOf(appInfoButton)),
                children = listOf(appInfoButton),
            ),
            windowType = android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION,
            packageName = "com.android.settings",
            isActive = true,
            isFocused = true,
        )

        // Dialog in a separate TYPE_SYSTEM / package="android" window whose button1 is only exposed via viewIdResourceName
        val systemDialogOk = fakeNode(label = "OK", viewId = "android:id/button1")
        val systemDialogCancel = fakeNode(label = "Cancel", viewId = "android:id/button2")
        val systemDialogWindow = ActionEngine.DialogWindowCandidate(
            root = fakeNode(
                children = listOf(systemDialogCancel, systemDialogOk),
            ),
            windowType = android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM,
            packageName = "android",
            isActive = false,
            isFocused = false,
        )

        assertSame(
            systemDialogOk,
            ActionEngine.findConfirmDialogButtonInCandidates(listOf(appInfoWindow, systemDialogWindow)),
        )

        // Unrelated TYPE_SYSTEM chrome (e.g. status bar) with a "Stop" control must not match as a confirm dialog
        val statusBarStop = fakeNode(label = "Stop")
        val statusBarWindow = ActionEngine.DialogWindowCandidate(
            root = fakeNode(
                nodesByText = mapOf("Stop" to listOf(statusBarStop)),
                children = listOf(statusBarStop),
            ),
            windowType = android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM,
            packageName = "com.android.systemui",
            isActive = false,
            isFocused = false,
        )
        assertNull(ActionEngine.findConfirmDialogButtonInCandidates(listOf(statusBarWindow)))
    }

    @Test
    fun `quick clean queues all running and unstopped user apps and waits for settings process exit`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = RescueViewModel(app)
        assertEquals(8_000L, vm.settleTimeoutMillis)

        fun candidate(
            pkg: String,
            label: String,
            isSystem: Boolean = false,
            status: AppActivityStatus = AppActivityStatus.UNSTOPPED,
            likelyActive: Boolean = false,
            notStopped: Boolean = true,
            pss: Long? = null,
            protected: Boolean = false,
            hasLauncherEntry: Boolean = true,
        ) = AppCandidate(
            packageName = pkg,
            label = label,
            category = AppCategory.STREAMING,
            isSystemApp = isSystem,
            lastUpdateTimeMillis = 0L,
            supportsAppDetails = true,
            isLikelyActive = likelyActive,
            activityStatus = status,
            isNotForceStopped = notStopped,
            pssBytes = pss,
            isProtected = protected,
            hasLauncherEntry = hasLauncherEntry,
        )

        val queue = vm.buildQuickCleanQueue(
            discoveredApps = listOf(
                candidate("com.user.light", "Light App", status = AppActivityStatus.LIVE_PROCESS, likelyActive = true, pss = 40L * 1024 * 1024),
                candidate("com.user.heavy", "Heavy App", status = AppActivityStatus.LIVE_PROCESS, likelyActive = true, pss = 220L * 1024 * 1024),
                candidate("com.user.unstopped", "Unstopped App", status = AppActivityStatus.UNSTOPPED, likelyActive = false, notStopped = true),
                candidate("com.user.stopped", "Stopped App", status = AppActivityStatus.FORCE_STOPPED, likelyActive = false, notStopped = false),
                candidate("com.user.protected", "Protected App", status = AppActivityStatus.LIVE_PROCESS, likelyActive = true, protected = true),
                candidate("com.oem.launcher", "TV Launcher", status = AppActivityStatus.LIVE_PROCESS, likelyActive = true),
                candidate("com.google.android.inputmethod.latin", "Gboard", status = AppActivityStatus.LIVE_PROCESS, likelyActive = true),
                candidate(app.packageName, "TV Rescue", status = AppActivityStatus.LIVE_PROCESS, likelyActive = true),
            ),
            selfPackageName = app.packageName,
            homeLauncherPackage = "com.oem.launcher",
            enabledImePackages = setOf("com.google.android.inputmethod.latin"),
            userProtectedPackages = setOf("com.user.protected"),
        )
        assertEquals(
            listOf("com.user.heavy", "com.user.light", "com.user.unstopped"),
            queue.map { it.packageName },
        )

        // Verify AndroidDeviceTelemetryAdapter.isSettingsProcessRunning respects importance & Settings package names
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val adapter = AndroidDeviceTelemetryAdapter(app, OwnCacheCleaner(app), SystemActionBridge(app))
        Shadows.shadowOf(am).setProcesses(
            listOf(
                ActivityManager.RunningAppProcessInfo("com.android.tv.settings", 1234, arrayOf("com.android.tv.settings")).apply {
                    importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED
                }
            )
        )
        assertTrue(adapter.isSettingsProcessRunning())
        Shadows.shadowOf(am).setProcesses(
            listOf(
                ActivityManager.RunningAppProcessInfo("com.android.tv.settings", 1234, arrayOf("com.android.tv.settings")).apply {
                    importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE
                }
            )
        )
        assertFalse(adapter.isSettingsProcessRunning())

        // Verify runQuickClean polls isSettingsProcessRunningForTest before capturing "after" RAM
        val shadowPm = Shadows.shadowOf(app.packageManager)
        val ytComponent = ComponentName("com.google.android.youtube.tv", "com.google.android.youtube.tv.MainActivity")
        shadowPm.addActivityIfNotPresent(ytComponent)
        shadowPm.addIntentFilterForActivity(
            ytComponent,
            IntentFilter("android.intent.action.MAIN").apply {
                addCategory("android.intent.category.LEANBACK_LAUNCHER")
            },
        )
        val memInfoBefore = ActivityManager.MemoryInfo().apply {
            totalMem = 3072L * 1024 * 1024
            availMem = 1200L * 1024 * 1024
            threshold = 240L * 1024 * 1024
            lowMemory = false
        }
        val memInfoAfter = ActivityManager.MemoryInfo().apply {
            totalMem = 3072L * 1024 * 1024
            availMem = 1600L * 1024 * 1024
            threshold = 240L * 1024 * 1024
            lowMemory = false
        }
        Shadows.shadowOf(am).setMemoryInfo(memInfoBefore)

        var pollCount = 0
        vm.settleDelayMillis = 0L
        vm.settleTimeoutMillis = 2_000L
        vm.settlePollIntervalMillis = 25L
        vm.isAccessibilityEnabledOverrideForTest = true
        vm.quickCleanForceStopExecutorForTest = { target ->
            ActionExecutionOutcome(
                packageName = target.packageName,
                appLabel = target.label,
                actionType = MaintenanceActionType.FORCE_STOP,
                result = MaintenanceActionResult.DONE_CONFIRMED,
                reasonCode = "confirmed_disabled",
            )
        }
        vm.isSettingsProcessRunningForTest = {
            pollCount++
            if (pollCount < 3) {
                true
            } else {
                Shadows.shadowOf(am).setMemoryInfo(memInfoAfter)
                false
            }
        }

        val mainLooper = Shadows.shadowOf(Looper.getMainLooper())
        vm.runQuickClean()
        val deadline = System.currentTimeMillis() + 5_000L
        while ((vm.uiState.value.isRescueRunning || vm.uiState.value.result == null) &&
            System.currentTimeMillis() < deadline
        ) {
            mainLooper.idleFor(50, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        assertTrue("Expected Settings process poll >= 3 times, got $pollCount", pollCount >= 3)
        assertEquals(1600L * 1024 * 1024, vm.uiState.value.result?.delta?.currentSnapshot?.memoryAvailableBytes)
        assertEquals(1200L * 1024 * 1024, vm.uiState.value.result?.delta?.baselineSnapshot?.memoryAvailableBytes)
    }

    @Test
    fun `home result shows no drop note when stopped without freeing memory and settle delay is 2s`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = RescueViewModel(app)
        assertEquals(2_000L, vm.settleDelayMillis)

        val total = 3L * 1024 * 1024 * 1024
        val beforeSnap = DeviceSnapshot(
            capturedAtMillis = 1_000L,
            memoryAvailableBytes = 1_700L * 1024 * 1024,
            memoryTotalBytes = total,
            memoryLowThresholdBytes = 240L * 1024 * 1024,
            isLowMemoryFlag = false,
            isLowRamDevice = false,
            storageAvailableBytes = 8L * 1024 * 1024 * 1024,
            storageTotalBytes = 16L * 1024 * 1024 * 1024,
            allocatableCacheBytes = null,
            ownCacheBytes = 0L,
            capabilityMode = CapabilityMode.STANDARD_TV,
            canLaunchAllCacheClear = false,
            canLaunchStorageSettings = true,
        )
        val afterHigherUsedSnap = beforeSnap.copy(
            capturedAtMillis = 5_000L,
            memoryAvailableBytes = 1_650L * 1024 * 1024,
        )
        val afterFreedSnap = beforeSnap.copy(
            capturedAtMillis = 9_000L,
            memoryAvailableBytes = 2_100L * 1024 * 1024,
        )

        val stateHolder = mutableStateOf(
            RescueUiState(
                snapshot = afterHigherUsedSnap,
                quickCleanBeforeSnapshot = beforeSnap,
                quickCleanStoppedCount = 1,
                result = RescueResult(
                    outcomeType = RescueOutcomeType.RECOVERED,
                    completedActions = emptyList(),
                    skippedActions = emptyList(),
                    ownCacheBeforeBytes = 0L,
                    ownCacheDeletedBytes = 0L,
                    ownCacheFailures = 0,
                    delta = RescueDelta(
                        baselineSnapshot = beforeSnap,
                        currentSnapshot = afterHigherUsedSnap,
                        visitedHandoff = null,
                        verifiedAtMillis = 5_000L,
                    ),
                    processesSignaledCount = 1,
                    settledAtMillis = 5_000L,
                ),
            )
        )

        composeRule.setContent {
            TvRescueTheme(reduceMotion = true) {
                HomeScreen(
                    uiState = stateHolder.value,
                    onCleanNow = {},
                    onOpenDetails = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_result_no_drop_note", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Memory did not drop after stopping.")

        // When memory actually dropped, the no-drop warning disappears
        composeRule.runOnIdle {
            stateHolder.value = stateHolder.value.copy(
                snapshot = afterFreedSnap,
                result = stateHolder.value.result?.copy(
                    delta = RescueDelta(
                        baselineSnapshot = beforeSnap,
                        currentSnapshot = afterFreedSnap,
                        visitedHandoff = null,
                        verifiedAtMillis = 9_000L,
                    ),
                ),
            )
        }
        composeRule.waitForIdle()
        assertTrue(
            composeRule.onAllNodes(hasTestTag("home_result_no_drop_note"), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty()
        )
    }

    @Test
    fun `already stopped is counted separately self package is refused and hard timeouts are enforced`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = RescueViewModel(app)
        assertEquals(8_000L, vm.perAppTimeoutMillis)
        assertEquals(60_000L, vm.queueTimeoutMillis)

        // ActionEngine must refuse our own package outright
        val selfStarted = ActionEngine.startAction(
            context = app,
            packageName = app.packageName,
            appLabel = "TV Rescue",
            actionType = MaintenanceActionType.FORCE_STOP,
            defaultLauncherPackage = null,
        )
        assertFalse(selfStarted)
        assertEquals("protected_app", ActionEngine.latestOutcome.value?.reasonCode)

        val shadowPm = Shadows.shadowOf(app.packageManager)
        val chromeComponent = ComponentName("com.android.chrome", "com.google.android.apps.chrome.Main")
        val ytComponent = ComponentName("com.google.android.youtube.tv", "com.google.android.youtube.tv.MainActivity")
        shadowPm.addActivityIfNotPresent(chromeComponent)
        shadowPm.addActivityIfNotPresent(ytComponent)
        shadowPm.addIntentFilterForActivity(
            chromeComponent,
            IntentFilter("android.intent.action.MAIN").apply { addCategory("android.intent.category.LAUNCHER") },
        )
        shadowPm.addIntentFilterForActivity(
            ytComponent,
            IntentFilter("android.intent.action.MAIN").apply { addCategory("android.intent.category.LEANBACK_LAUNCHER") },
        )

        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        Shadows.shadowOf(am).setMemoryInfo(
            ActivityManager.MemoryInfo().apply {
                totalMem = 3072L * 1024 * 1024
                availMem = 1200L * 1024 * 1024
                threshold = 240L * 1024 * 1024
                lowMemory = false
            }
        )

        vm.settleDelayMillis = 0L
        vm.perAppTimeoutMillis = 500L
        vm.isAccessibilityEnabledOverrideForTest = true
        vm.quickCleanForceStopExecutorForTest = { target ->
            if (target.packageName == "com.android.chrome") {
                ActionExecutionOutcome(
                    packageName = target.packageName,
                    appLabel = target.label,
                    actionType = MaintenanceActionType.FORCE_STOP,
                    result = MaintenanceActionResult.NOT_SUPPORTED,
                    reasonCode = "already_stopped",
                )
            } else {
                ActionExecutionOutcome(
                    packageName = target.packageName,
                    appLabel = target.label,
                    actionType = MaintenanceActionType.FORCE_STOP,
                    result = MaintenanceActionResult.DONE_CONFIRMED,
                    reasonCode = "confirmed_disabled",
                )
            }
        }

        val mainLooper = Shadows.shadowOf(Looper.getMainLooper())
        composeRule.setContent {
            val state by vm.uiState.collectAsState()
            TvRescueTheme(reduceMotion = true) {
                HomeScreen(
                    uiState = state,
                    onCleanNow = vm::runQuickClean,
                    onOpenDetails = {},
                )
            }
        }
        composeRule.waitForIdle()
        vm.runQuickClean()

        val deadline = System.currentTimeMillis() + 5_000L
        while ((vm.uiState.value.isRescueRunning || vm.uiState.value.result == null) &&
            System.currentTimeMillis() < deadline
        ) {
            mainLooper.idleFor(50, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        composeRule.waitForIdle()

        assertEquals(1, vm.uiState.value.quickCleanStoppedCount)
        assertEquals(1, vm.uiState.value.quickCleanAlreadyStoppedCount)
        assertEquals(0, vm.uiState.value.quickCleanSkippedCount)
        assertTrue(vm.uiState.value.quickCleanSkippedDetails.isEmpty())
        composeRule.onNodeWithTag("home_result_card").assertIsDisplayed()
        composeRule.onNodeWithTag("home_result_already_stopped", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("1 already stopped", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun `warm up runs before before baseline and home plus details display queue diagnostics`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = Shadows.shadowOf(app.packageManager)
        val chromeComponent = ComponentName("com.android.chrome", "com.google.android.apps.chrome.Main")
        val ytComponent = ComponentName("com.google.android.youtube.tv", "com.google.android.youtube.tv.MainActivity")
        val vlcComponent = ComponentName("org.videolan.vlc", "org.videolan.vlc.MainActivity")
        shadowPm.addActivityIfNotPresent(chromeComponent)
        shadowPm.addActivityIfNotPresent(ytComponent)
        shadowPm.addActivityIfNotPresent(vlcComponent)
        listOf(chromeComponent, ytComponent, vlcComponent).forEach { comp ->
            shadowPm.addIntentFilterForActivity(
                comp,
                IntentFilter("android.intent.action.MAIN").apply { addCategory("android.intent.category.LEANBACK_LAUNCHER") },
            )
        }

        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val initialAvail = 1_500L * 1024 * 1024 // Before Settings warms up
        val warmUpAvail = 1_300L * 1024 * 1024  // After Settings warm-up trip (baseline "before")
        val afterAvail = 1_420L * 1024 * 1024   // After force-stops settle

        Shadows.shadowOf(am).setMemoryInfo(
            ActivityManager.MemoryInfo().apply {
                totalMem = 3072L * 1024 * 1024
                availMem = initialAvail
                threshold = 240L * 1024 * 1024
                lowMemory = false
            }
        )

        val events = mutableListOf<String>()
        var settingsChecks = 0
        val vm = RescueViewModel(app).apply {
            settleDelayMillis = 0L
            settleTimeoutMillis = 1_000L
            settlePollIntervalMillis = 20L
            isAccessibilityEnabledOverrideForTest = true
            quickCleanWarmUpExecutorForTest = { first ->
                events.add("warmup:${first.packageName}")
                Shadows.shadowOf(am).setMemoryInfo(
                    ActivityManager.MemoryInfo().apply {
                        totalMem = 3072L * 1024 * 1024
                        availMem = warmUpAvail
                        threshold = 240L * 1024 * 1024
                        lowMemory = false
                    }
                )
            }
            isSettingsProcessRunningForTest = {
                settingsChecks++
                if (settingsChecks == 1) {
                    events.add("wait_settings_warmup")
                    false
                } else {
                    Shadows.shadowOf(am).setMemoryInfo(
                        ActivityManager.MemoryInfo().apply {
                            totalMem = 3072L * 1024 * 1024
                            availMem = afterAvail
                            threshold = 240L * 1024 * 1024
                            lowMemory = false
                        }
                    )
                    false
                }
            }
            quickCleanForceStopExecutorForTest = { target ->
                events.add("stop:${target.packageName}")
                when (target.packageName) {
                    "com.google.android.youtube.tv" -> ActionExecutionOutcome(
                        packageName = target.packageName,
                        appLabel = target.label,
                        actionType = MaintenanceActionType.FORCE_STOP,
                        result = MaintenanceActionResult.DONE_CONFIRMED,
                        reasonCode = "confirmed_disabled",
                    )
                    "com.android.chrome" -> ActionExecutionOutcome(
                        packageName = target.packageName,
                        appLabel = target.label,
                        actionType = MaintenanceActionType.FORCE_STOP,
                        result = MaintenanceActionResult.NOT_SUPPORTED,
                        reasonCode = "already_stopped",
                    )
                    else -> ActionExecutionOutcome(
                        packageName = target.packageName,
                        appLabel = target.label,
                        actionType = MaintenanceActionType.FORCE_STOP,
                        result = MaintenanceActionResult.FAILED,
                        reasonCode = "stop_not_confirmed",
                    )
                }
            }
        }

        val mainLooper = Shadows.shadowOf(Looper.getMainLooper())
        val showDetails = mutableStateOf(false)
        val detailsStateOverride = mutableStateOf<RescueUiState?>(null)
        composeRule.setContent {
            val state by vm.uiState.collectAsState()
            TvRescueTheme(reduceMotion = true) {
                if (!showDetails.value) {
                    HomeScreen(
                        uiState = state,
                        onCleanNow = vm::runQuickClean,
                        onOpenDetails = {},
                    )
                } else {
                    DetailsScreen(
                        uiState = detailsStateOverride.value ?: state,
                        onOpenApps = {},
                        onOpenStorage = {},
                        onOpenDeepScan = {},
                        onOpenNetwork = {},
                        onOpenTweaks = {},
                        onOpenBloatware = {},
                        onOpenHistory = {},
                        onOpenRestart = {},
                        onOpenAccessibilitySetup = {},
                        onOpenSettings = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        vm.runQuickClean()

        val deadline = System.currentTimeMillis() + 5_000L
        while ((vm.uiState.value.isRescueRunning || vm.uiState.value.result == null) &&
            System.currentTimeMillis() < deadline
        ) {
            mainLooper.idleFor(50, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        composeRule.waitForIdle()

        // Warm-up MUST execute before any force-stop, and baseline must use post-warm-up RAM
        assertTrue(events.firstOrNull()?.startsWith("warmup:") == true)
        assertTrue(events.indexOf("wait_settings_warmup") < events.indexOfFirst { it.startsWith("stop:") })
        assertEquals(warmUpAvail, vm.uiState.value.result?.delta?.baselineSnapshot?.memoryAvailableBytes)
        assertEquals(afterAvail, vm.uiState.value.result?.delta?.currentSnapshot?.memoryAvailableBytes)
        assertEquals(3, vm.uiState.value.quickCleanCandidateCount)
        assertEquals(1, vm.uiState.value.quickCleanStoppedCount)
        assertEquals(1, vm.uiState.value.quickCleanAlreadyStoppedCount)
        assertEquals(1, vm.uiState.value.quickCleanSkippedCount)
        assertEquals(3, vm.uiState.value.quickCleanAppDiagnostics.size)

        composeRule.onNodeWithTag("home_result_queue_summary", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Queue: 3 · 1 stopped · 1 already stopped · 1 skipped")

        // Verify DetailsScreen renders the summary line and every candidate app + excluded reason
        composeRule.runOnIdle {
            detailsStateOverride.value = vm.uiState.value.copy(
                quickCleanExcludedDiagnostics = listOf(
                    QuickCleanAppDiagnostic(
                        packageName = "com.android.settings",
                        label = "Settings",
                        status = QuickCleanAppOutcomeStatus.EXCLUDED,
                        reasonCode = "protected_app",
                    )
                )
            )
            showDetails.value = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("details_queue_summary", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Queue: 3 · 1 stopped · 1 already stopped · 1 skipped")
        composeRule.onNodeWithTag("details_diag_item_com.google.android.youtube.tv", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("details_diag_item_com.android.chrome", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("details_diag_item_org.videolan.vlc", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("details_excluded_item_com.android.settings", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("protected_app", substring = true)
    }

    @Test
    fun `system launcher apps are queued while hard protected packages are excluded with exact reasons`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = Shadows.shadowOf(app.packageManager)

        fun registerApp(
            pkg: String,
            label: String,
            flags: Int,
            category: Int,
            launcherCategory: String? = android.content.Intent.CATEGORY_LEANBACK_LAUNCHER,
        ) {
            val info = android.content.pm.PackageInfo().apply {
                packageName = pkg
                versionName = "1.0"
                applicationInfo = android.content.pm.ApplicationInfo().apply {
                    packageName = pkg
                    this.flags = flags
                    this.category = category
                    name = label
                }
            }
            shadowPm.installPackage(info)
            if (launcherCategory != null) {
                val comp = ComponentName(pkg, "$pkg.MainActivity")
                shadowPm.addActivityIfNotPresent(comp)
                shadowPm.addIntentFilterForActivity(
                    comp,
                    IntentFilter(android.content.Intent.ACTION_MAIN).apply { addCategory(launcherCategory) },
                )
            }
        }

        // Preinstalled system TV apps (must be discovered & queued regardless of FLAG_SYSTEM / UTILITY category)
        registerApp(
            pkg = "com.google.android.youtube.tv",
            label = "YouTube",
            flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM,
            category = android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED,
            launcherCategory = android.content.Intent.CATEGORY_LEANBACK_LAUNCHER,
        )
        registerApp(
            pkg = "com.netflix.ninja",
            label = "Netflix",
            flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM,
            category = android.content.pm.ApplicationInfo.CATEGORY_VIDEO,
            launcherCategory = android.content.Intent.CATEGORY_LEANBACK_LAUNCHER,
        )
        registerApp(
            pkg = "com.android.chrome",
            label = "Chrome",
            flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM,
            category = android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED,
            launcherCategory = android.content.Intent.CATEGORY_LAUNCHER,
        )

        // Hard-protected vital packages (must NEVER enter queue and must appear in excluded diagnostics)
        registerApp("com.android.settings", "Settings", android.content.pm.ApplicationInfo.FLAG_SYSTEM, android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED, android.content.Intent.CATEGORY_LAUNCHER)
        registerApp("com.google.android.tv.settings", "TV Settings", android.content.pm.ApplicationInfo.FLAG_SYSTEM, android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED, android.content.Intent.CATEGORY_LEANBACK_LAUNCHER)
        registerApp("com.google.android.tvlauncher", "TV Home", android.content.pm.ApplicationInfo.FLAG_SYSTEM, android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED, android.content.Intent.CATEGORY_HOME)
        registerApp("com.android.systemui", "System UI", android.content.pm.ApplicationInfo.FLAG_SYSTEM, android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED, null)
        registerApp("com.google.android.gms", "Google Play services", android.content.pm.ApplicationInfo.FLAG_SYSTEM, android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED, null)
        registerApp("com.google.android.gsf", "Google Services Framework", android.content.pm.ApplicationInfo.FLAG_SYSTEM, android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED, null)
        registerApp("com.android.vending", "Play Store", android.content.pm.ApplicationInfo.FLAG_SYSTEM, android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED, android.content.Intent.CATEGORY_LEANBACK_LAUNCHER)
        registerApp("com.google.android.inputmethod.latin", "Gboard", android.content.pm.ApplicationInfo.FLAG_SYSTEM, android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED, android.content.Intent.CATEGORY_LAUNCHER)
        registerApp(
            pkg = "com.oem.criticaldaemon",
            label = "Critical Daemon",
            flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM or android.content.pm.ApplicationInfo.FLAG_PERSISTENT,
            category = android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED,
            launcherCategory = android.content.Intent.CATEGORY_LEANBACK_LAUNCHER,
        )
        // Non-launcher, non-running user app (must be excluded with no_launcher_or_process)
        registerApp("com.example.backgroundless", "Helper Plugin", 0, android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED, null)

        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        Shadows.shadowOf(am).setProcesses(
            listOf(
                ActivityManager.RunningAppProcessInfo("com.android.systemui", 4001, arrayOf("com.android.systemui")).apply {
                    importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
                },
                ActivityManager.RunningAppProcessInfo("com.google.android.gms", 4002, arrayOf("com.google.android.gms")).apply {
                    importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE
                },
                ActivityManager.RunningAppProcessInfo("com.google.android.gsf", 4003, arrayOf("com.google.android.gsf")).apply {
                    importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE
                },
            )
        )

        val adapter = AndroidDeviceTelemetryAdapter(app, OwnCacheCleaner(app), SystemActionBridge(app))
        val discovered = adapter.discoverCandidateApps()
        val vm = RescueViewModel(app)
        val homeLaunchers = setOf("com.google.android.tvlauncher")
        val enabledImes = setOf("com.google.android.inputmethod.latin")

        val queue = vm.buildQuickCleanQueue(
            discoveredApps = discovered,
            selfPackageName = app.packageName,
            homeLauncherPackage = "com.google.android.tvlauncher",
            enabledImePackages = enabledImes,
            userProtectedPackages = emptySet(),
            homeLauncherPackages = homeLaunchers,
        )
        val queuedPkgs = queue.map { it.packageName }.toSet()
        assertTrue("YouTube system app must be queued", "com.google.android.youtube.tv" in queuedPkgs)
        assertTrue("Netflix system app must be queued", "com.netflix.ninja" in queuedPkgs)
        assertTrue("Chrome system launcher app must be queued", "com.android.chrome" in queuedPkgs)

        val excluded = vm.buildExcludedDiagnostics(
            discoveredApps = discovered,
            eligiblePackages = queuedPkgs,
            selfPackageName = app.packageName,
            homeLauncherPackage = "com.google.android.tvlauncher",
            enabledImePackages = enabledImes,
            userProtectedPackages = emptySet(),
            homeLauncherPackages = homeLaunchers,
        ).associateBy { it.packageName }

        assertEquals("protected_settings", excluded["com.android.settings"]?.reasonCode)
        assertEquals("protected_settings", excluded["com.google.android.tv.settings"]?.reasonCode)
        assertEquals("protected_launcher", excluded["com.google.android.tvlauncher"]?.reasonCode)
        assertEquals("protected_system_ui", excluded["com.android.systemui"]?.reasonCode)
        assertEquals("protected_play_services", excluded["com.google.android.gms"]?.reasonCode)
        assertEquals("protected_play_services", excluded["com.google.android.gsf"]?.reasonCode)
        assertEquals("protected_play_store", excluded["com.android.vending"]?.reasonCode)
        assertEquals("protected_ime", excluded["com.google.android.inputmethod.latin"]?.reasonCode)
        assertEquals("protected_system_critical", excluded["com.oem.criticaldaemon"]?.reasonCode)
        assertEquals("self_app", excluded[app.packageName]?.reasonCode)
        assertEquals("no_launcher_or_process", excluded["com.example.backgroundless"]?.reasonCode)
    }

    @Test
    fun `home result card does not cover details button and details remains clickable`() {
        val total = 3L * 1024 * 1024 * 1024
        val beforeSnap = DeviceSnapshot(
            capturedAtMillis = 1_000L,
            memoryAvailableBytes = 1_600L * 1024 * 1024,
            memoryTotalBytes = total,
            memoryLowThresholdBytes = 240L * 1024 * 1024,
            isLowMemoryFlag = false,
            isLowRamDevice = false,
            storageAvailableBytes = 8L * 1024 * 1024 * 1024,
            storageTotalBytes = 16L * 1024 * 1024 * 1024,
            allocatableCacheBytes = null,
            ownCacheBytes = 0L,
            capabilityMode = CapabilityMode.STANDARD_TV,
            canLaunchAllCacheClear = false,
            canLaunchStorageSettings = true,
        )
        val afterSnap = beforeSnap.copy(memoryAvailableBytes = 1_580L * 1024 * 1024)
        var detailsClicked = false

        composeRule.setContent {
            TvRescueTheme(reduceMotion = true) {
                HomeScreen(
                    uiState = RescueUiState(
                        snapshot = afterSnap,
                        quickCleanBeforeSnapshot = beforeSnap,
                        quickCleanCandidateCount = 6,
                        quickCleanStoppedCount = 2,
                        quickCleanAlreadyStoppedCount = 1,
                        quickCleanSkippedCount = 3,
                        quickCleanSkippedDetails = listOf(
                            "App A - confirm_dialog_not_found",
                            "App B - force_stop_not_found",
                            "App C - app_timeout",
                        ),
                        result = RescueResult(
                            outcomeType = RescueOutcomeType.RECOVERED,
                            completedActions = listOf("com.a", "com.b"),
                            skippedActions = listOf("com.c", "com.d", "com.e"),
                            ownCacheBeforeBytes = 0L,
                            ownCacheDeletedBytes = 0L,
                            ownCacheFailures = 0,
                            delta = RescueDelta(beforeSnap, afterSnap, null, 2_000L),
                            processesSignaledCount = 2,
                            settledAtMillis = 2_000L,
                        ),
                    ),
                    onCleanNow = {},
                    onOpenDetails = { detailsClicked = true },
                )
            }
        }
        composeRule.waitForIdle()

        val cleanBounds = composeRule.onNodeWithTag("home_clean_now_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val detailsBounds = composeRule.onNodeWithTag("home_details_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val resultBounds = composeRule.onNodeWithTag("home_result_card").assertIsDisplayed().fetchSemanticsNode().boundsInRoot

        assertFalse("Result card must not overlap Clean now button", resultBounds.overlaps(cleanBounds))
        assertFalse("Result card must not overlap Details button", resultBounds.overlaps(detailsBounds))
        assertTrue("Details button should be above result card", detailsBounds.bottom <= resultBounds.top)

        composeRule.onNodeWithTag("home_details_button").performTouchInput { click() }
        composeRule.waitForIdle()
        assertTrue("Details button must remain clickable while result card is displayed", detailsClicked)
    }
}



