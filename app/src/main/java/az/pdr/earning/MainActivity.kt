package az.pdr.earning

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread

private enum class AppRoute {
    HOME, CALENDAR, SUMMARY, ARCHIVE,
    SETTINGS, WORK_SETTINGS, FEATURES_SETTINGS, ITEMS_SETTINGS, APPEARANCE_SETTINGS, WIDGETS_SETTINGS, DATA_SETTINGS, ABOUT_SETTINGS,
    BACKUP, DROPBOX, SECURITY, TAGS, TRASH, IMPORT, DIAGNOSTICS
}

private val mainTabRoutes = listOf(AppRoute.HOME, AppRoute.CALENDAR, AppRoute.SUMMARY, AppRoute.ARCHIVE)

private fun routeDepth(route: AppRoute): Int = when (route) {
    AppRoute.HOME, AppRoute.CALENDAR, AppRoute.SUMMARY, AppRoute.ARCHIVE -> 0
    AppRoute.SETTINGS -> 1
    AppRoute.WORK_SETTINGS,
    AppRoute.FEATURES_SETTINGS,
    AppRoute.ITEMS_SETTINGS,
    AppRoute.APPEARANCE_SETTINGS,
    AppRoute.WIDGETS_SETTINGS,
    AppRoute.DATA_SETTINGS,
    AppRoute.ABOUT_SETTINGS,
    AppRoute.SECURITY,
    AppRoute.DIAGNOSTICS -> 2
    AppRoute.BACKUP,
    AppRoute.DROPBOX,
    AppRoute.TAGS,
    AppRoute.TRASH,
    AppRoute.IMPORT -> 3
}

/**
 * Process-scoped lock state so screen rotation / theme change does NOT re-prompt for PIN,
 * while cold process restarts and long background timeouts always lock again.
 */
private object SessionLockState {
    var initialized = false
    var unlocked = false
    var stoppedAtMs = 0L
}

data class ProbeScreen(
    val print: Print? = null,
    val name: String = "…",
    val atWork: Boolean = false,
    val works: Int = 0,
    val exempt: Boolean = false,
    val log: String = ""
)

class MainActivity : ComponentActivity() {
    private var probeScreen by mutableStateOf(ProbeScreen())
    private var locked by mutableStateOf(false)
    private var pendingShortcut by mutableStateOf("")
    private var openDropboxAfterOAuth by mutableStateOf(false)
    private lateinit var securityPrefs: SecurityPrefs

    private fun applySecureFlag() {
        if (::securityPrefs.isInitialized && securityPrefs.hideRecents) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun refreshProbe() {
        thread {
            Probe.check(this, "فتح")
            val p = Probe.read(this)
            val name = if (p == null) NO_NAME else Probe.ssid(this)
            val next = ProbeScreen(
                print = p,
                name = name,
                atWork = Probe.isWork(this, name, p),
                works = Probe.count(this),
                exempt = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
                log = Probe.log(this)
            )
            runOnUiThread { probeScreen = next }
        }
    }

    override fun onStart() {
        super.onStart()
        if (::securityPrefs.isInitialized && securityPrefs.hasPin && !isChangingConfigurations) {
            val elapsedMs = if (SessionLockState.stoppedAtMs > 0L) {
                System.currentTimeMillis() - SessionLockState.stoppedAtMs
            } else 0L
            if (!SessionLockState.unlocked || (SessionLockState.stoppedAtMs > 0L && elapsedMs >= securityPrefs.lockAfterSeconds * 1000L)) {
                SessionLockState.unlocked = false
                locked = true
            }
        }
        SessionLockState.stoppedAtMs = 0L
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            SessionLockState.stoppedAtMs = System.currentTimeMillis()
        }
    }

    override fun onResume() {
        super.onResume()
        applySecureFlag()
        WatchService.start(this, "فتح")
        refreshProbe()
        if (!locked) {
            DropboxSyncManager.checkOnAppOpen(this)
        }
    }

    private fun captureOAuthRedirect(incoming: Intent?): Boolean {
        val handled = DropboxSyncManager.handleOAuthRedirect(this, incoming?.data)
        if (handled) {
            incoming?.data = null
            openDropboxAfterOAuth = true
        }
        return handled
    }

    private fun captureLaunchAction(incoming: Intent?) {
        if (captureOAuthRedirect(incoming)) return
        if (incoming?.action == WifiSuggestionNotifier.ACTION_OPEN_SUGGESTIONS) {
            WidgetPrefs(this).setPendingShortcut("wifi_sug")
            incoming.action = Intent.ACTION_MAIN
        } else {
            AppShortcutsManager.captureIntent(this, incoming)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureLaunchAction(intent)
        val sc = WidgetPrefs(this).peekPendingShortcut()
        if (sc.isNotEmpty()) pendingShortcut = sc
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        captureLaunchAction(intent)
        pendingShortcut = WidgetPrefs(this).peekPendingShortcut()
        securityPrefs = SecurityPrefs(this)
        if (!SessionLockState.initialized) {
            SessionLockState.initialized = true
            SessionLockState.unlocked = !securityPrefs.hasPin
        }
        locked = securityPrefs.hasPin && !SessionLockState.unlocked
        applySecureFlag()
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            val repository = remember { EarningRepository.get(context) }
            val appPrefs = remember { AppPrefs(context) }
            val shifts = remember { ShiftState(context) }
            var routeName by rememberSaveable { mutableStateOf(AppRoute.HOME.name) }
            val route = remember(routeName) {
                runCatching { AppRoute.valueOf(routeName) }.getOrDefault(AppRoute.HOME)
            }
            fun navigate(target: AppRoute) { routeName = target.name }

            var archiveExpandBatchId by rememberSaveable { mutableStateOf<Long?>(null) }
            var data by remember { mutableStateOf<Snapshot?>(null) }
            var loadMessage by remember { mutableStateOf("جارٍ القراءة…") }
            var version by remember { mutableIntStateOf(0) }
            var bootstrapped by remember { mutableStateOf(false) }

            // One-time legacy SharedPreferences migration -> Room v2 tables + 30-day trash auto-clean
            LaunchedEffect(Unit) {
                val settings = withContext(Dispatchers.IO) {
                    runCatching {
                        repository.bootstrapLegacyData(appPrefs)
                        val loaded = repository.readSettings()
                        if (loaded.trashAutoClean) {
                            repository.purgeExpiredTrash()
                        }
                        loaded
                    }.getOrNull()
                }
                if (settings != null) {
                    appPrefs.applyFromSettings(settings)
                }
                bootstrapped = true
            }

            // Observe active shift reactively from Room v2
            LaunchedEffect(bootstrapped) {
                if (!bootstrapped) return@LaunchedEffect
                repository.activeShiftFlow.collect { s ->
                    shifts.applyFromDb(s)
                }
            }

            // Observe structured settings reactively from Room v2
            LaunchedEffect(bootstrapped) {
                if (!bootstrapped) return@LaunchedEffect
                repository.settingsFlow.collect { s ->
                    appPrefs.applyFromSettings(s)
                }
            }

            // Observe full data snapshot reactively from Room v2
            LaunchedEffect(bootstrapped) {
                if (!bootstrapped) return@LaunchedEffect
                repository.snapshotFlow.collect { snap ->
                    data = snap
                    loadMessage = if (snap == null) "لا توجد بيانات. يمكنك استيراد نسختك أو إضافة أول سجل." else ""
                }
            }

            LaunchedEffect(appPrefs.autoBackupEnabled) {
                if (appPrefs.autoBackupEnabled) BackupManager.scheduleDaily(context)
                else BackupManager.cancelDaily(context)
            }

            // Debounced verified auto-backup + Dropbox auto-upload after data mutations
            LaunchedEffect(version) {
                if (version <= 0) return@LaunchedEffect
                DropboxSyncManager.markLocalDirtyAndScheduleUpload(context)
                if (!appPrefs.autoBackupEnabled) return@LaunchedEffect
                delay(1200)
                val snap = withContext(Dispatchers.IO) { runCatching { repository.loadSnapshot() }.getOrNull() }
                if (snap != null && BackupSafety.hasMeaningfulData(snap)) {
                    withContext(Dispatchers.IO) {
                        runCatching { BackupManager.saveLocalBackup(context, snap, BackupKind.AUTO) }
                    }
                }
            }

            val selectTab: (NavTab) -> Unit = { tab ->
                navigate(
                    when (tab) {
                        NavTab.TODAY -> AppRoute.HOME
                        NavTab.CALENDAR -> AppRoute.CALENDAR
                        NavTab.SUMMARY -> AppRoute.SUMMARY
                        NavTab.ARCHIVE -> AppRoute.ARCHIVE
                    }
                )
            }

            // Automatically sync adaptive Wahaj launcher icon when color or follow-toggle changes
            val desiredIconIdx = appPrefs.activeIconIndex()
            LaunchedEffect(bootstrapped, desiredIconIdx) {
                if (!bootstrapped) return@LaunchedEffect
                withContext(Dispatchers.IO) {
                    LauncherIconManager.applyIconIndex(context, desiredIconIdx)
                }
            }

            // Keep home-screen widgets, live shift notification, overdue alarm, and app shortcuts synced with Room v3
            val widgetSyncKey = remember(
                data?.records?.size,
                data?.records?.count { it.deletedAt == 0L },
                data?.jobs?.count { it.deletedAt == 0L },
                data?.payments?.size,
                data?.carry,
                data?.currency,
                data?.defaultRate,
                shifts.shift,
                appPrefs.accentColorHex,
                appPrefs.hideDueAmount,
                appPrefs.featureItems,
                appPrefs.alertHours,
                appPrefs.accentMode.key
            ) {
                val sumKey = data?.let {
                    val s = Backup.summarize(it)
                    "${s.due}_${it.records.size}_${it.jobs.size}_${it.payments.size}_${it.currency}_${it.defaultRate}"
                }.orEmpty()
                "${sumKey}|${shifts.shift}|${appPrefs.accentColorHex}|${appPrefs.hideDueAmount}|${appPrefs.featureItems}|${appPrefs.alertHours}|${appPrefs.accentMode.key}"
            }
            LaunchedEffect(bootstrapped, widgetSyncKey) {
                if (!bootstrapped) return@LaunchedEffect
                delay(180)
                withContext(Dispatchers.IO) {
                    runCatching { WidgetUpdater.syncFromRoomBlocking(context) }
                }
            }

            // If user opened app from a shortcut/item widget, navigate to Home once unlocked
            LaunchedEffect(locked, pendingShortcut) {
                if (!locked && pendingShortcut.isNotEmpty() && route != AppRoute.HOME) {
                    navigate(AppRoute.HOME)
                }
            }

            // If user returned from Dropbox OAuth browser flow, show Dropbox screen once unlocked
            LaunchedEffect(locked, openDropboxAfterOAuth) {
                if (!locked && openDropboxAfterOAuth) {
                    openDropboxAfterOAuth = false
                    navigate(AppRoute.DROPBOX)
                }
            }

            val dbxState by DropboxSyncManager.uiState.collectAsStateWithLifecycle()
            val density = androidx.compose.ui.platform.LocalDensity.current
            val swipeThresholdPx = remember(density) { with(density) { 72.dp.toPx() } }

            AppTheme(
                themeMode = appPrefs.themeMode,
                accentMode = appPrefs.accentMode,
                accentColorHex = appPrefs.accentColorHex,
                fontScalePct = appPrefs.fontScalePct,
                customFontFamily = appPrefs.customFontFamily,
                motionLevel = appPrefs.motionLevel,
                hapticsEnabled = appPrefs.hapticsEnabled
            ) {
                if (locked && securityPrefs.hasPin) {
                    LockScreen(
                        securityPrefs = securityPrefs,
                        onUnlocked = {
                            SessionLockState.unlocked = true
                            locked = false
                            DropboxSyncManager.checkOnAppOpen(this@MainActivity)
                        }
                    )
                } else {
                    val isMainTab = route in mainTabRoutes
                    val swipeModifier = if (isMainTab && appPrefs.featureSwipeTabs) {
                        Modifier.pointerInput(route, swipeThresholdPx) {
                            var dragTotal = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { dragTotal = 0f },
                                onHorizontalDrag = { _, dragAmount -> dragTotal += dragAmount },
                                onDragEnd = {
                                    val idx = mainTabRoutes.indexOf(route)
                                    // RTL layout: dragging right moves to next tab; dragging left moves to previous tab
                                    if (dragTotal > swipeThresholdPx && idx < mainTabRoutes.lastIndex) {
                                        navigate(mainTabRoutes[idx + 1])
                                    } else if (dragTotal < -swipeThresholdPx && idx > 0) {
                                        navigate(mainTabRoutes[idx - 1])
                                    }
                                    dragTotal = 0f
                                }
                            )
                        }
                    } else Modifier

                    Box(Modifier.fillMaxSize().then(swipeModifier)) {
                        val motion = LocalMotionLevel.current
                        val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                        AnimatedContent(
                            targetState = route,
                            contentKey = { it },
                            transitionSpec = {
                                val fromTabIdx = mainTabRoutes.indexOf(initialState)
                                val toTabIdx = mainTabRoutes.indexOf(targetState)
                                val isTabSwitch = fromTabIdx >= 0 && toTabIdx >= 0
                                val isForward = if (isTabSwitch) {
                                    toTabIdx > fromTabIdx
                                } else {
                                    val fromDepth = routeDepth(initialState)
                                    val toDepth = routeDepth(targetState)
                                    if (toDepth != fromDepth) toDepth > fromDepth
                                    else targetState.ordinal > initialState.ordinal
                                }
                                AppMotion.routeTransition(
                                    level = motion,
                                    isTabSwitch = isTabSwitch,
                                    isForward = isForward,
                                    isRtl = isRtl
                                )
                            },
                            label = "route_transition"
                        ) { activeRoute ->
                            when (activeRoute) {
                        AppRoute.HOME -> Home(
                            data = data,
                            loadMessage = loadMessage,
                            appPrefs = appPrefs,
                            shifts = shifts,
                            onDataChanged = { version++ },
                            onSettings = { navigate(AppRoute.SETTINGS) },
                            onImport = { navigate(AppRoute.IMPORT) },
                            onOpenDropbox = { navigate(AppRoute.DROPBOX) },
                            onSelectTab = selectTab,
                            onOpenArchivedBatch = { batchId ->
                                archiveExpandBatchId = batchId
                                navigate(AppRoute.ARCHIVE)
                            },
                            pendingAction = if (bootstrapped && !locked) pendingShortcut else "",
                            onConsumePendingAction = {
                                WidgetPrefs(context).consumePendingShortcut()
                                pendingShortcut = ""
                            }
                        )

                        AppRoute.CALENDAR -> {
                            BackHandler { navigate(AppRoute.HOME) }
                            CalendarScreen(
                                data = data,
                                appPrefs = appPrefs,
                                shifts = shifts,
                                onDataChanged = { version++ },
                                onSettings = { navigate(AppRoute.SETTINGS) },
                                onSelectTab = selectTab
                            )
                        }

                        AppRoute.SUMMARY -> {
                            BackHandler { navigate(AppRoute.HOME) }
                            SummaryScreen(
                                data = data,
                                appPrefs = appPrefs,
                                onSettings = { navigate(AppRoute.SETTINGS) },
                                onSelectTab = selectTab
                            )
                        }

                        AppRoute.ARCHIVE -> {
                            BackHandler { navigate(AppRoute.HOME) }
                            ArchiveScreen(
                                data = data,
                                appPrefs = appPrefs,
                                shifts = shifts,
                                onDataChanged = { version++ },
                                onSettings = { navigate(AppRoute.SETTINGS) },
                                onOpenHome = { navigate(AppRoute.HOME) },
                                onSelectTab = selectTab,
                                initialExpandedBatchId = archiveExpandBatchId,
                                onClearInitialExpandedBatch = { archiveExpandBatchId = null }
                            )
                        }

                        AppRoute.SETTINGS -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            SettingsScreen(
                                modifier = Modifier.padding(insets),
                                appPrefs = appPrefs,
                                securityPrefs = securityPrefs,
                                data = data,
                                probeScreen = probeScreen,
                                onWork = { navigate(AppRoute.WORK_SETTINGS) },
                                onFeatures = { navigate(AppRoute.FEATURES_SETTINGS) },
                                onItems = { navigate(AppRoute.ITEMS_SETTINGS) },
                                onAppearance = { navigate(AppRoute.APPEARANCE_SETTINGS) },
                                onWidgets = { navigate(AppRoute.WIDGETS_SETTINGS) },
                                onSecurity = { navigate(AppRoute.SECURITY) },
                                onData = { navigate(AppRoute.DATA_SETTINGS) },
                                onDiagnostics = { navigate(AppRoute.DIAGNOSTICS) },
                                onAbout = { navigate(AppRoute.ABOUT_SETTINGS) },
                                onBack = { navigate(AppRoute.HOME) }
                            )
                        }

                        AppRoute.WORK_SETTINGS -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            WorkSettingsScreen(
                                modifier = Modifier.padding(insets),
                                appPrefs = appPrefs,
                                data = data,
                                onDataChanged = { version++ },
                                onBack = { navigate(AppRoute.SETTINGS) }
                            )
                        }

                        AppRoute.FEATURES_SETTINGS -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            FeaturesSettingsScreen(
                                modifier = Modifier.padding(insets),
                                appPrefs = appPrefs,
                                onBack = { navigate(AppRoute.SETTINGS) }
                            )
                        }

                        AppRoute.ITEMS_SETTINGS -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            ItemsSettingsScreen(
                                modifier = Modifier.padding(insets),
                                appPrefs = appPrefs,
                                onTags = { navigate(AppRoute.TAGS) },
                                onBack = { navigate(AppRoute.SETTINGS) }
                            )
                        }

                        AppRoute.APPEARANCE_SETTINGS -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            AppearanceSettingsScreen(
                                modifier = Modifier.padding(insets),
                                appPrefs = appPrefs,
                                onBack = { navigate(AppRoute.SETTINGS) }
                            )
                        }

                        AppRoute.WIDGETS_SETTINGS -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            WidgetsSettingsScreen(
                                modifier = Modifier.padding(insets),
                                appPrefs = appPrefs,
                                data = data,
                                shifts = shifts,
                                onOpenWorkSettings = { navigate(AppRoute.WORK_SETTINGS) },
                                onOpenAppearance = { navigate(AppRoute.APPEARANCE_SETTINGS) },
                                onBack = { navigate(AppRoute.SETTINGS) }
                            )
                        }

                        AppRoute.DATA_SETTINGS -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            DataSettingsScreen(
                                modifier = Modifier.padding(insets),
                                appPrefs = appPrefs,
                                data = data,
                                onBackup = { navigate(AppRoute.BACKUP) },
                                onDropbox = { navigate(AppRoute.DROPBOX) },
                                onTrash = { navigate(AppRoute.TRASH) },
                                onImport = { navigate(AppRoute.IMPORT) },
                                onBack = { navigate(AppRoute.SETTINGS) }
                            )
                        }

                        AppRoute.ABOUT_SETTINGS -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            AboutSettingsScreen(
                                modifier = Modifier.padding(insets),
                                onBack = { navigate(AppRoute.SETTINGS) }
                            )
                        }

                        AppRoute.BACKUP -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            BackupScreen(
                                modifier = Modifier.padding(insets),
                                appPrefs = appPrefs,
                                data = data,
                                onDataChanged = { version++ },
                                onImportFile = { navigate(AppRoute.IMPORT) },
                                onBack = { navigate(AppRoute.DATA_SETTINGS) }
                            )
                        }

                        AppRoute.DROPBOX -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            DropboxScreen(
                                modifier = Modifier.padding(insets),
                                onDataChanged = { version++ },
                                onBack = { navigate(AppRoute.DATA_SETTINGS) }
                            )
                        }

                        AppRoute.SECURITY -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            SecurityScreen(
                                modifier = Modifier.padding(insets),
                                securityPrefs = securityPrefs,
                                onSecurityChanged = { applySecureFlag() },
                                onBack = { navigate(AppRoute.SETTINGS) }
                            )
                        }

                        AppRoute.TAGS -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            TagManagerScreen(
                                modifier = Modifier.padding(insets),
                                data = data,
                                appPrefs = appPrefs,
                                onDataChanged = { version++ },
                                onBack = { navigate(AppRoute.ITEMS_SETTINGS) }
                            )
                        }

                        AppRoute.TRASH -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            TrashScreen(
                                modifier = Modifier.padding(insets),
                                data = data,
                                appPrefs = appPrefs,
                                shifts = shifts,
                                onDataChanged = { version++ },
                                onBack = { navigate(AppRoute.DATA_SETTINGS) }
                            )
                        }

                        AppRoute.IMPORT -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            ImportScreen(
                                modifier = Modifier.padding(insets),
                                appPrefs = appPrefs,
                                onDataChanged = { version++ },
                                onBack = { navigate(if (data == null) AppRoute.HOME else AppRoute.DATA_SETTINGS) }
                            )
                        }

                        AppRoute.DIAGNOSTICS -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            WifiSettingsScreen(
                                modifier = Modifier.padding(insets),
                                s = probeScreen,
                                data = data,
                                shifts = shifts,
                                appPrefs = appPrefs,
                                onRefresh = { refreshProbe() },
                                onDataChanged = { version++ },
                                onBack = { navigate(AppRoute.SETTINGS) }
                            )
                        }
                            }
                        }
                    }

                    val pendingReview = dbxState.pendingReview
                    if (pendingReview != null && !dbxState.deferred && route != AppRoute.DROPBOX) {
                        DropboxConflictDialog(
                            review = pendingReview,
                            busy = dbxState.busy,
                            onKeepLocal = { DropboxSyncManager.resolveKeepLocal(context) },
                            onKeepCloud = { DropboxSyncManager.resolveKeepCloud(context, onApplied = {}) },
                            onDefer = { DropboxSyncManager.deferReview(context) }
                        )
                    }
                }
            }
        }
    }
}


