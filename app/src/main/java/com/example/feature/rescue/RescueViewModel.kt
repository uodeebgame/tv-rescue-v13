package com.example.feature.rescue

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.egyphs.tvrescue.R
import com.example.data.local.LocalPreferencesRepository
import com.example.data.local.db.BloatwareBackupEntity
import com.example.data.system.AccessibilitySettingsLaunchOutcome
import com.example.data.system.AndroidDeviceTelemetryAdapter
import com.example.data.system.IntentLaunchResult
import com.example.data.system.OwnCacheCleaner
import com.example.data.system.RestartExecutionOutcome
import com.example.data.system.SystemActionBridge
import com.example.data.system.UsageAccessLaunchOutcome
import com.example.domain.action.HeadroomAnalyzer
import com.example.domain.action.ProtectedAppsPolicy
import com.example.domain.model.ActionProvenance
import com.example.domain.model.ActionState
import com.example.domain.model.AnimationScaleOption
import com.example.domain.model.AppActivityStatus
import com.example.domain.model.AppCandidate
import com.example.domain.model.AppCategory
import com.example.domain.model.AppFilter
import com.example.domain.model.AppLocaleOption
import com.example.domain.model.CapabilityMode
import com.example.domain.model.CloseAppsQueueState
import com.example.domain.model.ThermalStatusBand
import com.example.domain.model.DeviceSnapshot
import com.example.domain.model.HandoffType
import com.example.domain.model.MaintenanceActionLogRecord
import com.example.domain.model.MaintenanceActionResult
import com.example.domain.model.MaintenanceActionType
import com.example.domain.model.PendingAccessibilityAction
import com.example.domain.model.PressureBand
import com.example.domain.model.QuickCleanAppDiagnostic
import com.example.domain.model.QuickCleanAppOutcomeStatus
import com.example.domain.model.RescueDelta
import com.example.domain.model.RescueOutcomeType
import com.example.domain.model.RescueProgressState
import com.example.domain.model.RescueResult
import com.example.domain.model.RescueRunRecord
import com.example.domain.model.RescueStepState
import com.example.domain.model.RescueUiState
import com.example.domain.model.UiText
import com.example.domain.model.UserSymptom
import com.example.service.ActionEngine
import com.example.service.ActionExecutionOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.util.Locale
import java.util.UUID

class RescueViewModel(application: Application) : AndroidViewModel(application) {

    private val ownCacheCleaner = OwnCacheCleaner(application)
    val systemActionBridge = SystemActionBridge(application)
    private val realAdapter = AndroidDeviceTelemetryAdapter(
        context = application,
        ownCacheCleaner = ownCacheCleaner,
        systemActionBridge = systemActionBridge,
    )
    private val preferencesRepository = LocalPreferencesRepository(application)
    private val coordinator = MaintenanceModulesCoordinator(application, realAdapter)

    var settleDelayMillis: Long = 2_000L
    var settleTimeoutMillis: Long = 8_000L
    var settlePollIntervalMillis: Long = 250L
    var perAppTimeoutMillis: Long = 8_000L
    var queueTimeoutMillis: Long = 60_000L
    internal var isSettingsProcessRunningForTest: (() -> Boolean)? = null
    internal var quickCleanWarmUpExecutorForTest: (suspend (AppCandidate) -> Unit)? = null

    private val _uiState = MutableStateFlow(RescueUiState())
    val uiState: StateFlow<RescueUiState> = _uiState.asStateFlow()

    private var rescueJob: Job? = null
    private var deepScanJob: Job? = null
    private var cacheCleanJob: Job? = null
    private var quickCleanOutcomeDeferred: CompletableDeferred<ActionExecutionOutcome>? = null
    private var lastQueueAppPreSnapshot: DeviceSnapshot? = null
    private var latestBloatwareBackups: List<BloatwareBackupEntity> = emptyList()
    private var latestHasTweakBackup: Boolean = false

    internal var isAccessibilityEnabledOverrideForTest: Boolean? = null
    internal var quickCleanForceStopExecutorForTest: (suspend (AppCandidate) -> ActionExecutionOutcome)? = null

    init {
        ActionEngine.setOutcomeListener { outcome ->
            handleActionEngineOutcome(outcome)
        }
        viewModelScope.launch {
            ActionEngine.isRunning.collect { running ->
                _uiState.update { it.copy(isAccessibilityActionRunning = running) }
            }
        }
        viewModelScope.launch {
            preferencesRepository.preferencesFlow.collect { prefs ->
                _uiState.update {
                    it.copy(
                        locale = prefs.locale,
                        reduceMotion = prefs.reduceMotion,
                        largeTextMode = prefs.largeTextMode,
                        soundMuted = prefs.soundMuted,
                        history = prefs.history,
                        accessibilityDisclosureAccepted = prefs.accessibilityDisclosureAccepted,
                        allowedPackages = prefs.allowedAppPackages,
                    )
                }
                if (_uiState.value.snapshot == null) {
                    refreshTelemetry()
                }
            }
        }
        viewModelScope.launch {
            coordinator.maintenanceRepo.actionLogsFlow.collect { entities ->
                val records = entities.map { e ->
                    MaintenanceActionLogRecord(
                        id = e.id,
                        packageName = e.packageName,
                        appLabel = e.appLabel,
                        actionType = runCatching { MaintenanceActionType.valueOf(e.actionType) }
                            .getOrDefault(MaintenanceActionType.FORCE_STOP),
                        result = runCatching { MaintenanceActionResult.valueOf(e.resultStatus) }
                            .getOrDefault(MaintenanceActionResult.FAILED),
                        note = e.note,
                        timestampMillis = e.recordedAtMillis,
                    )
                }
                _uiState.update { it.copy(actionLog = records) }
            }
        }
        viewModelScope.launch {
            combine(
                coordinator.maintenanceRepo.protectedAppsFlow,
                coordinator.maintenanceRepo.bloatwareBackupsFlow,
                coordinator.maintenanceRepo.tweakSnapshotsFlow,
            ) { protectedEntities, bloatBackups, tweakSnaps ->
                Triple(
                    protectedEntities.map { it.packageName }.toSet(),
                    bloatBackups,
                    tweakSnaps.isNotEmpty(),
                )
            }.collect { (protectedPkgs, bloatBackups, hasTweakBackup) ->
                latestBloatwareBackups = bloatBackups
                latestHasTweakBackup = hasTweakBackup
                val currentState = _uiState.value
                val apps = if (currentState.candidateApps.isNotEmpty()) {
                    realAdapter.discoverCandidateApps(userProtectedPackages = protectedPkgs)
                } else {
                    currentState.candidateApps
                }
                val modulesState = coordinator.buildModulesState(
                    snapshot = currentState.snapshot,
                    apps = apps,
                    hasUsageStatsAccess = currentState.permissionsStatus.hasUsageStatsAccess,
                    protectedPackages = protectedPkgs,
                    bloatwareBackups = bloatBackups,
                    hasTweakBackup = hasTweakBackup,
                    existingNetwork = currentState.modules.networkDiagnostics,
                    existingSaf = currentState.modules.safJunkSummary,
                )
                _uiState.update { state ->
                    state.copy(
                        candidateApps = apps,
                        selectedApp = state.selectedApp?.let { prev -> apps.find { it.packageName == prev.packageName } } ?: state.selectedApp,
                        modules = modulesState,
                    )
                }
            }
        }
    }

    override fun onCleared() {
        ActionEngine.setOutcomeListener(null)
        super.onCleared()
    }

    fun refreshTelemetry() {
        if (_uiState.value.isRescueRunning || _uiState.value.isRamCleaning) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true) }
            try {
                val protectedPkgs = _uiState.value.modules.protectedPackages
                val (snapshot, perms, apps) = coroutineScope {
                    val snapDef = async { runCatching { realAdapter.readSnapshot() }.getOrNull() }
                    val permsDef = async { runCatching { realAdapter.readPermissionsStatus() }.getOrNull() }
                    val appsDef = async {
                        runCatching { realAdapter.discoverCandidateApps(userProtectedPackages = protectedPkgs) }.getOrNull()
                    }
                    Triple(snapDef.await(), permsDef.await(), appsDef.await())
                }
                val current = _uiState.value
                val safeSnapshot = snapshot ?: current.snapshot
                val safePerms = perms ?: current.permissionsStatus
                val safeApps = apps ?: current.candidateApps
                val modulesState = runCatching {
                    coordinator.buildModulesState(
                        snapshot = safeSnapshot,
                        apps = safeApps,
                        hasUsageStatsAccess = safePerms.hasUsageStatsAccess,
                        protectedPackages = protectedPkgs,
                        bloatwareBackups = latestBloatwareBackups,
                        hasTweakBackup = latestHasTweakBackup,
                        existingNetwork = current.modules.networkDiagnostics,
                        existingSaf = current.modules.safJunkSummary,
                    )
                }.getOrElse { current.modules }
                _uiState.update { state ->
                    val preservedSelection = state.selectedApp?.let { prev ->
                        safeApps.find { it.packageName == prev.packageName }
                    } ?: safeApps.firstOrNull()
                    state.copy(
                        snapshot = safeSnapshot,
                        permissionsStatus = safePerms,
                        memoryPressure = HeadroomAnalyzer.analyzeMemory(safeSnapshot),
                        storagePressure = HeadroomAnalyzer.analyzeStorage(safeSnapshot),
                        candidateApps = safeApps,
                        selectedApp = preservedSelection,
                        modules = modulesState,
                        isRefreshing = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                _uiState.update { it.copy(isRefreshing = false) }
            }
        }
    }

    suspend fun loadAppIcon(packageName: String): ImageBitmap? = realAdapter.loadAppIcon(packageName)

    fun selectSymptom(symptom: UserSymptom) {
        _uiState.update { it.copy(selectedSymptom = symptom) }
    }

    fun startDeepScan() {
        // Ignore duplicate rapid triggers (e.g. NavGraph + LaunchedEffect or dual pointer/button dispatch)
        if (_uiState.value.isDeepScanning) return

        // Transition to loading synchronously before any suspending DataStore or I/O call
        _uiState.update {
            it.copy(
                isDeepScanning = true,
                deepScanProgressFraction = 0.08f,
                deepScanStatusText = UiText.Resource(R.string.deep_scan_phase_kernel),
                feedbackMessageRes = null,
                feedbackText = null,
                feedbackIsError = false,
                liveAnnouncement = UiText.Resource(R.string.deep_scan_running_title),
            )
        }

        deepScanJob?.cancel()
        deepScanJob = viewModelScope.launch {
            try {
                // Deep Scan is unlimited in v1.3 (no ads or daily scan quota).
                _uiState.update {
                    it.copy(
                        deepScanProgressFraction = 0.14f,
                        deepScanStatusText = UiText.Resource(R.string.deep_scan_phase_kernel),
                    )
                }
                yield()

                // Phase 1/4: Kernel /proc/meminfo, ZRAM Swap, CPU load & Hardware specs
                val kernelAudit = realAdapter.readKernelAndHardwareAudit()
                val perms = realAdapter.readPermissionsStatus()
                delay(140L)

                // Phase 2/4: Per-app Cache MB, Data MB, Usage & Stopped flags
                _uiState.update {
                    it.copy(
                        permissionsStatus = perms,
                        deepScanProgressFraction = 0.36f,
                        deepScanStatusText = UiText.Resource(R.string.deep_scan_phase_apps, listOf(0, 0)),
                    )
                }
                val protectedPkgs = _uiState.value.modules.protectedPackages
                val apps = realAdapter.discoverCandidateApps(
                    onProgress = { scanProgress ->
                        val frac = if (scanProgress.totalDiscovered > 0) {
                            0.36f + 0.36f * (scanProgress.scannedCount.toFloat() / scanProgress.totalDiscovered.toFloat())
                        } else 0.56f
                        _uiState.update { state ->
                            state.copy(
                                deepScanProgressFraction = frac.coerceIn(0.36f, 0.72f),
                                deepScanStatusText = UiText.Resource(
                                    R.string.deep_scan_phase_apps,
                                    listOf(scanProgress.scannedCount, scanProgress.totalDiscovered),
                                ),
                            )
                        }
                    },
                    userProtectedPackages = protectedPkgs,
                )

                // Phase 3/4: Storage Quotas & Reserved Blocks
                _uiState.update {
                    it.copy(
                        deepScanProgressFraction = 0.84f,
                        deepScanStatusText = UiText.Resource(R.string.deep_scan_phase_storage),
                    )
                }
                val snapshot = realAdapter.readSnapshot()
                delay(120L)

                // Phase 4/4: Correlate Thermal Headroom & Forensic Findings
                _uiState.update {
                    it.copy(
                        deepScanProgressFraction = 0.96f,
                        deepScanStatusText = UiText.Resource(R.string.deep_scan_phase_thermal),
                    )
                }
                val curModules = _uiState.value.modules
                val report = HeadroomAnalyzer.buildDeepScanReport(
                    snapshot = snapshot,
                    permissions = perms,
                    discoveredApps = apps,
                    kernelAudit = kernelAudit,
                    networkDiagnostics = curModules.networkDiagnostics,
                    tweaksState = curModules.speedUpTweaks,
                )
                val modulesState = coordinator.buildModulesState(
                    snapshot = snapshot,
                    apps = apps,
                    hasUsageStatsAccess = perms.hasUsageStatsAccess,
                    protectedPackages = protectedPkgs,
                    bloatwareBackups = latestBloatwareBackups,
                    hasTweakBackup = latestHasTweakBackup,
                    existingNetwork = curModules.networkDiagnostics,
                    existingSaf = curModules.safJunkSummary,
                    kernelAudit = kernelAudit,
                )
                delay(100L)

                _uiState.update { state ->
                    val preservedSelection = state.selectedApp?.let { prev ->
                        apps.find { it.packageName == prev.packageName }
                    } ?: apps.firstOrNull()
                    state.copy(
                        snapshot = snapshot,
                        permissionsStatus = perms,
                        memoryPressure = report.memoryPressure,
                        storagePressure = report.storagePressure,
                        candidateApps = apps,
                        selectedApp = preservedSelection,
                        modules = modulesState,
                        isDeepScanning = false,
                        deepScanProgressFraction = 1f,
                        deepScanStatusText = null,
                        deepScanReport = report,
                        liveAnnouncement = UiText.Resource(R.string.deep_scan_complete_announce),
                    )
                }
            } catch (e: CancellationException) {
                _uiState.update {
                    it.copy(
                        isDeepScanning = false,
                        deepScanStatusText = null,
                    )
                }
                throw e
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isDeepScanning = false,
                        deepScanProgressFraction = 0f,
                        deepScanStatusText = null,
                        feedbackMessageRes = null,
                        feedbackText = UiText.Resource(
                            R.string.deep_scan_error_prefix,
                            listOf(
                                t.localizedMessage?.takeIf { msg -> msg.isNotBlank() }
                                    ?: t.javaClass.simpleName,
                            ),
                        ),
                        feedbackIsError = true,
                    )
                }
            }
        }
    }

    fun startRescue(symptom: UserSymptom = UserSymptom.SLOW_TV) {
        rescueJob?.cancel()
        rescueJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    selectedSymptom = symptom,
                    latestDelta = null,
                    steps = buildStepTemplates(),
                    isRescueRunning = true,
                    isRamCleaning = symptom != UserSymptom.UNRESPONSIVE_TV,
                    isCacheCleaning = false,
                    ramCleanProgress = if (symptom != UserSymptom.UNRESPONSIVE_TV) 0.08f else null,
                    cacheCleanProgress = null,
                    result = null,
                    feedbackMessageRes = null,
                    liveAnnouncement = UiText.Resource(R.string.close_apps_active_title),
                    closeAppsQueue = CloseAppsQueueState(),
                    progress = RescueProgressState(
                        phaseIndex = 1,
                        totalPhases = 6,
                        progressFraction = 0.08f,
                        statusText = UiText.Resource(R.string.progress_scanning_apps),
                        currentTarget = "ActivityManager",
                    ),
                )
            }
            yield()

            val baseline = realAdapter.readSnapshot()
            val perms = realAdapter.readPermissionsStatus()
            _uiState.update {
                it.copy(
                    snapshot = baseline,
                    baselineSnapshot = baseline,
                    permissionsStatus = perms,
                    memoryPressure = HeadroomAnalyzer.analyzeMemory(baseline),
                    storagePressure = HeadroomAnalyzer.analyzeStorage(baseline),
                )
            }

            // PROCESS 1: Close background apps first (honoring protected allowlist & Tier 1 force-stop)
            updateStep(1, ActionState.RUNNING, ActionProvenance.AUTOMATIC)
            val protectedPkgs = _uiState.value.modules.protectedPackages
            val discoveredApps = realAdapter.discoverCandidateApps(
                onProgress = { scanProgress ->
                    val frac = if (scanProgress.totalDiscovered > 0) {
                        0.08f + (0.08f * (scanProgress.scannedCount.toFloat() / scanProgress.totalDiscovered.toFloat()))
                    } else 0.12f
                    _uiState.update { state ->
                        state.copy(
                            progress = state.progress.copy(
                                phaseIndex = 1,
                                progressFraction = frac.coerceIn(0.08f, 0.16f),
                                statusText = UiText.Resource(
                                    R.string.progress_scanning_app_item,
                                    listOf(scanProgress.scannedCount, scanProgress.totalDiscovered, scanProgress.currentLabel),
                                ),
                                currentTarget = scanProgress.currentPackage,
                                appsScannedSoFar = scanProgress.scannedCount,
                                activeAppsFoundSoFar = scanProgress.activeCount,
                            )
                        )
                    }
                },
                userProtectedPackages = protectedPkgs,
            )

            // Honest discovery only: standard Android apps cannot kill other apps' processes silently.
            // Users trigger Force stop or Clear cache per allowed app via AccessibilityService.
            val appsAfterClose = discoveredApps
            val activeUserAppsAfter = appsAfterClose.filter { it.isLikelyActive }
            val unstoppedAfter = appsAfterClose.filter { it.isNotForceStopped }
            val actionableRemainingCount = if (activeUserAppsAfter.isNotEmpty()) {
                activeUserAppsAfter.size
            } else {
                unstoppedAfter.size
            }
            val closedPkgs = emptyList<String>()

            val step1State: ActionState
            val step1Provenance: ActionProvenance
            val step1Detail: UiText
            val step1Badge: String
            when {
                symptom == UserSymptom.UNRESPONSIVE_TV -> {
                    step1State = ActionState.SKIPPED
                    step1Provenance = ActionProvenance.AUTOMATIC
                    step1Detail = UiText.Resource(R.string.step4_detail_power_cycle)
                    step1Badge = getLocalizedString(R.string.status_skipped)
                }
                closedPkgs.isNotEmpty() -> {
                    step1State = if (actionableRemainingCount == 0) ActionState.DONE else ActionState.WAITING_FOR_USER
                    step1Provenance = if (actionableRemainingCount == 0) ActionProvenance.AUTOMATIC else ActionProvenance.USER_CONFIRMED
                    step1Detail = UiText.Resource(
                        R.string.step_apps_closed_detail,
                        listOf(closedPkgs.size, actionableRemainingCount),
                    )
                    step1Badge = "${closedPkgs.size}"
                }
                actionableRemainingCount > 0 -> {
                    step1State = ActionState.WAITING_FOR_USER
                    step1Provenance = ActionProvenance.USER_CONFIRMED
                    step1Detail = UiText.Resource(R.string.android_confirmation_detail)
                    step1Badge = "$actionableRemainingCount"
                }
                else -> {
                    step1State = ActionState.DONE
                    step1Provenance = ActionProvenance.AUTOMATIC
                    step1Detail = UiText.Resource(R.string.step4_detail_no_apps)
                    step1Badge = "0"
                }
            }
            updateStep(1, step1State, step1Provenance, step1Detail, metricBadge = step1Badge)
            _uiState.update {
                it.copy(
                    candidateApps = appsAfterClose,
                    liveAnnouncement = UiText.Resource(R.string.announce_close_apps_complete),
                    progress = it.progress.copy(
                        phaseIndex = 1,
                        progressFraction = 0.30f,
                        processesSignaledSoFar = closedPkgs.size,
                        activeAppsFoundSoFar = actionableRemainingCount,
                    ),
                )
            }
            delay(120L)

            // PROCESS 2: Reclaim & measure RAM headroom delta
            updateStep(2, ActionState.RUNNING, ActionProvenance.AUTOMATIC)
            _uiState.update {
                it.copy(
                    progress = it.progress.copy(
                        phaseIndex = 2,
                        progressFraction = 0.36f,
                        statusText = UiText.Resource(R.string.progress_analyzing_memory),
                        currentTarget = "ActivityManager.MemoryInfo",
                    )
                )
            }
            val postKillSnap = realAdapter.readSnapshot()
            val postKillMemBand = HeadroomAnalyzer.analyzeMemory(postKillSnap)
            val memAvailStr = postKillSnap.memoryAvailableBytes?.let(HeadroomAnalyzer::formatBytes)
                ?: getLocalizedString(R.string.not_available_on_tv)
            val step2Detail = UiText.Resource(R.string.ram_reclaimed_detail, listOf(memAvailStr))
            val step2State = if (postKillSnap.memoryAvailableBytes == null) ActionState.NOT_AVAILABLE else ActionState.DONE
            val step2Badge = memAvailStr

            _uiState.update {
                it.copy(
                    snapshot = postKillSnap,
                    memoryPressure = postKillMemBand,
                    storagePressure = HeadroomAnalyzer.analyzeStorage(postKillSnap),
                    ramCleanProgress = if (symptom != UserSymptom.UNRESPONSIVE_TV) 0.96f else null,
                    progress = it.progress.copy(
                        phaseIndex = 2,
                        progressFraction = 0.46f,
                        currentTarget = memAvailStr,
                        ramFreedSoFarBytes = 0L,
                    ),
                )
            }
            delay(200L)
            updateStep(2, step2State, ActionProvenance.AUTOMATIC, step2Detail, metricBadge = step2Badge)
            _uiState.update {
                it.copy(
                    isRamCleaning = false,
                    ramCleanProgress = null,
                    liveAnnouncement = UiText.Resource(R.string.announce_health_complete),
                )
            }
            delay(120L)

            // PROCESS 3: Own files cleanup
            updateStep(3, ActionState.RUNNING, ActionProvenance.AUTOMATIC)
            _uiState.update {
                it.copy(
                    isCacheCleaning = true,
                    cacheCleanProgress = 0.20f,
                    progress = it.progress.copy(
                        phaseIndex = 3,
                        progressFraction = 0.52f,
                        statusText = UiText.Resource(R.string.progress_clearing_cache),
                        currentTarget = "cacheDir / codeCacheDir",
                    )
                )
            }
            val cacheResult = ownCacheCleaner.clear { cp ->
                _uiState.update { state ->
                    state.copy(
                        cacheCleanProgress = (0.25f + (cp.filesScanned.coerceAtMost(20) / 20f) * 0.65f).coerceIn(0.25f, 0.90f),
                        progress = state.progress.copy(
                            phaseIndex = 3,
                            progressFraction = 0.60f,
                            statusText = UiText.Resource(
                                R.string.progress_clearing_cache_item,
                                listOf(cp.filesScanned, HeadroomAnalyzer.formatBytes(cp.bytesDeleted)),
                            ),
                            currentTarget = cp.currentPath,
                            filesScannedSoFar = cp.filesScanned,
                            bytesCleanedSoFar = cp.bytesDeleted,
                        )
                    )
                }
            }
            val cleanedFormatted = HeadroomAnalyzer.formatBytes(cacheResult.deletedBytes)
            val step3Detail = if (cacheResult.deletedBytes > 0L) {
                UiText.Resource(R.string.own_files_done_summary, listOf(cleanedFormatted))
            } else {
                UiText.Resource(R.string.step2_detail_already_clean, listOf(cacheResult.filesScanned))
            }
            delay(180L)
            updateStep(
                3,
                if (cacheResult.failures > 0 && cacheResult.deletedBytes == 0L) ActionState.FAILED_SAFE else ActionState.DONE,
                ActionProvenance.AUTOMATIC,
                step3Detail,
                metricBadge = cleanedFormatted,
            )
            _uiState.update {
                it.copy(
                    isCacheCleaning = false,
                    cacheCleanProgress = null,
                    liveAnnouncement = UiText.Resource(R.string.announce_own_files_complete),
                )
            }
            delay(120L)

            // PROCESS 4: TV storage & system cache check
            updateStep(4, ActionState.RUNNING, ActionProvenance.SYSTEM_MEDIATED)
            _uiState.update {
                it.copy(
                    progress = it.progress.copy(
                        phaseIndex = 4,
                        progressFraction = 0.72f,
                        statusText = UiText.Resource(R.string.progress_probing_storage),
                        currentTarget = "StorageManager",
                    )
                )
            }
            val refreshed = realAdapter.readSnapshot()
            val refreshedStorageBand = HeadroomAnalyzer.analyzeStorage(refreshed)
            val storAvailStr = refreshed.storageAvailableBytes?.let(HeadroomAnalyzer::formatBytes)
                ?: getLocalizedString(R.string.not_available_on_tv)
            val allocatableBytes = refreshed.allocatableCacheBytes ?: 0L
            val allocatableStr = HeadroomAnalyzer.formatBytes(allocatableBytes)
            val step4State: ActionState
            val step4Provenance: ActionProvenance
            val step4Detail: UiText
            val step4Badge: String
            when {
                refreshed.canLaunchStorageSettings && refreshedStorageBand != PressureBand.HEALTHY -> {
                    step4State = ActionState.WAITING_FOR_USER
                    step4Provenance = ActionProvenance.SYSTEM_MEDIATED
                    step4Detail = if (allocatableBytes > 0L) {
                        UiText.Resource(R.string.step3_detail_manage_allocatable, listOf(allocatableStr))
                    } else {
                        UiText.Resource(R.string.step3_detail_manage_ready, listOf(storAvailStr))
                    }
                    step4Badge = storAvailStr
                }
                refreshed.canLaunchStorageSettings -> {
                    step4State = ActionState.DONE
                    step4Provenance = ActionProvenance.SYSTEM_MEDIATED
                    step4Detail = UiText.Resource(R.string.step3_detail_manage_ready, listOf(storAvailStr))
                    step4Badge = storAvailStr
                }
                else -> {
                    step4State = ActionState.NOT_AVAILABLE
                    step4Provenance = ActionProvenance.UNAVAILABLE
                    step4Detail = UiText.Resource(R.string.not_available_on_tv)
                    step4Badge = "N/A"
                }
            }
            delay(180L)
            updateStep(4, step4State, step4Provenance, step4Detail, metricBadge = step4Badge)
            delay(110L)

            // PROCESS 5: Thermal & Restart advisability evaluation
            updateStep(5, ActionState.RUNNING, ActionProvenance.AUTOMATIC)
            _uiState.update {
                it.copy(
                    progress = it.progress.copy(
                        phaseIndex = 5,
                        progressFraction = 0.84f,
                        statusText = UiText.Resource(R.string.restart_checking_title),
                        currentTarget = "PowerManager",
                    )
                )
            }
            val finalSnapshot = realAdapter.readSnapshot()
            val finalPerms = realAdapter.readPermissionsStatus()
            val finalMemBand = HeadroomAnalyzer.analyzeMemory(finalSnapshot)
            val finalStorageBand = HeadroomAnalyzer.analyzeStorage(finalSnapshot)
            val outcome = HeadroomAnalyzer.recommendOutcome(
                symptom = symptom,
                snapshot = finalSnapshot,
                hasCandidateApps = appsAfterClose.isNotEmpty(),
            )
            val restartAdvised = outcome == RescueOutcomeType.RESTART_RECOMMENDED ||
                outcome == RescueOutcomeType.POWER_CYCLE
            val step5State = if (restartAdvised) ActionState.WAITING_FOR_USER else ActionState.DONE
            val step5Detail = if (restartAdvised) {
                UiText.Resource(outcomeTitleRes(outcome))
            } else {
                UiText.Resource(R.string.restart_not_needed)
            }
            val step5Badge = if (restartAdvised) {
                getLocalizedString(R.string.restart_advised_badge)
            } else "OK"
            delay(160L)
            updateStep(5, step5State, ActionProvenance.SYSTEM_MEDIATED, step5Detail, metricBadge = step5Badge)
            delay(100L)

            // PROCESS 6: System Info & TV Tools check
            updateStep(6, ActionState.RUNNING, ActionProvenance.SYSTEM_MEDIATED)
            _uiState.update {
                it.copy(
                    progress = it.progress.copy(
                        phaseIndex = 6,
                        progressFraction = 0.94f,
                        statusText = UiText.Resource(R.string.updates_checking_title),
                        currentTarget = "Settings / Play Store",
                    )
                )
            }
            val hasTools = finalPerms.canOpenTvSettings || finalPerms.canOpenPlayStore
            val step6State = ActionState.DONE
            val step6Provenance = if (hasTools) ActionProvenance.SYSTEM_MEDIATED else ActionProvenance.AUTOMATIC
            val step6Detail = if (hasTools) {
                UiText.Resource(R.string.updates_ready_detail)
            } else {
                UiText.Resource(R.string.system_info_minimal_detail)
            }
            val step6Badge = if (hasTools) "Ready" else "OK"
            delay(160L)
            updateStep(6, step6State, step6Provenance, step6Detail, metricBadge = step6Badge)

            val delta = RescueDelta(
                baselineSnapshot = baseline,
                currentSnapshot = finalSnapshot,
                visitedHandoff = null,
                verifiedAtMillis = System.currentTimeMillis(),
            )
            val finalAvailStr = finalSnapshot.memoryAvailableBytes?.let(HeadroomAnalyzer::formatBytes)
                ?: getLocalizedString(R.string.not_available_on_tv)

            val result = RescueResult(
                outcomeType = outcome,
                completedActions = listOf(
                    "${getLocalizedString(R.string.orbit_step_apps)}: $actionableRemainingCount",
                    "${getLocalizedString(R.string.orbit_step_ram)}: $finalAvailStr",
                    "${getLocalizedString(R.string.orbit_step_own_files)}: $cleanedFormatted",
                ),
                skippedActions = if (symptom == UserSymptom.UNRESPONSIVE_TV) listOf(getLocalizedString(R.string.orbit_step_apps)) else emptyList(),
                ownCacheBeforeBytes = cacheResult.beforeBytes,
                ownCacheDeletedBytes = cacheResult.deletedBytes,
                ownCacheFailures = cacheResult.failures,
                delta = delta,
                ownCacheFilesScanned = cacheResult.filesScanned,
                ownCacheFilesDeleted = cacheResult.filesDeleted,
                allocatableCacheBytes = finalSnapshot.allocatableCacheBytes,
                discoveredAppsCount = appsAfterClose.size,
                activeAppsCount = actionableRemainingCount,
                processesSignaledCount = 0,
                appsClosedPackages = emptyList(),
                settledAtMillis = System.currentTimeMillis(),
            )

            val needsUserAction = step1State == ActionState.WAITING_FOR_USER ||
                step4State == ActionState.WAITING_FOR_USER ||
                step5State == ActionState.WAITING_FOR_USER

            _uiState.update { state ->
                val preservedSelection = state.selectedApp?.let { prev ->
                    appsAfterClose.find { it.packageName == prev.packageName }
                } ?: appsAfterClose.firstOrNull()

                state.copy(
                    snapshot = finalSnapshot,
                    permissionsStatus = finalPerms,
                    memoryPressure = finalMemBand,
                    storagePressure = finalStorageBand,
                    candidateApps = appsAfterClose,
                    selectedApp = preservedSelection,
                    isRescueRunning = false,
                    result = result,
                    latestDelta = delta,
                    liveAnnouncement = UiText.Resource(
                        if (needsUserAction) R.string.announce_android_confirmation else R.string.announce_rescue_done
                    ),
                    progress = state.progress.copy(
                        phaseIndex = 6,
                        progressFraction = 1f,
                        statusText = UiText.Resource(R.string.progress_complete),
                        currentTarget = null,
                        filesScannedSoFar = cacheResult.filesScanned,
                        bytesCleanedSoFar = cacheResult.deletedBytes,
                        appsScannedSoFar = appsAfterClose.size,
                        activeAppsFoundSoFar = actionableRemainingCount,
                        processesSignaledSoFar = closedPkgs.size,
                        ramFreedSoFarBytes = 0L,
                    ),
                )
            }

            preferencesRepository.recordRescueRun(
                RescueRunRecord(
                    id = UUID.randomUUID().toString(),
                    timestampMillis = System.currentTimeMillis(),
                    symptom = symptom,
                    outcomeType = outcome,
                    cleanedBytes = cacheResult.deletedBytes,
                    memoryDeltaBytes = delta.memoryDeltaBytes,
                    capabilityMode = finalSnapshot.capabilityMode,
                    appsClosedCount = closedPkgs.size,
                )
            )
        }
    }

    fun cancelRescue() {
        rescueJob?.cancel()
        cacheCleanJob?.cancel()
        quickCleanOutcomeDeferred?.cancel()
        quickCleanOutcomeDeferred = null
        ActionEngine.cancelCurrentAction()
        _uiState.update {
            it.copy(
                isRescueRunning = false,
                isRamCleaning = false,
                isCacheCleaning = false,
                ramCleanProgress = null,
                cacheCleanProgress = null,
                quickCleanCurrentApp = null,
                quickCleanRemainingCount = 0,
                quickCleanTotalCount = 0,
            )
        }
    }

    fun setFeedbackNotice(@androidx.annotation.StringRes resId: Int, isError: Boolean = false) {
        _uiState.update {
            it.copy(
                feedbackMessageRes = resId,
                feedbackText = UiText.Resource(resId),
                feedbackIsError = isError,
            )
        }
    }

    /**
     * Single-surface Home clean:
     * 1. Requires the Accessibility helper; if off, stays on Home and highlights the 1-step prompt.
     * 2. Freezes the "before" RAM snapshot synchronously at press time so the comparison never drifts.
     * 3. Force-stops eligible non-protected background apps via App Info through ActionEngine,
     *    showing live app name + remaining count progress and skipping any platform-limited app.
     * 4. Waits briefly for memory to settle, re-measures "after" RAM, and displays frozen before -> after.
     */
    fun runQuickClean() {
        if (_uiState.value.isRescueRunning || _uiState.value.isRamCleaning) return

        val a11yEnabled = isAccessibilityEnabledOverrideForTest
            ?: systemActionBridge.isAccessibilityServiceEnabled()
        if (!a11yEnabled) {
            _uiState.update { state ->
                state.copy(
                    permissionsStatus = state.permissionsStatus.copy(hasAccessibilityService = false),
                    quickCleanA11yPromptActive = true,
                    quickCleanCurrentApp = null,
                    quickCleanRemainingCount = 0,
                    quickCleanTotalCount = 0,
                    feedbackMessageRes = null,
                    feedbackText = null,
                    feedbackIsError = false,
                    liveAnnouncement = UiText.Resource(R.string.home_a11y_short_reason),
                )
            }
            return
        }

        // Freeze the exact "before" snapshot synchronously at the moment Clean now is pressed.
        val pressedBeforeSnapshot = _uiState.value.snapshot?.takeIf {
            it.memoryAvailableBytes != null && (it.memoryTotalBytes ?: 0L) > 0L
        }

        rescueJob?.cancel()
        cacheCleanJob?.cancel()
        rescueJob = viewModelScope.launch {
            val ctx = getApplication<Application>()
            var frozenBefore = pressedBeforeSnapshot
            val stoppedPackages = mutableListOf<String>()
            val alreadyStoppedPackages = mutableListOf<String>()
            val skippedPackages = mutableListOf<String>()
            val skippedDetails = mutableListOf<String>()
            val appDiagnostics = mutableListOf<QuickCleanAppDiagnostic>()
            var excludedDiagnostics: List<QuickCleanAppDiagnostic> = emptyList()
            var total = 0
            try {
                frozenBefore = pressedBeforeSnapshot
                    ?: runCatching { realAdapter.readSnapshot() }.getOrNull()
                    ?: _uiState.value.snapshot
                    ?: emptyDeviceSnapshot()

                _uiState.update {
                    it.copy(
                        snapshot = frozenBefore,
                        baselineSnapshot = frozenBefore,
                        quickCleanBeforeSnapshot = frozenBefore,
                        quickCleanA11yPromptActive = false,
                        quickCleanCurrentApp = null,
                        quickCleanRemainingCount = 0,
                        quickCleanTotalCount = 0,
                        quickCleanCandidateCount = 0,
                        quickCleanStoppedCount = 0,
                        quickCleanAlreadyStoppedCount = 0,
                        quickCleanSkippedCount = 0,
                        quickCleanSkippedDetails = emptyList(),
                        quickCleanAppDiagnostics = emptyList(),
                        quickCleanExcludedDiagnostics = emptyList(),
                        memoryPressure = HeadroomAnalyzer.analyzeMemory(frozenBefore),
                        storagePressure = HeadroomAnalyzer.analyzeStorage(frozenBefore),
                        isRescueRunning = true,
                        isRamCleaning = true,
                        isCacheCleaning = false,
                        ramCleanProgress = 0.05f,
                        cacheCleanProgress = null,
                        result = null,
                        latestDelta = null,
                        feedbackMessageRes = null,
                        feedbackText = null,
                        feedbackIsError = false,
                        liveAnnouncement = UiText.Resource(R.string.home_cleaning),
                    )
                }
                yield()

                val protectedPkgs = _uiState.value.modules.protectedPackages
                val homeLauncherPkg = runCatching { realAdapter.resolveDefaultHomePackage(ctx.packageManager) }.getOrNull()
                val homeLauncherPkgs = runCatching { realAdapter.resolveHomeLauncherPackages(ctx.packageManager) }.getOrDefault(emptySet())
                val resolvedSettingsPkgs = runCatching { realAdapter.resolveSettingsPackages(ctx.packageManager) }.getOrDefault(emptySet())
                val enabledImes = runCatching {
                    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                    imm?.enabledInputMethodList?.mapNotNull { it.packageName }?.toSet().orEmpty()
                }.getOrDefault(emptySet())

                val discoveredApps = runCatching {
                    realAdapter.discoverCandidateApps(userProtectedPackages = protectedPkgs)
                }.getOrElse { emptyList() }
                val eligibleQueue = buildQuickCleanQueue(
                    discoveredApps = discoveredApps,
                    selfPackageName = ctx.packageName,
                    homeLauncherPackage = homeLauncherPkg,
                    enabledImePackages = enabledImes,
                    userProtectedPackages = protectedPkgs,
                    homeLauncherPackages = homeLauncherPkgs,
                    resolvedSettingsPackages = resolvedSettingsPkgs,
                )
                excludedDiagnostics = buildExcludedDiagnostics(
                    discoveredApps = discoveredApps,
                    eligiblePackages = eligibleQueue.map { it.packageName }.toSet(),
                    selfPackageName = ctx.packageName,
                    homeLauncherPackage = homeLauncherPkg,
                    enabledImePackages = enabledImes,
                    userProtectedPackages = protectedPkgs,
                    homeLauncherPackages = homeLauncherPkgs,
                    resolvedSettingsPackages = resolvedSettingsPkgs,
                )

                if (eligibleQueue.isEmpty()) {
                    val (perms, appsAfter, after) = coroutineScope {
                        val permsDef = async { runCatching { realAdapter.readPermissionsStatus() }.getOrNull() }
                        val appsDef = async {
                            runCatching { realAdapter.discoverCandidateApps(userProtectedPackages = protectedPkgs) }.getOrNull()
                        }
                        val snapDef = async { runCatching { realAdapter.readSnapshot() }.getOrNull() }
                        Triple(
                            permsDef.await() ?: _uiState.value.permissionsStatus,
                            appsDef.await() ?: discoveredApps,
                            snapDef.await() ?: frozenBefore,
                        )
                    }
                    _uiState.update { state ->
                        state.copy(
                            snapshot = after,
                            permissionsStatus = perms,
                            memoryPressure = HeadroomAnalyzer.analyzeMemory(after),
                            storagePressure = HeadroomAnalyzer.analyzeStorage(after),
                            candidateApps = appsAfter,
                            selectedApp = state.selectedApp?.let { prev -> appsAfter.find { it.packageName == prev.packageName } } ?: appsAfter.firstOrNull(),
                            isRescueRunning = false,
                            isRamCleaning = false,
                            ramCleanProgress = null,
                            quickCleanCurrentApp = null,
                            quickCleanRemainingCount = 0,
                            quickCleanTotalCount = 0,
                            quickCleanCandidateCount = 0,
                            quickCleanStoppedCount = 0,
                            quickCleanAlreadyStoppedCount = 0,
                            quickCleanSkippedCount = 0,
                            quickCleanAppDiagnostics = emptyList(),
                            quickCleanExcludedDiagnostics = excludedDiagnostics,
                            feedbackMessageRes = R.string.home_no_apps_to_stop,
                            feedbackText = null,
                            feedbackIsError = false,
                            liveAnnouncement = UiText.Resource(R.string.home_no_apps_to_stop),
                        )
                    }
                    return@launch
                }

                total = eligibleQueue.size

                // Warm-up trip: the first launch of Android Settings / App Info in a session loads
                // the Settings process and its screens into RAM. Opening App Info for the first
                // candidate, returning immediately without stopping anything, and waiting for
                // Settings to leave the foreground ensures that overhead is already counted in the
                // "before" baseline, so the before->after delta measures what force-stops freed.
                val firstCandidate = eligibleQueue.first()
                val warmUpExecutor = quickCleanWarmUpExecutorForTest
                val shouldRunRealWarmUp = warmUpExecutor == null && quickCleanForceStopExecutorForTest == null
                if (warmUpExecutor != null || shouldRunRealWarmUp) {
                    runCatching {
                        withTimeoutOrNull(perAppTimeoutMillis.coerceAtLeast(500L)) {
                            if (warmUpExecutor != null) {
                                warmUpExecutor(firstCandidate)
                            } else {
                                ActionEngine.warmUpAppDetailsRoundTrip(ctx, firstCandidate.packageName)
                            }
                        }
                    }
                    waitForSettingsExitAndSettle(ctx)
                    val baselineAfterWarmUp = runCatching { realAdapter.readSnapshot() }.getOrNull()
                    if (baselineAfterWarmUp != null &&
                        baselineAfterWarmUp.memoryAvailableBytes != null &&
                        (baselineAfterWarmUp.memoryTotalBytes ?: 0L) > 0L
                    ) {
                        frozenBefore = baselineAfterWarmUp
                        _uiState.update {
                            it.copy(
                                snapshot = baselineAfterWarmUp,
                                baselineSnapshot = baselineAfterWarmUp,
                                quickCleanBeforeSnapshot = baselineAfterWarmUp,
                                memoryPressure = HeadroomAnalyzer.analyzeMemory(baselineAfterWarmUp),
                                storagePressure = HeadroomAnalyzer.analyzeStorage(baselineAfterWarmUp),
                            )
                        }
                    }
                }

                var serviceDisabledMidRun = false
                val queueDeadlineMs = System.currentTimeMillis() + queueTimeoutMillis.coerceAtLeast(1_000L)

                try {
                    for (index in eligibleQueue.indices) {
                        val queueRemainingMs = queueDeadlineMs - System.currentTimeMillis()
                        if (queueRemainingMs <= 0L) {
                            skippedDetails.add("Queue - queue_timeout")
                            for (unvisitedIdx in index until eligibleQueue.size) {
                                val unvisited = eligibleQueue[unvisitedIdx]
                                skippedPackages.add(unvisited.packageName)
                                appDiagnostics.add(
                                    QuickCleanAppDiagnostic(
                                        packageName = unvisited.packageName,
                                        label = unvisited.label,
                                        status = QuickCleanAppOutcomeStatus.SKIPPED,
                                        reasonCode = "queue_timeout",
                                    )
                                )
                            }
                            break
                        }
                        val app = eligibleQueue[index]
                        if (app.packageName == ctx.packageName) continue
                        val remaining = total - index
                        val stepBudgetMs = minOf(perAppTimeoutMillis.coerceAtLeast(500L), queueRemainingMs)
                        _uiState.update {
                            it.copy(
                                quickCleanCurrentApp = app.label,
                                quickCleanRemainingCount = remaining,
                                quickCleanTotalCount = total,
                                quickCleanStoppedCount = stoppedPackages.size,
                                quickCleanAlreadyStoppedCount = alreadyStoppedPackages.size,
                                quickCleanSkippedCount = skippedPackages.size,
                                ramCleanProgress = (index.toFloat() / total.toFloat()).coerceIn(0.05f, 0.92f),
                            )
                        }

                        val outcome = try {
                            executeQuickCleanForceStopStep(
                                ctx = ctx,
                                app = app,
                                homeLauncherPkg = homeLauncherPkg,
                                homeLauncherPkgs = homeLauncherPkgs,
                                resolvedSettingsPkgs = resolvedSettingsPkgs,
                                enabledImes = enabledImes,
                                protectedPkgs = protectedPkgs,
                                stepTimeoutMillis = stepBudgetMs,
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            ActionExecutionOutcome(
                                packageName = app.packageName,
                                appLabel = app.label,
                                actionType = MaintenanceActionType.FORCE_STOP,
                                result = MaintenanceActionResult.FAILED,
                                reasonCode = "step_error:${t.javaClass.simpleName}",
                            )
                        }

                        if (outcome.reasonCode == "service_not_enabled") {
                            serviceDisabledMidRun = true
                            skippedPackages.add(app.packageName)
                            skippedDetails.add("${app.label} - ${outcome.reasonCode}")
                            appDiagnostics.add(
                                QuickCleanAppDiagnostic(
                                    packageName = app.packageName,
                                    label = app.label,
                                    status = QuickCleanAppOutcomeStatus.SKIPPED,
                                    reasonCode = outcome.reasonCode,
                                )
                            )
                            break
                        }

                        when {
                            outcome.result == MaintenanceActionResult.DONE_CONFIRMED -> {
                                stoppedPackages.add(app.packageName)
                                appDiagnostics.add(
                                    QuickCleanAppDiagnostic(
                                        packageName = app.packageName,
                                        label = app.label,
                                        status = QuickCleanAppOutcomeStatus.STOPPED,
                                        reasonCode = outcome.reasonCode,
                                    )
                                )
                            }
                            outcome.reasonCode == "already_stopped" -> {
                                alreadyStoppedPackages.add(app.packageName)
                                appDiagnostics.add(
                                    QuickCleanAppDiagnostic(
                                        packageName = app.packageName,
                                        label = app.label,
                                        status = QuickCleanAppOutcomeStatus.ALREADY_STOPPED,
                                        reasonCode = outcome.reasonCode,
                                    )
                                )
                            }
                            else -> {
                                skippedPackages.add(app.packageName)
                                skippedDetails.add("${app.label} - ${outcome.reasonCode}")
                                appDiagnostics.add(
                                    QuickCleanAppDiagnostic(
                                        packageName = app.packageName,
                                        label = app.label,
                                        status = QuickCleanAppOutcomeStatus.SKIPPED,
                                        reasonCode = outcome.reasonCode,
                                    )
                                )
                            }
                        }

                        _uiState.update {
                            it.copy(
                                quickCleanCandidateCount = total,
                                quickCleanStoppedCount = stoppedPackages.size,
                                quickCleanAlreadyStoppedCount = alreadyStoppedPackages.size,
                                quickCleanSkippedCount = skippedPackages.size,
                                quickCleanSkippedDetails = skippedDetails.toList(),
                                quickCleanAppDiagnostics = appDiagnostics.toList(),
                                quickCleanExcludedDiagnostics = excludedDiagnostics,
                                quickCleanRemainingCount = (total - index - 1).coerceAtLeast(0),
                                ramCleanProgress = ((index + 1).toFloat() / total.toFloat()).coerceIn(0.08f, 0.94f),
                            )
                        }
                    }
                } finally {
                    quickCleanOutcomeDeferred = null
                }

                if (serviceDisabledMidRun) {
                    _uiState.update {
                        it.copy(
                            permissionsStatus = it.permissionsStatus.copy(hasAccessibilityService = false),
                            isRescueRunning = false,
                            isRamCleaning = false,
                            ramCleanProgress = null,
                            quickCleanCurrentApp = null,
                            quickCleanRemainingCount = 0,
                            quickCleanTotalCount = 0,
                            quickCleanA11yPromptActive = true,
                            feedbackMessageRes = null,
                            feedbackText = null,
                            feedbackIsError = false,
                            liveAnnouncement = UiText.Resource(R.string.home_a11y_short_reason),
                        )
                    }
                    return@launch
                }

                // Ensure Settings is closed, then wait up to 8s for the Settings process to exit
                // (and at least settleDelayMillis when > 0) before reading the "after" RAM sample.
                if (settleDelayMillis > 0L || isSettingsProcessRunningForTest != null) {
                    _uiState.update {
                        it.copy(
                            quickCleanCurrentApp = null,
                            quickCleanRemainingCount = 0,
                            ramCleanProgress = 0.96f,
                        )
                    }
                    waitForSettingsExitAndSettle(ctx)
                }

                val (perms, appsAfter, after) = coroutineScope {
                    val permsDef = async { runCatching { realAdapter.readPermissionsStatus() }.getOrNull() }
                    val appsDef = async {
                        runCatching { realAdapter.discoverCandidateApps(userProtectedPackages = protectedPkgs) }.getOrNull()
                    }
                    val snapDef = async { runCatching { realAdapter.readSnapshot() }.getOrNull() }
                    Triple(
                        permsDef.await() ?: _uiState.value.permissionsStatus,
                        appsDef.await() ?: discoveredApps,
                        snapDef.await() ?: frozenBefore,
                    )
                }

                val safeBefore = frozenBefore ?: after
                val now = System.currentTimeMillis()
                val delta = RescueDelta(
                    baselineSnapshot = safeBefore,
                    currentSnapshot = after,
                    visitedHandoff = null,
                    verifiedAtMillis = now,
                )
                val outcome = HeadroomAnalyzer.recommendOutcome(
                    symptom = _uiState.value.selectedSymptom,
                    snapshot = after,
                    hasCandidateApps = appsAfter.isNotEmpty(),
                )
                val result = RescueResult(
                    outcomeType = outcome,
                    completedActions = stoppedPackages.toList(),
                    skippedActions = skippedPackages.toList(),
                    ownCacheBeforeBytes = 0L,
                    ownCacheDeletedBytes = 0L,
                    ownCacheFailures = 0,
                    delta = delta,
                    allocatableCacheBytes = after.allocatableCacheBytes,
                    discoveredAppsCount = appsAfter.size,
                    activeAppsCount = appsAfter.count { it.isLikelyActive },
                    processesSignaledCount = stoppedPackages.size,
                    appsClosedPackages = stoppedPackages.toList(),
                    settledAtMillis = now,
                )

                _uiState.update { state ->
                    val preservedSelection = state.selectedApp?.let { prev ->
                        appsAfter.find { it.packageName == prev.packageName }
                    } ?: appsAfter.firstOrNull()
                    state.copy(
                        snapshot = after,
                        baselineSnapshot = safeBefore,
                        quickCleanBeforeSnapshot = safeBefore,
                        permissionsStatus = perms,
                        memoryPressure = HeadroomAnalyzer.analyzeMemory(after),
                        storagePressure = HeadroomAnalyzer.analyzeStorage(after),
                        candidateApps = appsAfter,
                        selectedApp = preservedSelection,
                        isRescueRunning = false,
                        isRamCleaning = false,
                        isCacheCleaning = false,
                        ramCleanProgress = null,
                        cacheCleanProgress = null,
                        quickCleanCurrentApp = null,
                        quickCleanRemainingCount = 0,
                        quickCleanTotalCount = total,
                        quickCleanCandidateCount = total,
                        quickCleanStoppedCount = stoppedPackages.size,
                        quickCleanAlreadyStoppedCount = alreadyStoppedPackages.size,
                        quickCleanSkippedCount = skippedPackages.size,
                        quickCleanSkippedDetails = skippedDetails.toList(),
                        quickCleanAppDiagnostics = appDiagnostics.toList(),
                        quickCleanExcludedDiagnostics = excludedDiagnostics,
                        result = result,
                        latestDelta = delta,
                        liveAnnouncement = UiText.Resource(R.string.home_done),
                    )
                }

                runCatching {
                    preferencesRepository.recordRescueRun(
                        RescueRunRecord(
                            id = UUID.randomUUID().toString(),
                            timestampMillis = now,
                            symptom = _uiState.value.selectedSymptom,
                            outcomeType = outcome,
                            cleanedBytes = 0L,
                            memoryDeltaBytes = delta.memoryDeltaBytes,
                            capabilityMode = after.capabilityMode,
                            appsClosedCount = stoppedPackages.size,
                        )
                    )
                }
            } catch (e: CancellationException) {
                quickCleanOutcomeDeferred = null
                throw e
            } catch (t: Throwable) {
                quickCleanOutcomeDeferred = null
                val fallbackSnap = frozenBefore ?: _uiState.value.snapshot ?: emptyDeviceSnapshot()
                val errCode = "clean_error:${t.javaClass.simpleName}"
                val details = (skippedDetails + errCode).distinct()
                val now = System.currentTimeMillis()
                val delta = RescueDelta(
                    baselineSnapshot = fallbackSnap,
                    currentSnapshot = fallbackSnap,
                    visitedHandoff = null,
                    verifiedAtMillis = now,
                )
                val result = RescueResult(
                    outcomeType = HeadroomAnalyzer.recommendOutcome(
                        symptom = _uiState.value.selectedSymptom,
                        snapshot = fallbackSnap,
                        hasCandidateApps = _uiState.value.candidateApps.isNotEmpty(),
                    ),
                    completedActions = stoppedPackages.toList(),
                    skippedActions = skippedPackages.toList(),
                    ownCacheBeforeBytes = 0L,
                    ownCacheDeletedBytes = 0L,
                    ownCacheFailures = 0,
                    delta = delta,
                    allocatableCacheBytes = fallbackSnap.allocatableCacheBytes,
                    discoveredAppsCount = _uiState.value.candidateApps.size,
                    activeAppsCount = _uiState.value.candidateApps.count { it.isLikelyActive },
                    processesSignaledCount = stoppedPackages.size,
                    appsClosedPackages = stoppedPackages.toList(),
                    settledAtMillis = now,
                )
                _uiState.update { state ->
                    state.copy(
                        snapshot = fallbackSnap,
                        quickCleanBeforeSnapshot = fallbackSnap,
                        isRescueRunning = false,
                        isRamCleaning = false,
                        isCacheCleaning = false,
                        ramCleanProgress = null,
                        cacheCleanProgress = null,
                        quickCleanCurrentApp = null,
                        quickCleanRemainingCount = 0,
                        quickCleanTotalCount = total,
                        quickCleanCandidateCount = total,
                        quickCleanStoppedCount = stoppedPackages.size,
                        quickCleanAlreadyStoppedCount = alreadyStoppedPackages.size,
                        quickCleanSkippedCount = skippedPackages.size,
                        quickCleanSkippedDetails = details,
                        quickCleanAppDiagnostics = appDiagnostics.toList(),
                        quickCleanExcludedDiagnostics = excludedDiagnostics,
                        result = result,
                        latestDelta = delta,
                        feedbackMessageRes = null,
                        feedbackText = UiText.Plain(errCode),
                        feedbackIsError = true,
                        liveAnnouncement = UiText.Plain(errCode),
                    )
                }
            }
        }
    }

    private fun emptyDeviceSnapshot(): DeviceSnapshot = DeviceSnapshot(
        capturedAtMillis = System.currentTimeMillis(),
        memoryAvailableBytes = null,
        memoryTotalBytes = null,
        memoryLowThresholdBytes = null,
        isLowMemoryFlag = null,
        isLowRamDevice = false,
        storageAvailableBytes = null,
        storageTotalBytes = null,
        allocatableCacheBytes = null,
        ownCacheBytes = 0L,
        capabilityMode = CapabilityMode.STANDARD_TV,
        canLaunchAllCacheClear = false,
        canLaunchStorageSettings = false,
        thermalStatus = ThermalStatusBand.UNAVAILABLE,
    )

    private suspend fun executeQuickCleanForceStopStep(
        ctx: Application,
        app: AppCandidate,
        homeLauncherPkg: String?,
        homeLauncherPkgs: Set<String> = emptySet(),
        resolvedSettingsPkgs: Set<String> = emptySet(),
        enabledImes: Set<String>,
        protectedPkgs: Set<String>,
        stepTimeoutMillis: Long = perAppTimeoutMillis,
    ): ActionExecutionOutcome {
        quickCleanForceStopExecutorForTest?.let { executor ->
            val testOutcome = try {
                withTimeoutOrNull(stepTimeoutMillis.coerceAtLeast(500L)) {
                    executor(app)
                }
            } catch (e: CancellationException) {
                if (!coroutineContext.isActive) throw e
                null
            } ?: ActionExecutionOutcome(
                packageName = app.packageName,
                appLabel = app.label,
                actionType = MaintenanceActionType.FORCE_STOP,
                result = MaintenanceActionResult.FAILED,
                reasonCode = "app_timeout",
            )
            runCatching {
                coordinator.maintenanceRepo.recordActionLog(
                    packageName = testOutcome.packageName,
                    appLabel = testOutcome.appLabel,
                    actionType = testOutcome.actionType.name,
                    resultStatus = testOutcome.result.name,
                    note = testOutcome.reasonCode,
                    timestampMillis = testOutcome.timestampMillis,
                )
            }
            return testOutcome
        }

        val deferred = CompletableDeferred<ActionExecutionOutcome>()
        quickCleanOutcomeDeferred = deferred
        val started = runCatching {
            ActionEngine.startAction(
                context = ctx,
                packageName = app.packageName,
                appLabel = app.label,
                actionType = MaintenanceActionType.FORCE_STOP,
                defaultLauncherPackage = homeLauncherPkg,
                enabledImePackages = enabledImes,
                userProtectedPackages = protectedPkgs,
                homeLauncherPackages = homeLauncherPkgs,
                resolvedSettingsPackages = resolvedSettingsPkgs,
            )
        }.getOrElse { t ->
            quickCleanOutcomeDeferred = null
            return ActionExecutionOutcome(
                packageName = app.packageName,
                appLabel = app.label,
                actionType = MaintenanceActionType.FORCE_STOP,
                result = MaintenanceActionResult.FAILED,
                reasonCode = "start_error:${t.javaClass.simpleName}",
            )
        }
        if (!started) {
            val syncOutcome = if (deferred.isCompleted && !deferred.isCancelled) {
                runCatching { deferred.await() }.getOrNull()
            } else {
                null
            } ?: ActionEngine.latestOutcome.value?.takeIf { it.packageName == app.packageName }
                ?: ActionExecutionOutcome(
                    packageName = app.packageName,
                    appLabel = app.label,
                    actionType = MaintenanceActionType.FORCE_STOP,
                    result = MaintenanceActionResult.NOT_SUPPORTED,
                    reasonCode = "app_details_unavailable",
                )
            quickCleanOutcomeDeferred = null
            return syncOutcome
        }
        val outcome = try {
            withTimeoutOrNull(stepTimeoutMillis.coerceAtLeast(500L)) {
                deferred.await()
            }
        } catch (e: CancellationException) {
            if (!coroutineContext.isActive) throw e
            null
        } ?: run {
            ActionEngine.cancelCurrentAction()
            ActionExecutionOutcome(
                packageName = app.packageName,
                appLabel = app.label,
                actionType = MaintenanceActionType.FORCE_STOP,
                result = MaintenanceActionResult.FAILED,
                reasonCode = "app_timeout",
            )
        }
        quickCleanOutcomeDeferred = null
        return outcome
    }

    fun closeBackgroundAppsStandalone(onComplete: (() -> Unit)? = null) {
        rescueJob?.cancel()
        rescueJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    latestDelta = null,
                    steps = idleOrbitalStepTemplates(initialRunningFirst = true),
                    isRescueRunning = true,
                    isRamCleaning = true,
                    ramCleanProgress = 0.12f,
                    result = null,
                    feedbackMessageRes = null,
                    closeAppsQueue = CloseAppsQueueState(),
                    liveAnnouncement = UiText.Resource(R.string.close_apps_active_title),
                    progress = RescueProgressState(
                        phaseIndex = 1,
                        totalPhases = 2,
                        progressFraction = 0.15f,
                        statusText = UiText.Resource(R.string.progress_scanning_apps),
                        currentTarget = "ActivityManager",
                    ),
                )
            }
            yield()

            val baseline = realAdapter.readSnapshot()
            val protectedPkgs = _uiState.value.modules.protectedPackages
            val discovered = realAdapter.discoverCandidateApps(userProtectedPackages = protectedPkgs)
            val appsAfter = discovered
            val activeAfter = appsAfter.filter { it.isLikelyActive }
            val unstoppedAfter = appsAfter.filter { it.isNotForceStopped }
            val actionableCountAfter = if (activeAfter.isNotEmpty()) activeAfter.size else unstoppedAfter.size
            val refreshed = realAdapter.readSnapshot()
            val perms = realAdapter.readPermissionsStatus()
            val delta = RescueDelta(baseline, refreshed, null, System.currentTimeMillis())

            val step1State = if (actionableCountAfter > 0) ActionState.WAITING_FOR_USER else ActionState.DONE
            val step1Provenance = if (actionableCountAfter == 0) ActionProvenance.AUTOMATIC else ActionProvenance.USER_CONFIRMED
            val step1Detail = if (actionableCountAfter > 0) {
                UiText.Resource(R.string.android_confirmation_detail)
            } else {
                UiText.Resource(R.string.step4_detail_no_apps)
            }
            val memStr = refreshed.memoryAvailableBytes?.let(HeadroomAnalyzer::formatBytes)
                ?: getLocalizedString(R.string.not_available_on_tv)
            val outcome = if (actionableCountAfter > 0) {
                RescueOutcomeType.FROZEN_APP
            } else {
                HeadroomAnalyzer.recommendOutcome(
                    symptom = _uiState.value.selectedSymptom,
                    snapshot = refreshed,
                    hasCandidateApps = appsAfter.isNotEmpty(),
                )
            }
            val zeroBytesStr = HeadroomAnalyzer.formatBytes(0L)
            val summaryResult = RescueResult(
                outcomeType = outcome,
                completedActions = listOf(
                    "${getLocalizedString(R.string.orbit_step_apps)}: $actionableCountAfter",
                    "${getLocalizedString(R.string.orbit_step_ram)}: $memStr",
                ),
                skippedActions = emptyList(),
                ownCacheBeforeBytes = refreshed.ownCacheBytes,
                ownCacheDeletedBytes = 0L,
                ownCacheFailures = 0,
                delta = delta,
                ownCacheFilesScanned = 0,
                ownCacheFilesDeleted = 0,
                allocatableCacheBytes = refreshed.allocatableCacheBytes,
                discoveredAppsCount = appsAfter.size,
                activeAppsCount = actionableCountAfter,
                processesSignaledCount = 0,
                appsClosedPackages = emptyList(),
                settledAtMillis = System.currentTimeMillis(),
            )
            val closedPkgs = emptyList<String>()

            _uiState.update { state ->
                val preservedSelection = state.selectedApp?.let { prev ->
                    appsAfter.find { it.packageName == prev.packageName }
                } ?: appsAfter.firstOrNull()
                state.copy(
                    snapshot = refreshed,
                    permissionsStatus = perms,
                    memoryPressure = HeadroomAnalyzer.analyzeMemory(refreshed),
                    storagePressure = HeadroomAnalyzer.analyzeStorage(refreshed),
                    candidateApps = appsAfter,
                    selectedApp = preservedSelection,
                    baselineSnapshot = state.baselineSnapshot ?: baseline,
                    latestDelta = delta,
                    isRescueRunning = false,
                    isRamCleaning = false,
                    ramCleanProgress = null,
                    result = summaryResult,
                    liveAnnouncement = UiText.Resource(R.string.announce_close_apps_complete),
                    progress = state.progress.copy(
                        phaseIndex = 2,
                        totalPhases = 2,
                        progressFraction = 1f,
                        statusText = UiText.Resource(R.string.progress_complete),
                        currentTarget = memStr,
                        appsScannedSoFar = appsAfter.size,
                        processesSignaledSoFar = closedPkgs.size,
                        activeAppsFoundSoFar = activeAfter.size,
                        ramFreedSoFarBytes = 0L,
                    ),
                )
            }
            updateStep(1, step1State, step1Provenance, step1Detail, metricBadge = "${closedPkgs.size}")
            updateStep(
                2,
                if (refreshed.memoryAvailableBytes == null) ActionState.NOT_AVAILABLE else ActionState.DONE,
                ActionProvenance.AUTOMATIC,
                UiText.Resource(R.string.ram_reclaimed_detail, listOf(memStr)),
                metricBadge = memStr,
            )
            updateStep(3, ActionState.SKIPPED, ActionProvenance.AUTOMATIC, metricBadge = zeroBytesStr)
            updateStep(4, ActionState.SKIPPED, ActionProvenance.SYSTEM_MEDIATED)
            updateStep(5, ActionState.SKIPPED, ActionProvenance.SYSTEM_MEDIATED)
            updateStep(6, ActionState.SKIPPED, ActionProvenance.SYSTEM_MEDIATED)

            onComplete?.invoke()

            preferencesRepository.recordRescueRun(
                RescueRunRecord(
                    id = UUID.randomUUID().toString(),
                    timestampMillis = System.currentTimeMillis(),
                    symptom = _uiState.value.selectedSymptom,
                    outcomeType = outcome,
                    cleanedBytes = 0L,
                    memoryDeltaBytes = delta.memoryDeltaBytes,
                    capabilityMode = refreshed.capabilityMode,
                    appsClosedCount = closedPkgs.size,
                )
            )
        }
    }

    fun startCloseAppsQueue() {
        viewModelScope.launch {
            val currentApps = _uiState.value.candidateApps.ifEmpty { realAdapter.discoverCandidateApps() }
            val queueCandidates = currentApps
                .filter { it.isLikelyActive }
                .ifEmpty { currentApps.filter { it.isNotForceStopped } }
                .ifEmpty { currentApps.filter { !it.isSystemApp } }
                .ifEmpty { currentApps }
            val baseSnapshot = _uiState.value.snapshot ?: realAdapter.readSnapshot()
            _uiState.update { state ->
                state.copy(
                    candidateApps = currentApps,
                    baselineSnapshot = state.baselineSnapshot ?: baseSnapshot,
                    closeAppsQueue = CloseAppsQueueState(queue = queueCandidates, currentIndex = 0, isActive = true),
                    selectedApp = queueCandidates.firstOrNull() ?: state.selectedApp,
                    feedbackMessageRes = null,
                )
            }
        }
    }

    fun launchCurrentQueueApp(activity: Activity?) {
        val targetApp = _uiState.value.closeAppsQueue.currentApp ?: return
        viewModelScope.launch {
            lastQueueAppPreSnapshot = realAdapter.readSnapshot()
            if (_uiState.value.baselineSnapshot == null) {
                _uiState.update { it.copy(baselineSnapshot = lastQueueAppPreSnapshot) }
            }
            when (val res = systemActionBridge.openAppDetailsWithResult(activity, targetApp.packageName)) {
                IntentLaunchResult.LAUNCHED -> {
                    _uiState.update {
                        it.copy(
                            selectedApp = targetApp,
                            pendingHandoff = HandoffType.CLOSE_QUEUE_APP,
                            feedbackMessageRes = R.string.intent_opening_settings,
                            feedbackText = UiText.Resource(R.string.intent_opening_settings),
                            feedbackIsError = false,
                            liveAnnouncement = UiText.Resource(R.string.announce_android_confirmation),
                        )
                    }
                }
                else -> setIntentFailureFeedback(res)
            }
        }
    }

    fun skipCurrentQueueApp() {
        _uiState.update { state ->
            val q = state.closeAppsQueue
            val app = q.currentApp ?: return@update state
            val nextIdx = q.currentIndex + 1
            state.copy(
                closeAppsQueue = q.copy(currentIndex = nextIdx, skippedPackages = q.skippedPackages + app.packageName),
                selectedApp = q.queue.getOrNull(nextIdx) ?: state.selectedApp,
            )
        }
    }

    fun finishCloseAppsQueue() {
        _uiState.update { it.copy(closeAppsQueue = CloseAppsQueueState()) }
    }

    fun cleanOwnCacheStandalone(onComplete: (() -> Unit)? = null) {
        cacheCleanJob?.cancel()
        cacheCleanJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isCacheCleaning = true,
                    cacheCleanProgress = 0.16f,
                    feedbackMessageRes = null,
                    feedbackText = null,
                    feedbackIsError = false,
                    liveAnnouncement = UiText.Resource(R.string.own_files_active_title),
                )
            }
            if (_uiState.value.steps.isNotEmpty() && !_uiState.value.isRescueRunning) {
                updateStep(3, ActionState.RUNNING, ActionProvenance.AUTOMATIC)
            }
            yield()

            val res = ownCacheCleaner.clear { cp ->
                _uiState.update { state ->
                    state.copy(
                        cacheCleanProgress = (0.24f + (cp.filesScanned.coerceAtMost(20) / 20f) * 0.46f).coerceIn(0.24f, 0.70f),
                        progress = state.progress.copy(
                            phaseIndex = 3,
                            progressFraction = 0.5f,
                            statusText = UiText.Resource(
                                R.string.progress_clearing_cache_item,
                                listOf(cp.filesScanned, HeadroomAnalyzer.formatBytes(cp.bytesDeleted)),
                            ),
                            currentTarget = cp.currentPath,
                            filesScannedSoFar = cp.filesScanned,
                            bytesCleanedSoFar = cp.bytesDeleted,
                        )
                    )
                }
            }
            if (onComplete != null || !_uiState.value.isRescueRunning) {
                _uiState.update { it.copy(cacheCleanProgress = 0.80f) }
                delay(140L)
            }
            _uiState.update { it.copy(cacheCleanProgress = 0.94f) }
            val (snapshot, perms, apps) = coroutineScope {
                val snapDef = async { realAdapter.readSnapshot() }
                val permsDef = async { realAdapter.readPermissionsStatus() }
                val appsDef = async { realAdapter.discoverCandidateApps() }
                Triple(snapDef.await(), permsDef.await(), appsDef.await())
            }
            val formatted = HeadroomAnalyzer.formatBytes(res.deletedBytes)
            val hasError = res.failures > 0 && res.deletedBytes == 0L
            val summaryText = when {
                hasError -> null
                res.deletedBytes > 0L -> UiText.Resource(
                    R.string.own_files_feedback_cleaned,
                    listOf(formatted, res.filesDeleted),
                )
                else -> UiText.Resource(
                    R.string.own_files_feedback_already_clean,
                    listOf(res.filesScanned),
                )
            }
            _uiState.update { state ->
                val preservedSelection = state.selectedApp?.let { prev ->
                    apps.find { it.packageName == prev.packageName }
                } ?: apps.firstOrNull()
                state.copy(
                    snapshot = snapshot,
                    permissionsStatus = perms,
                    memoryPressure = HeadroomAnalyzer.analyzeMemory(snapshot),
                    storagePressure = HeadroomAnalyzer.analyzeStorage(snapshot),
                    candidateApps = apps,
                    selectedApp = preservedSelection,
                    isCacheCleaning = false,
                    cacheCleanProgress = null,
                    result = state.result?.copy(
                        ownCacheBeforeBytes = res.beforeBytes,
                        ownCacheDeletedBytes = res.deletedBytes,
                        ownCacheFailures = res.failures,
                        ownCacheFilesScanned = res.filesScanned,
                        ownCacheFilesDeleted = res.filesDeleted,
                    ),
                    liveAnnouncement = UiText.Resource(R.string.announce_own_files_complete),
                    progress = state.progress.copy(
                        progressFraction = 1f,
                        statusText = if (res.deletedBytes > 0L) {
                            UiText.Resource(R.string.own_files_done_summary, listOf(formatted))
                        } else {
                            UiText.Resource(R.string.step2_detail_already_clean, listOf(res.filesScanned))
                        },
                        currentTarget = null,
                        filesScannedSoFar = res.filesScanned,
                        bytesCleanedSoFar = res.deletedBytes,
                    ),
                    feedbackMessageRes = if (hasError) R.string.status_failed_safe else null,
                    feedbackText = summaryText,
                    feedbackIsError = hasError,
                )
            }
            if (_uiState.value.steps.isNotEmpty()) {
                val detail = if (res.deletedBytes > 0L) {
                    UiText.Resource(R.string.own_files_done_summary, listOf(formatted))
                } else {
                    UiText.Resource(R.string.step2_detail_already_clean, listOf(res.filesScanned))
                }
                updateStep(
                    3,
                    if (hasError) ActionState.FAILED_SAFE else ActionState.DONE,
                    ActionProvenance.AUTOMATIC,
                    detail,
                    metricBadge = formatted,
                )
            }
            onComplete?.invoke()
        }
    }

    fun prepareActiveAppsView(preferActiveFilter: Boolean = true) {
        viewModelScope.launch {
            val protectedPkgs = _uiState.value.modules.protectedPackages
            val (perms, currentApps) = coroutineScope {
                val permsDef = async { realAdapter.readPermissionsStatus() }
                val appsDef = async { realAdapter.discoverCandidateApps(userProtectedPackages = protectedPkgs) }
                permsDef.await() to appsDef.await()
            }
            val targetFilter = if (preferActiveFilter) AppFilter.ACTIVE else AppFilter.ALL
            val visibleApps = filterCandidateApps(currentApps, targetFilter, perms.hasUsageStatsAccess)
            _uiState.update { state ->
                val preserved = state.selectedApp?.takeIf { sel ->
                    visibleApps.any { it.packageName == sel.packageName }
                } ?: visibleApps.firstOrNull()
                state.copy(
                    permissionsStatus = perms,
                    candidateApps = currentApps,
                    appFilter = targetFilter,
                    closeAppsQueue = CloseAppsQueueState(),
                    selectedApp = preserved,
                    feedbackMessageRes = null,
                )
            }
        }
    }

    fun setAppFilter(filter: AppFilter) {
        _uiState.update { state ->
            val matching = filterCandidateApps(state.candidateApps, filter, state.permissionsStatus.hasUsageStatsAccess)
            val nextSelected = state.selectedApp?.takeIf { sel ->
                matching.any { it.packageName == sel.packageName }
            } ?: matching.firstOrNull()
            state.copy(
                appFilter = filter,
                selectedApp = nextSelected,
                closeAppsQueue = CloseAppsQueueState(),
            )
        }
        if (filter == AppFilter.ACTIVE) {
            viewModelScope.launch {
                val protectedPkgs = _uiState.value.modules.protectedPackages
                val (perms, liveApps) = coroutineScope {
                    val permsDef = async { realAdapter.readPermissionsStatus() }
                    val appsDef = async { realAdapter.discoverCandidateApps(userProtectedPackages = protectedPkgs) }
                    permsDef.await() to appsDef.await()
                }
                _uiState.update { state ->
                    val matching = filterCandidateApps(liveApps, state.appFilter, perms.hasUsageStatsAccess)
                    val nextSelected = state.selectedApp?.takeIf { sel ->
                        matching.any { it.packageName == sel.packageName }
                    } ?: matching.firstOrNull()
                    state.copy(
                        permissionsStatus = perms,
                        candidateApps = liveApps,
                        selectedApp = nextSelected,
                    )
                }
            }
        }
    }

    fun selectApp(app: AppCandidate) {
        _uiState.update {
            it.copy(
                selectedApp = app,
                closeAppsQueue = CloseAppsQueueState(),
            )
        }
    }

    fun onSystemIntentLaunchFailed(fallbackMessageRes: Int = R.string.storage_unavailable_fallback) {
        _uiState.update {
            it.copy(
                pendingHandoff = null,
                feedbackMessageRes = fallbackMessageRes,
            )
        }
    }

    private fun filterCandidateApps(
        apps: List<AppCandidate>,
        filter: AppFilter,
        hasUsageStatsAccess: Boolean,
    ): List<AppCandidate> = when (filter) {
        AppFilter.ALL -> apps
        AppFilter.ACTIVE -> {
            val liveActive = apps.filter { it.isLikelyActive }
            if (liveActive.isNotEmpty() || hasUsageStatsAccess) {
                liveActive
            } else {
                apps.filter { it.isNotForceStopped }
            }
        }
        AppFilter.STREAMING -> apps.filter { it.category == AppCategory.STREAMING }
        AppFilter.GAMES -> apps.filter { it.category == AppCategory.GAME }
        AppFilter.RECENTLY_UPDATED -> apps.sortedByDescending { it.lastUpdateTimeMillis }
    }

    private fun intentLaunchFailureRes(result: IntentLaunchResult): Int = when (result) {
        IntentLaunchResult.NO_HANDLER -> R.string.intent_no_handler
        IntentLaunchResult.BLOCKED -> R.string.intent_blocked
        IntentLaunchResult.FAILED -> R.string.intent_failed
        IntentLaunchResult.LAUNCHED -> R.string.intent_opening_settings
    }

    private fun setIntentLaunchedFeedback() {
        _uiState.update {
            it.copy(
                feedbackMessageRes = R.string.intent_opening_settings,
                feedbackText = UiText.Resource(R.string.intent_opening_settings),
                feedbackIsError = false,
            )
        }
    }

    private fun setIntentFailureFeedback(result: IntentLaunchResult) {
        val res = intentLaunchFailureRes(result)
        _uiState.update {
            it.copy(
                feedbackMessageRes = res,
                feedbackText = UiText.Resource(res),
                feedbackIsError = true,
            )
        }
    }

    private fun actionReasonMessageRes(reasonCode: String): Int? = when (reasonCode) {
        "service_not_enabled" -> R.string.action_reason_service_not_enabled
        "settings_not_foreground" -> R.string.action_reason_settings_not_foreground
        "app_details_unavailable" -> R.string.action_reason_app_details_unavailable
        "force_stop_not_found" -> R.string.action_reason_force_stop_not_found
        "force_stop_disabled" -> R.string.action_reason_force_stop_disabled
        "already_stopped" -> R.string.action_reason_already_stopped
        "confirm_dialog_not_found" -> R.string.action_reason_confirm_dialog_not_found
        "confirm_button_not_found" -> R.string.action_reason_confirm_button_not_found
        "confirm_click_rejected" -> R.string.action_reason_confirm_click_rejected
        "confirm_click_failed" -> R.string.action_reason_confirm_click_failed
        "stop_not_confirmed" -> R.string.action_reason_stop_not_confirmed
        "app_timeout" -> R.string.action_reason_app_timeout
        "queue_timeout" -> R.string.action_reason_queue_timeout
        "verification_unconfirmed" -> R.string.action_reason_verification_unconfirmed
        "protected_app" -> R.string.action_reason_protected_app
        "clear_cache_not_found" -> R.string.action_reason_clear_cache_not_found
        "clear_cache_disabled" -> R.string.action_reason_clear_cache_disabled
        else -> null
    }

    private suspend fun waitForSettingsExitAndSettle(ctx: Application) {
        if (settleDelayMillis <= 0L && isSettingsProcessRunningForTest == null) return
        runCatching { ActionEngine.ensureReturnedFromSettings(ctx.packageName) }
        val settleStartMs = System.currentTimeMillis()
        val maxWaitMs = maxOf(settleTimeoutMillis, settleDelayMillis)
        val deadlineMs = settleStartMs + maxWaitMs
        val checkSettingsRunning: () -> Boolean = isSettingsProcessRunningForTest
            ?: { realAdapter.isSettingsProcessRunning() }
        val pollStepMs = settlePollIntervalMillis.coerceAtLeast(20L)

        while (System.currentTimeMillis() < deadlineMs) {
            val elapsed = System.currentTimeMillis() - settleStartMs
            val settingsRunning = runCatching { checkSettingsRunning() }.getOrDefault(false)
            if (!settingsRunning && elapsed >= settleDelayMillis) {
                break
            }
            val remainingMs = (deadlineMs - System.currentTimeMillis()).coerceAtLeast(0L)
            if (remainingMs <= 0L) break
            delay(minOf(pollStepMs, remainingMs))
        }
    }

    internal fun buildExcludedDiagnostics(
        discoveredApps: List<AppCandidate>,
        eligiblePackages: Set<String>,
        selfPackageName: String,
        homeLauncherPackage: String?,
        enabledImePackages: Set<String>,
        userProtectedPackages: Set<String>,
        homeLauncherPackages: Set<String> = emptySet(),
        resolvedSettingsPackages: Set<String> = emptySet(),
    ): List<QuickCleanAppDiagnostic> {
        val pm = getApplication<Application>().packageManager
        val result = linkedMapOf<String, QuickCleanAppDiagnostic>()
        for (app in discoveredApps) {
            if (app.packageName in eligiblePackages) continue
            val protection = ProtectedAppsPolicy.evaluate(
                packageName = app.packageName,
                selfPackageName = selfPackageName,
                defaultLauncherPackage = homeLauncherPackage,
                enabledImePackages = enabledImePackages,
                userProtectedPackages = userProtectedPackages,
                homeLauncherPackages = homeLauncherPackages,
                resolvedSettingsPackages = resolvedSettingsPackages,
            )
            val reason = when {
                app.packageName == selfPackageName -> "self_app"
                protection.isProtected -> protection.reasonCode ?: "protected_app"
                app.isProtected -> app.protectedReasonCode ?: "protected_app"
                app.activityStatus == AppActivityStatus.FORCE_STOPPED -> "flag_stopped"
                else -> "no_launcher_or_process"
            }
            result[app.packageName] = QuickCleanAppDiagnostic(
                packageName = app.packageName,
                label = app.label,
                status = QuickCleanAppOutcomeStatus.EXCLUDED,
                reasonCode = reason,
            )
        }
        // Guarantee TV Rescue itself and resolved home launcher(s) are visible in Details even
        // though discoverCandidateApps omits them from the user-facing app list.
        if (selfPackageName !in eligiblePackages && selfPackageName !in result) {
            val selfLabel = runCatching { getLocalizedString(R.string.app_name) }.getOrDefault("TV Rescue")
            result[selfPackageName] = QuickCleanAppDiagnostic(
                packageName = selfPackageName,
                label = selfLabel,
                status = QuickCleanAppOutcomeStatus.EXCLUDED,
                reasonCode = "self_app",
            )
        }
        val allLaunchers = buildSet {
            if (!homeLauncherPackage.isNullOrBlank()) add(homeLauncherPackage)
            addAll(homeLauncherPackages)
        }
        for (launcherPkg in allLaunchers) {
            if (launcherPkg in eligiblePackages || launcherPkg in result || launcherPkg == selfPackageName) continue
            val launcherLabel = runCatching {
                val appInfo = pm.getApplicationInfo(launcherPkg, 0)
                pm.getApplicationLabel(appInfo).toString().ifBlank { launcherPkg }
            }.getOrDefault(launcherPkg)
            result[launcherPkg] = QuickCleanAppDiagnostic(
                packageName = launcherPkg,
                label = launcherLabel,
                status = QuickCleanAppOutcomeStatus.EXCLUDED,
                reasonCode = "protected_launcher",
            )
        }
        return result.values.toList()
    }

    internal fun buildQuickCleanQueue(
        discoveredApps: List<AppCandidate>,
        selfPackageName: String,
        homeLauncherPackage: String?,
        enabledImePackages: Set<String>,
        userProtectedPackages: Set<String>,
        homeLauncherPackages: Set<String> = emptySet(),
        resolvedSettingsPackages: Set<String> = emptySet(),
    ): List<AppCandidate> {
        return discoveredApps
            .filter { app ->
                if (app.packageName == selfPackageName) return@filter false
                val isProtected = app.isProtected || ProtectedAppsPolicy.evaluate(
                    packageName = app.packageName,
                    selfPackageName = selfPackageName,
                    defaultLauncherPackage = homeLauncherPackage,
                    enabledImePackages = enabledImePackages,
                    userProtectedPackages = userProtectedPackages,
                    homeLauncherPackages = homeLauncherPackages,
                    resolvedSettingsPackages = resolvedSettingsPackages,
                ).isProtected
                if (isProtected) return@filter false
                if (app.activityStatus == AppActivityStatus.FORCE_STOPPED) return@filter false
                // Include every non-protected app that has a LEANBACK_LAUNCHER/LAUNCHER activity
                // (regardless of FLAG_SYSTEM — preinstalled streaming apps like YouTube, Netflix,
                // Prime Video, Disney+, Spotify live in /system), or currently has a live running
                // process / active usage signal.
                app.hasLauncherEntry ||
                    app.activityStatus == AppActivityStatus.LIVE_PROCESS ||
                    app.isLikelyActive
            }
            .sortedWith(
                compareByDescending<AppCandidate> { it.activityStatus == AppActivityStatus.LIVE_PROCESS }
                    .thenByDescending { it.isLikelyActive }
                    .thenByDescending { it.hasLauncherEntry }
                    .thenByDescending { it.pssBytes ?: 0L }
                    .thenBy { it.label.lowercase() }
            )
    }

    fun launchAppDetails(activity: Activity?, packageName: String) {
        val currentSnapshot = _uiState.value.snapshot
        if (currentSnapshot != null && _uiState.value.baselineSnapshot == null) {
            _uiState.update { it.copy(baselineSnapshot = currentSnapshot) }
        }
        when (val res = systemActionBridge.openAppDetailsWithResult(activity, packageName)) {
            IntentLaunchResult.LAUNCHED -> {
                _uiState.update {
                    it.copy(
                        pendingHandoff = HandoffType.APP_CONTROLS,
                        feedbackMessageRes = R.string.intent_opening_settings,
                        feedbackText = UiText.Resource(R.string.intent_opening_settings),
                        feedbackIsError = false,
                        liveAnnouncement = UiText.Resource(R.string.announce_android_confirmation),
                    )
                }
            }
            else -> setIntentFailureFeedback(res)
        }
    }

    fun launchAllAppsSettings(activity: Activity?) {
        when (val res = systemActionBridge.openAllAppsSettingsWithResult(activity)) {
            IntentLaunchResult.LAUNCHED -> {
                markPendingHandoff(HandoffType.ALL_APPS_SETTINGS)
                setIntentLaunchedFeedback()
            }
            else -> setIntentFailureFeedback(res)
        }
    }

    fun launchUsageAccessSettings(activity: Activity?): UsageAccessLaunchOutcome {
        val outcome = systemActionBridge.openUsageAccessSettingsWithFallback(activity)
        when (outcome) {
            UsageAccessLaunchOutcome.OPENED_USAGE_ACCESS -> {
                markPendingHandoff(HandoffType.USAGE_ACCESS)
                setIntentLaunchedFeedback()
            }
            UsageAccessLaunchOutcome.FELL_BACK_TO_APP_SETTINGS -> {
                markPendingHandoff(HandoffType.USAGE_ACCESS)
                _uiState.update {
                    it.copy(
                        feedbackMessageRes = R.string.usage_access_fallback_snackbar,
                        feedbackText = UiText.Resource(R.string.usage_access_fallback_snackbar),
                        feedbackIsError = false,
                    )
                }
            }
            UsageAccessLaunchOutcome.UNAVAILABLE -> {
                _uiState.update {
                    it.copy(
                        feedbackMessageRes = R.string.intent_no_handler,
                        feedbackText = UiText.Resource(R.string.intent_no_handler),
                        feedbackIsError = true,
                    )
                }
            }
        }
        return outcome
    }

    fun buildClearCacheIntentOrLaunchStorageSettings(activity: Activity?, launchForResult: (Intent) -> Unit) {
        launchStorageSettings(launchForResult)
    }

    fun launchStorageSettings(launchForResult: (Intent) -> Unit) {
        val storageIntent = systemActionBridge.buildStorageSettingsIntent()
        if (storageIntent != null) {
            markPendingHandoff(HandoffType.STORAGE_SETTINGS)
            try {
                launchForResult(storageIntent)
                setIntentLaunchedFeedback()
            } catch (_: ActivityNotFoundException) {
                setIntentFailureFeedback(IntentLaunchResult.NO_HANDLER)
            } catch (_: SecurityException) {
                setIntentFailureFeedback(IntentLaunchResult.BLOCKED)
            } catch (_: Throwable) {
                setIntentFailureFeedback(IntentLaunchResult.FAILED)
            }
        } else {
            when (val res = systemActionBridge.openStorageSettingsWithResult(null)) {
                IntentLaunchResult.LAUNCHED -> {
                    markPendingHandoff(HandoffType.STORAGE_SETTINGS)
                    setIntentLaunchedFeedback()
                }
                else -> setIntentFailureFeedback(res)
            }
        }
    }

    fun openRestartConfirmDialog() {
        _uiState.update { it.copy(showRestartConfirmDialog = true, feedbackMessageRes = null, feedbackText = null) }
    }

    fun dismissRestartConfirmDialog() {
        _uiState.update { it.copy(showRestartConfirmDialog = false) }
    }

    fun confirmAndExecuteRestart(activity: Activity?) {
        _uiState.update {
            it.copy(
                showRestartConfirmDialog = false,
                feedbackMessageRes = R.string.restart_manual_hint,
                feedbackText = UiText.Resource(R.string.restart_manual_hint),
                feedbackIsError = false,
            )
        }
    }

    fun launchDeviceSettings(activity: Activity?) {
        when (val res = systemActionBridge.openDeviceSettingsForRestartOrUpdateWithResult(activity)) {
            IntentLaunchResult.LAUNCHED -> {
                markPendingHandoff(HandoffType.DEVICE_SETTINGS)
                setIntentLaunchedFeedback()
            }
            else -> setIntentFailureFeedback(res)
        }
    }

    fun launchPlayStoreUpdates(activity: Activity?) {
        when (val res = systemActionBridge.openPlayStoreUpdatesWithResult(activity)) {
            IntentLaunchResult.LAUNCHED -> {
                markPendingHandoff(HandoffType.PLAY_UPDATES)
                setIntentLaunchedFeedback()
            }
            else -> setIntentFailureFeedback(res)
        }
    }

    // ---- MVP + v1.1 Module Operations ----

    fun toggleAppProtected(app: AppCandidate) {
        if (app.isImmutableCore) return
        viewModelScope.launch {
            coordinator.setAppProtected(app.packageName, app.label, !app.isProtected)
            _uiState.update {
                it.copy(
                    feedbackMessageRes = R.string.feedback_action_applied,
                    feedbackText = null,
                    feedbackIsError = false,
                )
            }
        }
    }

    fun acceptAccessibilityDisclosure() {
        viewModelScope.launch {
            preferencesRepository.setAccessibilityDisclosureAccepted(true)
            _uiState.update { it.copy(accessibilityDisclosureAccepted = true) }
        }
    }

    fun setAppAllowed(packageName: String, allowed: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setAppAllowed(packageName, allowed)
        }
    }

    fun openAccessibilitySettings(activity: Activity?) {
        val result = runCatching {
            systemActionBridge.openAccessibilitySettingsDetailed(activity)
        }.getOrElse { t ->
            com.example.data.system.AccessibilitySettingsLaunchResult(
                outcome = AccessibilitySettingsLaunchOutcome.FAILED,
                detail = listOfNotNull(t.javaClass.simpleName, t.message?.takeIf { it.isNotBlank() }).joinToString(": "),
            )
        }
        when (result.outcome) {
            AccessibilitySettingsLaunchOutcome.OPENED_ACCESSIBILITY -> {
                setIntentLaunchedFeedback()
            }
            AccessibilitySettingsLaunchOutcome.OPENED_ACCESSIBILITY_NO_SERVICE_LIST -> {
                _uiState.update {
                    it.copy(
                        feedbackMessageRes = R.string.intent_accessibility_no_list,
                        feedbackText = UiText.Resource(R.string.intent_accessibility_no_list),
                        feedbackIsError = true,
                    )
                }
            }
            AccessibilitySettingsLaunchOutcome.OPENED_SETTINGS_FALLBACK -> {
                val reason = result.detail?.takeIf { it.isNotBlank() } ?: IntentLaunchResult.NO_HANDLER.name
                _uiState.update {
                    it.copy(
                        feedbackMessageRes = R.string.intent_accessibility_fallback_settings,
                        feedbackText = UiText.Resource(R.string.intent_accessibility_fallback_settings, listOf(reason)),
                        feedbackIsError = true,
                    )
                }
            }
            AccessibilitySettingsLaunchOutcome.NO_HANDLER,
            AccessibilitySettingsLaunchOutcome.BLOCKED,
            AccessibilitySettingsLaunchOutcome.FAILED,
            -> {
                val baseRes = when (result.outcome) {
                    AccessibilitySettingsLaunchOutcome.NO_HANDLER -> R.string.intent_no_handler
                    AccessibilitySettingsLaunchOutcome.BLOCKED -> R.string.intent_blocked
                    else -> R.string.intent_failed
                }
                val detail = result.detail?.takeIf { it.isNotBlank() }
                val uiText = if (detail != null) {
                    UiText.Resource(
                        R.string.intent_launch_failed_detail,
                        listOf(getLocalizedString(baseRes), detail),
                    )
                } else {
                    UiText.Resource(baseRes)
                }
                _uiState.update {
                    it.copy(
                        feedbackMessageRes = baseRes,
                        feedbackText = uiText,
                        feedbackIsError = true,
                    )
                }
            }
        }
    }

    fun requestMaintenanceAction(
        app: AppCandidate,
        actionType: MaintenanceActionType,
        onNeedDisclosure: () -> Unit,
        onNeedSetup: () -> Unit,
    ) {
        if (app.isProtected) {
            _uiState.update {
                it.copy(
                    feedbackMessageRes = R.string.action_outcome_not_supported,
                    feedbackText = null,
                    feedbackIsError = true,
                )
            }
            return
        }
        val state = _uiState.value
        val isAllowed = app.packageName in state.allowedPackages
        if (!isAllowed) {
            _uiState.update {
                it.copy(
                    pendingAccessibilityAction = PendingAccessibilityAction(
                        packageName = app.packageName,
                        appLabel = app.label,
                        actionType = actionType,
                    ),
                    feedbackMessageRes = R.string.app_allow_required_banner,
                    feedbackText = null,
                    feedbackIsError = true,
                )
            }
            if (!state.accessibilityDisclosureAccepted) {
                onNeedDisclosure()
            } else if (!state.permissionsStatus.hasAccessibilityService) {
                onNeedSetup()
            }
            return
        }
        if (!state.accessibilityDisclosureAccepted) {
            _uiState.update {
                it.copy(
                    pendingAccessibilityAction = PendingAccessibilityAction(app.packageName, app.label, actionType)
                )
            }
            onNeedDisclosure()
            return
        }
        if (!systemActionBridge.isAccessibilityServiceEnabled()) {
            _uiState.update {
                it.copy(
                    pendingAccessibilityAction = PendingAccessibilityAction(app.packageName, app.label, actionType)
                )
            }
            onNeedSetup()
            return
        }
        executeMaintenanceAction(app.packageName, app.label, actionType)
    }

    fun executePendingMaintenanceActionIfReady() {
        val pending = _uiState.value.pendingAccessibilityAction ?: return
        if (!_uiState.value.accessibilityDisclosureAccepted) return
        if (!systemActionBridge.isAccessibilityServiceEnabled()) return
        if (pending.packageName !in _uiState.value.allowedPackages) return
        _uiState.update { it.copy(pendingAccessibilityAction = null) }
        executeMaintenanceAction(pending.packageName, pending.appLabel, pending.actionType)
    }

    fun executeMaintenanceAction(
        packageName: String,
        appLabel: String,
        actionType: MaintenanceActionType,
    ) {
        val ctx = getApplication<Application>()
        _uiState.update {
            it.copy(
                feedbackMessageRes = null,
                feedbackText = null,
                lastActionFailurePackage = null,
                lastActionFailureLabel = null,
                lastActionFailureNote = null,
            )
        }
        val homeLauncherPkg = runCatching {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            ctx.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
        }.getOrNull()
        val enabledImes = runCatching {
            val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            imm?.enabledInputMethodList?.mapNotNull { it.packageName }?.toSet().orEmpty()
        }.getOrDefault(emptySet())

        ActionEngine.startAction(
            context = ctx,
            packageName = packageName,
            appLabel = appLabel,
            actionType = actionType,
            defaultLauncherPackage = homeLauncherPkg,
            enabledImePackages = enabledImes,
            userProtectedPackages = _uiState.value.modules.protectedPackages,
        )
    }

    private fun handleActionEngineOutcome(outcome: ActionExecutionOutcome) {
        viewModelScope.launch {
            runCatching {
                coordinator.maintenanceRepo.recordActionLog(
                    packageName = outcome.packageName,
                    appLabel = outcome.appLabel,
                    actionType = outcome.actionType.name,
                    resultStatus = outcome.result.name,
                    note = outcome.reasonCode,
                    timestampMillis = outcome.timestampMillis,
                )
            }
        }
        val activeBatch = quickCleanOutcomeDeferred
        if (activeBatch != null && activeBatch.isActive) {
            runCatching { activeBatch.complete(outcome) }
            return
        }
        runCatching {
            val msgRes = when (outcome.result) {
                MaintenanceActionResult.DONE_CONFIRMED -> R.string.action_outcome_done_confirmed
                MaintenanceActionResult.NOT_SUPPORTED -> R.string.action_outcome_not_supported
                MaintenanceActionResult.FAILED -> R.string.action_outcome_failed
            }
            val reasonText = if (outcome.result != MaintenanceActionResult.DONE_CONFIRMED) {
                actionReasonMessageRes(outcome.reasonCode)?.let { UiText.Resource(it) }
                    ?: UiText.Resource(msgRes)
            } else {
                null
            }
            _uiState.update { state ->
                state.copy(
                    feedbackMessageRes = msgRes,
                    feedbackText = reasonText,
                    feedbackIsError = outcome.result != MaintenanceActionResult.DONE_CONFIRMED,
                    lastActionFailurePackage = if (outcome.result != MaintenanceActionResult.DONE_CONFIRMED) outcome.packageName else null,
                    lastActionFailureLabel = if (outcome.result != MaintenanceActionResult.DONE_CONFIRMED) outcome.appLabel else null,
                    lastActionFailureNote = if (outcome.result != MaintenanceActionResult.DONE_CONFIRMED) outcome.reasonCode else null,
                )
            }
            refreshTelemetry()
        }
    }

    fun dismissActionFailure() {
        _uiState.update {
            it.copy(
                lastActionFailurePackage = null,
                lastActionFailureLabel = null,
                lastActionFailureNote = null,
            )
        }
    }

    fun clearActionHistory() {
        viewModelScope.launch {
            coordinator.maintenanceRepo.clearActionLogs()
        }
    }

    fun runNetworkBenchmark() {
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    feedbackMessageRes = null,
                    modules = state.modules.copy(
                        networkDiagnostics = state.modules.networkDiagnostics.copy(isMeasuring = true)
                    ),
                )
            }
            val measured = coordinator.runNetworkBenchmark()
            val updatedModules = coordinator.buildModulesState(
                snapshot = _uiState.value.snapshot,
                apps = _uiState.value.candidateApps,
                hasUsageStatsAccess = _uiState.value.permissionsStatus.hasUsageStatsAccess,
                protectedPackages = _uiState.value.modules.protectedPackages,
                bloatwareBackups = latestBloatwareBackups,
                hasTweakBackup = latestHasTweakBackup,
                existingNetwork = measured,
                existingSaf = _uiState.value.modules.safJunkSummary,
            )
            _uiState.update { it.copy(modules = updatedModules) }
        }
    }

    fun applyPrivateDns(hostname: String?) {
        viewModelScope.launch {
            val ok = coordinator.applyPrivateDns(hostname)
            _uiState.update {
                it.copy(feedbackMessageRes = if (ok) R.string.feedback_action_applied else R.string.feedback_action_failed)
            }
            refreshTelemetry()
        }
    }

    fun applyAnimationPreset(option: AnimationScaleOption) {
        viewModelScope.launch {
            val ok = coordinator.applyAnimationPreset(option)
            _uiState.update {
                it.copy(feedbackMessageRes = if (ok) R.string.feedback_action_applied else R.string.feedback_action_failed)
            }
            refreshTelemetry()
        }
    }

    fun undoAnimationPreset() {
        viewModelScope.launch {
            val ok = coordinator.undoAnimationPreset()
            _uiState.update {
                it.copy(feedbackMessageRes = if (ok) R.string.feedback_action_applied else R.string.feedback_action_failed)
            }
            refreshTelemetry()
        }
    }

    fun launchStreamingMode(packageName: String, activity: Activity?) {
        viewModelScope.launch {
            val res = systemActionBridge.launchAppByPackageWithResult(activity, packageName)
            val launched = res == IntentLaunchResult.LAUNCHED
            val feedbackRes = if (launched) R.string.intent_opening_settings else intentLaunchFailureRes(res)
            _uiState.update {
                it.copy(
                    feedbackMessageRes = feedbackRes,
                    feedbackText = UiText.Resource(feedbackRes),
                    feedbackIsError = !launched,
                    modules = it.modules.copy(
                        speedUpTweaks = it.modules.speedUpTweaks.copy(
                            streamingModeActive = launched,
                            streamingTargetPkg = if (launched) packageName else null,
                        )
                    ),
                )
            }
        }
    }

    fun scanSafFolder(treeUri: Uri) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    modules = it.modules.copy(
                        safJunkSummary = it.modules.safJunkSummary.copy(isScanning = true)
                    )
                )
            }
            val summary = coordinator.scanSafFolder(treeUri)
            _uiState.update {
                it.copy(modules = it.modules.copy(safJunkSummary = summary))
            }
        }
    }

    fun deleteSafJunk() {
        viewModelScope.launch {
            val curSaf = _uiState.value.modules.safJunkSummary
            if (curSaf.files.isEmpty()) return@launch
            _uiState.update {
                it.copy(
                    modules = it.modules.copy(
                        safJunkSummary = curSaf.copy(isDeleting = true)
                    )
                )
            }
            val deletedCount = coordinator.deleteSafJunk(curSaf)
            val refreshedSaf = curSaf.treeUriString?.let {
                runCatching { coordinator.scanSafFolder(Uri.parse(it)) }.getOrNull()
            } ?: curSaf.copy(files = emptyList(), apkCount = 0, tempOrLogCount = 0, emptyDirCount = 0, totalReclaimableBytes = 0L, isDeleting = false)
            _uiState.update {
                it.copy(
                    feedbackMessageRes = if (deletedCount > 0) R.string.feedback_saf_deleted else R.string.feedback_action_failed,
                    modules = it.modules.copy(safJunkSummary = refreshedSaf),
                )
            }
            refreshTelemetry()
        }
    }

    fun launchUninstallPrompt(activity: Activity?, packageName: String) {
        when (val res = systemActionBridge.launchUninstallPromptWithResult(activity, packageName)) {
            IntentLaunchResult.LAUNCHED -> {
                markPendingHandoff(HandoffType.APP_CONTROLS)
                setIntentLaunchedFeedback()
            }
            else -> setIntentFailureFeedback(res)
        }
    }

    fun openDeveloperOptions(activity: Activity?) {
        when (val res = systemActionBridge.openDeveloperOptionsWithResult(activity)) {
            IntentLaunchResult.LAUNCHED -> setIntentLaunchedFeedback()
            else -> setIntentFailureFeedback(res)
        }
    }

    fun openNetworkSettings(activity: Activity?) {
        when (val res = systemActionBridge.openNetworkSettingsWithResult(activity)) {
            IntentLaunchResult.LAUNCHED -> {
                markPendingHandoff(HandoffType.DEVICE_SETTINGS)
                setIntentLaunchedFeedback()
            }
            else -> setIntentFailureFeedback(res)
        }
    }

    fun onSystemHandoffReturned() {
        val pending = _uiState.value.pendingHandoff
        if (pending == null) {
            if (!_uiState.value.isRescueRunning && !_uiState.value.isRamCleaning) {
                refreshTelemetry()
            }
            return
        }
        viewModelScope.launch {
            try {
                val protectedPkgs = _uiState.value.modules.protectedPackages
                val refreshed = runCatching { realAdapter.readSnapshot() }.getOrNull()
                    ?: _uiState.value.snapshot
                    ?: emptyDeviceSnapshot()
                val perms = runCatching { realAdapter.readPermissionsStatus() }.getOrNull()
                    ?: _uiState.value.permissionsStatus
                val apps = runCatching {
                    realAdapter.discoverCandidateApps(userProtectedPackages = protectedPkgs)
                }.getOrElse { _uiState.value.candidateApps }
                val baseline = _uiState.value.baselineSnapshot ?: _uiState.value.snapshot ?: refreshed
                val delta = RescueDelta(baseline, refreshed, pending, System.currentTimeMillis())

                val preAppMem = lastQueueAppPreSnapshot?.memoryAvailableBytes
                val nowMem = refreshed.memoryAvailableBytes
                val perAppDelta = if (preAppMem != null && nowMem != null) nowMem - preAppMem else null
                lastQueueAppPreSnapshot = null

                val updatedModules = runCatching {
                    coordinator.buildModulesState(
                        snapshot = refreshed,
                        apps = apps,
                        hasUsageStatsAccess = perms.hasUsageStatsAccess,
                        protectedPackages = protectedPkgs,
                        bloatwareBackups = latestBloatwareBackups,
                        hasTweakBackup = latestHasTweakBackup,
                        existingNetwork = _uiState.value.modules.networkDiagnostics,
                        existingSaf = _uiState.value.modules.safJunkSummary,
                    )
                }.getOrElse { _uiState.value.modules }

            _uiState.update { state ->
                val updatedQueue = if (pending == HandoffType.CLOSE_QUEUE_APP && state.closeAppsQueue.isActive) {
                    val q = state.closeAppsQueue
                    val cur = q.currentApp
                    q.copy(
                        currentIndex = q.currentIndex + 1,
                        reviewedPackages = if (cur != null) q.reviewedPackages + cur.packageName else q.reviewedPackages,
                        totalRamFreedBytes = delta.memoryDeltaBytes ?: (q.totalRamFreedBytes + (perAppDelta ?: 0L)),
                        lastAppDeltaBytes = perAppDelta,
                    )
                } else state.closeAppsQueue

                val updatedSteps = state.steps.map { step ->
                    when {
                        (pending in setOf(HandoffType.APP_CONTROLS, HandoffType.CLOSE_QUEUE_APP, HandoffType.ALL_APPS_SETTINGS)) && step.stepIndex == 1 ->
                            step.copy(state = ActionState.DONE, provenance = ActionProvenance.USER_CONFIRMED, detailText = UiText.Resource(R.string.delta_visited_system))
                        (pending in setOf(HandoffType.SYSTEM_CLEAR_CACHE, HandoffType.STORAGE_SETTINGS)) && step.stepIndex == 4 ->
                            step.copy(state = ActionState.DONE, provenance = ActionProvenance.SYSTEM_MEDIATED, detailText = UiText.Resource(R.string.delta_visited_system))
                        (pending == HandoffType.DEVICE_SETTINGS || pending == HandoffType.RESTART_SETTINGS) && step.stepIndex == 5 ->
                            step.copy(state = ActionState.DONE, provenance = ActionProvenance.SYSTEM_MEDIATED, detailText = UiText.Resource(R.string.delta_visited_system))
                        pending == HandoffType.PLAY_UPDATES && step.stepIndex == 6 ->
                            step.copy(state = ActionState.DONE, provenance = ActionProvenance.SYSTEM_MEDIATED, detailText = UiText.Resource(R.string.delta_visited_system))
                        else -> step
                    }
                }
                val updatedReport = state.deepScanReport?.let { prevReport ->
                    HeadroomAnalyzer.buildDeepScanReport(
                        snapshot = refreshed,
                        permissions = perms,
                        discoveredApps = apps,
                        kernelAudit = prevReport.kernelAudit,
                        networkDiagnostics = updatedModules.networkDiagnostics,
                        tweaksState = updatedModules.speedUpTweaks,
                    )
                }
                state.copy(
                    snapshot = refreshed,
                    permissionsStatus = perms,
                    memoryPressure = HeadroomAnalyzer.analyzeMemory(refreshed),
                    storagePressure = HeadroomAnalyzer.analyzeStorage(refreshed),
                    candidateApps = apps,
                    selectedApp = updatedQueue.currentApp ?: state.selectedApp,
                    steps = updatedSteps,
                    closeAppsQueue = updatedQueue,
                    latestDelta = delta,
                    deepScanReport = updatedReport,
                    modules = updatedModules,
                    result = state.result?.let { prev ->
                        prev.copy(
                            delta = delta,
                            activeAppsCount = run {
                                val liveCount = apps.count { !it.isSystemApp && it.isLikelyActive }
                                if (liveCount > 0 || perms.hasUsageStatsAccess) {
                                    liveCount
                                } else {
                                    apps.count { !it.isSystemApp && it.isNotForceStopped }
                                }
                            },
                        )
                    },
                    pendingHandoff = null,
                    liveAnnouncement = UiText.Resource(R.string.delta_visited_system),
                )
            }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                _uiState.update { it.copy(pendingHandoff = null) }
            }
        }
    }

    fun setLocale(option: AppLocaleOption) { viewModelScope.launch { preferencesRepository.setLocale(option) } }

    fun toggleQuickLanguage() {
        val currentIsArabic = when (_uiState.value.locale) {
            AppLocaleOption.ARABIC -> true
            AppLocaleOption.ENGLISH -> false
            AppLocaleOption.SYSTEM -> localizedContext().resources.configuration.locales[0].language.equals("ar", ignoreCase = true)
        }
        setLocale(if (currentIsArabic) AppLocaleOption.ENGLISH else AppLocaleOption.ARABIC)
    }

    fun setReduceMotion(enabled: Boolean) { viewModelScope.launch { preferencesRepository.setReduceMotion(enabled) } }
    fun setLargeTextMode(enabled: Boolean) { viewModelScope.launch { preferencesRepository.setLargeTextMode(enabled) } }
    fun setSoundMuted(muted: Boolean) { viewModelScope.launch { preferencesRepository.setSoundMuted(muted) } }
    fun clearHistory() { viewModelScope.launch { preferencesRepository.clearHistory(); coordinator.maintenanceRepo.clearActionLogs() } }
    fun clearFeedbackMessage() { _uiState.update { it.copy(feedbackMessageRes = null, feedbackText = null, feedbackIsError = true) } }

    fun setScreenTestPatternActive(active: Boolean) {
        _uiState.update { it.copy(isScreenTestPatternActive = active) }
    }

    fun completeDiagnosticAndReturnHome(
        activity: Activity?,
        sessionKey: String?,
        onNavigateHome: () -> Unit,
    ) {
        onNavigateHome()
    }

    fun saveRepairReport(activity: Activity?, sessionKey: String? = null) {
        viewModelScope.launch {
            runCatching {
                val ctx = getApplication<Application>()
                val reportsDir = java.io.File(ctx.filesDir, "repair_reports").apply { mkdirs() }
                val ts = System.currentTimeMillis()
                val reportFile = java.io.File(reportsDir, "tv_rescue_report_$ts.txt")
                val state = _uiState.value
                val snap = state.snapshot
                val deep = state.deepScanReport
                val rescue = state.result
                val body = buildString {
                    appendLine("TV Rescue Report")
                    appendLine("Generated: $ts")
                    appendLine("Memory Available: ${snap?.memoryAvailableBytes ?: -1} / ${snap?.memoryTotalBytes ?: -1}")
                    appendLine("Storage Available: ${snap?.storageAvailableBytes ?: -1} / ${snap?.storageTotalBytes ?: -1}")
                    appendLine("Thermal: ${snap?.thermalStatus ?: "N/A"}")
                    deep?.let {
                        appendLine("Deep Scan Score: ${it.healthScorePercent ?: -1}%")
                        appendLine("Findings: ${it.findings.size}")
                    }
                    rescue?.let {
                        appendLine("Rescue Outcome: ${it.outcomeType}")
                        appendLine("Cache Deleted: ${it.ownCacheDeletedBytes} bytes")
                    }
                }
                reportFile.writeText(body)
            }
            _uiState.update {
                it.copy(
                    feedbackMessageRes = R.string.repair_report_saved_feedback,
                    feedbackText = null,
                    feedbackIsError = false,
                )
            }
        }
    }

    fun reportInaccurateAiAdvice(source: String, detailSummary: String = "") {
        viewModelScope.launch {
            runCatching {
                val ctx = getApplication<Application>()
                val logsDir = java.io.File(ctx.filesDir, "ai_feedback_logs").apply { mkdirs() }
                val logFile = java.io.File(logsDir, "ai_feedback.log")
                val entry = buildString {
                    append(System.currentTimeMillis())
                    append(" | source=")
                    append(source)
                    if (detailSummary.isNotBlank()) {
                        append(" | summary=")
                        append(detailSummary.replace('\n', ' '))
                    }
                    append('\n')
                }
                logFile.appendText(entry)
            }
            _uiState.update {
                it.copy(
                    feedbackMessageRes = R.string.ai_feedback_logged_toast,
                    feedbackText = null,
                    feedbackIsError = false,
                )
            }
        }
    }

    private fun markPendingHandoff(type: HandoffType) {
        val base = _uiState.value.baselineSnapshot ?: _uiState.value.snapshot
        _uiState.update {
            it.copy(
                baselineSnapshot = base,
                pendingHandoff = type,
                feedbackMessageRes = null,
                feedbackText = null,
                feedbackIsError = true,
                liveAnnouncement = UiText.Resource(R.string.announce_android_confirmation),
            )
        }
    }

    private fun updateStep(index: Int, state: ActionState, provenance: ActionProvenance, detail: UiText? = null, metricBadge: String? = null) {
        _uiState.update { current ->
            current.copy(
                steps = current.steps.map { step ->
                    if (step.stepIndex == index) {
                        step.copy(
                            state = state,
                            provenance = provenance,
                            detailText = detail ?: step.detailText,
                            metricBadge = metricBadge ?: step.metricBadge,
                        )
                    } else step
                }
            )
        }
    }

    private fun buildStepTemplates(): List<RescueStepState> = idleOrbitalStepTemplates(initialRunningFirst = true)

    private fun outcomeTitleRes(outcome: RescueOutcomeType): Int = when (outcome) {
        RescueOutcomeType.RECOVERED -> R.string.result_recovered_title
        RescueOutcomeType.SYSTEM_CACHE_AVAILABLE -> R.string.result_system_cache_title
        RescueOutcomeType.FROZEN_APP -> R.string.result_frozen_app_title
        RescueOutcomeType.RESTART_RECOMMENDED -> R.string.result_restart_title
        RescueOutcomeType.POWER_CYCLE -> R.string.result_power_cycle_title
    }

    private fun localizedContext(): Context {
        val base = getApplication<Application>()
        val targetLocale = when (_uiState.value.locale) {
            AppLocaleOption.SYSTEM -> return base
            AppLocaleOption.ENGLISH -> Locale.forLanguageTag("en")
            AppLocaleOption.ARABIC -> Locale.forLanguageTag("ar")
        }
        val config = Configuration(base.resources.configuration).apply { setLocale(targetLocale) }
        return base.createConfigurationContext(config)
    }

    private fun getLocalizedString(resId: Int, vararg formatArgs: Any): String =
        localizedContext().getString(resId, *formatArgs)

    companion object {
        fun idleOrbitalStepTemplates(initialRunningFirst: Boolean = false): List<RescueStepState> = listOf(
            RescueStepState(
                stepIndex = 1,
                titleRes = R.string.orbit_step_apps,
                state = if (initialRunningFirst) ActionState.RUNNING else ActionState.SKIPPED,
                provenance = ActionProvenance.AUTOMATIC,
            ),
            RescueStepState(2, R.string.orbit_step_ram, ActionState.SKIPPED, ActionProvenance.AUTOMATIC),
            RescueStepState(3, R.string.orbit_step_own_files, ActionState.SKIPPED, ActionProvenance.AUTOMATIC),
            RescueStepState(4, R.string.orbit_step_system_cache, ActionState.SKIPPED, ActionProvenance.SYSTEM_MEDIATED),
            RescueStepState(5, R.string.orbit_step_restart, ActionState.SKIPPED, ActionProvenance.SYSTEM_MEDIATED),
            RescueStepState(6, R.string.orbit_step_updates, ActionState.SKIPPED, ActionProvenance.SYSTEM_MEDIATED),
        )
    }
}
