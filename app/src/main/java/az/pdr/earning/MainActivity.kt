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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread

private enum class AppRoute { HOME, CALENDAR, SUMMARY, ARCHIVE, SETTINGS, BACKUP, SECURITY, TAGS, TRASH, IMPORT, DIAGNOSTICS }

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
            val name = if (p == null) NO_NAME else Probe.ssid()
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
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                withContext(Dispatchers.IO) {
                    runCatching {
                        repository.bootstrapLegacyData(appPrefs)
                        val settings = repository.readSettings()
                        appPrefs.applyFromSettings(settings)
                        if (settings.trashAutoClean) {
                            repository.purgeExpiredTrash()
                        }
                    }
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

            // Debounced verified auto-backup after data mutations
            LaunchedEffect(version) {
                if (version <= 0 || !appPrefs.autoBackupEnabled) return@LaunchedEffect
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

            AppTheme(themeMode = appPrefs.themeMode) {
                if (locked && securityPrefs.hasPin) {
                    LockScreen(
                        securityPrefs = securityPrefs,
                        onUnlocked = {
                            SessionLockState.unlocked = true
                            locked = false
                        }
                    )
                } else {
                    when (route) {
                        AppRoute.HOME -> Home(
                            data = data,
                            loadMessage = loadMessage,
                            appPrefs = appPrefs,
                            shifts = shifts,
                            onDataChanged = { version++ },
                            onSettings = { navigate(AppRoute.SETTINGS) },
                            onImport = { navigate(AppRoute.IMPORT) },
                            onSelectTab = selectTab,
                            onOpenArchivedBatch = { batchId ->
                                archiveExpandBatchId = batchId
                                navigate(AppRoute.ARCHIVE)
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
                                data = data,
                                onDataChanged = { version++ },
                                onTags = { navigate(AppRoute.TAGS) },
                                onTrash = { navigate(AppRoute.TRASH) },
                                onBackup = { navigate(AppRoute.BACKUP) },
                                onSecurity = { navigate(AppRoute.SECURITY) },
                                onImport = { navigate(AppRoute.IMPORT) },
                                onDiagnostics = { navigate(AppRoute.DIAGNOSTICS) },
                                onBack = { navigate(AppRoute.HOME) }
                            )
                        }

                        AppRoute.BACKUP -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            BackupScreen(
                                modifier = Modifier.padding(insets),
                                appPrefs = appPrefs,
                                data = data,
                                onDataChanged = { version++ },
                                onImportFile = { navigate(AppRoute.IMPORT) },
                                onBack = { navigate(AppRoute.SETTINGS) }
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
                                onBack = { navigate(AppRoute.SETTINGS) }
                            )
                        }

                        AppRoute.TRASH -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            TrashScreen(
                                modifier = Modifier.padding(insets),
                                data = data,
                                appPrefs = appPrefs,
                                shifts = shifts,
                                onDataChanged = { version++ },
                                onBack = { navigate(AppRoute.SETTINGS) }
                            )
                        }

                        AppRoute.IMPORT -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            ImportScreen(
                                modifier = Modifier.padding(insets),
                                onDataChanged = { version++ },
                                onBack = { navigate(if (data == null) AppRoute.HOME else AppRoute.SETTINGS) }
                            )
                        }

                        AppRoute.DIAGNOSTICS -> Scaffold(containerColor = LocalPalette.current.bg) { insets ->
                            DiagnosticsScreen(
                                modifier = Modifier.padding(insets),
                                s = probeScreen,
                                onBack = { navigate(AppRoute.SETTINGS) }
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun DiagnosticsScreen(modifier: Modifier, s: ProbeScreen, onBack: () -> Unit) {
        val p = LocalPalette.current
        var notifGranted by remember {
            mutableStateOf(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
        }
        val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notifGranted = granted
            if (granted) WatchService.start(this@MainActivity, "فتح")
        }

        BackHandler(onBack = onBack)

        Column(
            modifier
                .fillMaxSize()
                .background(p.bg)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .semantics { contentDescription = "رجوع" }
                        .testTag("diagnostics_back_button")
                ) {
                    Glyph(IconPaths.Back, color = p.ink)
                }
                Text("تشخيص الواي فاي · ${ltr(BuildConfig.VERSION_NAME)}", style = AppType.Title, color = p.ink)
            }

            if (!notifGranted) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = p.warn,
                    contentColor = p.warnInk
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Glyph(IconPaths.Bell, size = 18.dp, color = p.warnInk)
                            Text("إذن الإشعارات غير مفعّل", style = AppType.Section, color = p.warnInk)
                        }
                        Text(
                            "نحتاج إذن الإشعارات فقط لإظهار حالة الاتصال بشبكة العمل بصمت في شريط الإشعارات.",
                            style = AppType.Body,
                            color = p.warnInk
                        )
                        Tap(
                            onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                            color = p.card,
                            ink = p.ink,
                            modifier = Modifier.fillMaxWidth().testTag("grant_notifications_button")
                        ) {
                            Text("تفعيل الإشعارات", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = p.card,
                border = BorderStroke(1.dp, p.line)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        when {
                            s.print == null -> "لا يوجد واي فاي متصل"
                            s.atWork -> "أنت على شبكة العمل"
                            else -> "هذه ليست شبكة عمل محفوظة"
                        },
                        style = AppType.Section,
                        color = if (s.atWork) p.money else p.ink
                    )
                    Text("الاسم (root): ${s.name}", style = AppType.Body, color = p.sub)
                    s.print?.let {
                        Text(it.save(), style = AppType.Label.copy(textDirection = TextDirection.Ltr), color = p.sub)
                    }
                    Tap(
                        onClick = {
                            s.print?.let {
                                Probe.addWork(this@MainActivity, s.name, it)
                                WatchService.start(this@MainActivity, "فتح")
                                refreshProbe()
                            }
                        },
                        color = p.green,
                        ink = p.onGreen,
                        enabled = s.print != null && !s.atWork,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("هذه شبكة العمل", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }
                    Text("شبكات العمل المحفوظة: ${s.works}", style = AppType.Label.tabular(), color = p.sub)
                    Tap(
                        onClick = {
                            Probe.forgetWorks(this@MainActivity)
                            WatchService.start(this@MainActivity, "فتح")
                            refreshProbe()
                        },
                        color = p.card,
                        ink = p.red,
                        enabled = s.works > 0,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("نسيان شبكات العمل", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = p.card,
                border = BorderStroke(1.dp, p.line)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (s.exempt) "البطارية: التطبيق مستثنى" else "البطارية: التطبيق غير مستثنى",
                        style = AppType.Body.copy(fontWeight = FontWeight.Bold),
                        color = p.ink
                    )
                    if (!s.exempt) {
                        Tap(
                            onClick = {
                                startActivity(
                                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                                )
                            },
                            color = p.chip,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("استثناء من توفير البطارية", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = p.card,
                border = BorderStroke(1.dp, p.line)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tap(
                        onClick = {
                            getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("log", s.log))
                        },
                        color = p.chip,
                        enabled = s.log.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("نسخ السجل", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }
                    Text(
                        s.log.ifEmpty { "السجل فارغ. يُكتب فيه كل تغير في الشبكة." },
                        style = AppType.Label.copy(textDirection = TextDirection.Ltr),
                        color = p.sub,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
