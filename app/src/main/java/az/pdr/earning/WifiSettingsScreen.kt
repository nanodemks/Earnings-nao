package az.pdr.earning

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp

@Composable
fun WifiSettingsScreen(
    modifier: Modifier = Modifier,
    s: ProbeScreen,
    data: Snapshot?,
    shifts: ShiftState,
    appPrefs: AppPrefs,
    onRefresh: () -> Unit,
    onDataChanged: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    var trackingOn by remember { mutableStateOf(Probe.isTrackingEnabled(context)) }
    var rootOn by remember { mutableStateOf(Probe.isRootEnabled(context)) }
    var savedNetworks by remember { mutableStateOf(Probe.workNetworks(context)) }
    var showSuggestions by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var armClearEvents by remember { mutableStateOf(false) }
    LaunchedEffect(armClearEvents) {
        if (armClearEvents) {
            kotlinx.coroutines.delay(4000L)
            armClearEvents = false
        }
    }
    var notifGranted by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifGranted = granted
        if (granted && trackingOn) WatchService.start(context, "إذن")
    }

    val pendingCount = remember(savedNetworks, s, showSuggestions) {
        val now = System.currentTimeMillis()
        WifiLogic.pendingCount(
            sessions = Probe.sessions(context, now),
            workIds = Probe.workIds(context),
            doneKeys = Probe.doneKeys(context),
            skippedKeys = Probe.skippedKeys(context),
            nowMs = now
        )
    }

    fun reloadLocal() {
        savedNetworks = Probe.workNetworks(context)
        onRefresh()
    }

    BackHandler(onBack = onBack)

    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppLayout.ScreenPadX, vertical = AppLayout.ScreenPadTop),
        verticalArrangement = Arrangement.spacedBy(AppLayout.CardGapY)
    ) {
        SettingsTopBar(title = "الواي فاي", backTag = "diagnostics_back_button", onBack = onBack)

        if (!notifGranted) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = p.warn,
                contentColor = p.warnInk
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Glyph(IconPaths.Bell, size = 18.dp, color = p.warnInk)
                        Text("إذن الإشعارات غير مفعّل", style = AppType.Section, color = p.warnInk)
                    }
                    Text(
                        "نحتاج إذن الإشعارات لإظهار حالة الاتصال واقتراحات الفترات بضغطة واحدة.",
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

        SettingsCard("إعدادات التتبع") {
            SettingsToggleRow(
                title = "تشغيل تتبع الواي فاي",
                subtitle = "رصد دخولك وخروجك من شبكات العمل تلقائياً في الخلفية",
                checked = trackingOn,
                tag = "toggle_wifi_tracking",
                onCheckedChange = { enabled ->
                    trackingOn = enabled
                    Probe.setTrackingEnabled(context, enabled)
                    if (enabled) WatchService.start(context, "تشغيل")
                    else WatchService.stop(context)
                    onRefresh()
                }
            )
            HorizontalDivider(color = p.line)
            SettingsToggleRow(
                title = "استخدام root لقراءة اسم الشبكة",
                subtitle = if (rootOn) "يقرأ الاسم الدقيق للشبكة (مع بصمة الراوتر احتياطاً)" else "مطفأ: يعتمد على بصمة الراوتر دون root",
                checked = rootOn,
                tag = "toggle_wifi_root",
                onCheckedChange = { enabled ->
                    rootOn = enabled
                    Probe.setRootEnabled(context, enabled)
                    if (trackingOn) WatchService.start(context, "إعداد")
                    onRefresh()
                }
            )
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.Wifi,
                title = "مراجعة اقتراحات الواي فاي",
                subtitle = if (pendingCount > 0) "لديك $pendingCount فترة بانتظار المراجعة" else "لا توجد فترات جديدة حالياً",
                badge = if (pendingCount > 0) pendingCount.toString() else null,
                tag = "open_wifi_suggestions",
                onClick = { showSuggestions = true }
            )
        }

        SettingsCard("الشبكة الحالية") {
            Text(
                when {
                    s.print == null -> "لا يوجد واي فاي متصل"
                    s.atWork -> "أنت الآن على شبكة عمل محفوظة"
                    else -> "هذه ليست من شبكات العمل المحفوظة"
                },
                style = AppType.Section,
                color = if (s.atWork) p.money else p.ink
            )
            Text(
                if (rootOn) "اسم الشبكة: ${s.name}" else "وضع البصمة فقط (بدون root)",
                style = AppType.Body,
                color = p.sub
            )
            s.print?.let {
                Text(it.save(), style = AppType.Label.copy(textDirection = TextDirection.Ltr), color = p.sub)
            }
            Tap(
                onClick = {
                    val print = s.print ?: return@Tap
                    val ok = Probe.addWork(context, if (rootOn) s.name else NO_NAME, print)
                    if (ok) {
                        Toast.makeText(context, "أُضيفت الشبكة إلى شبكات العمل", Toast.LENGTH_SHORT).show()
                        if (trackingOn) WatchService.start(context, "إضافة")
                        reloadLocal()
                    } else {
                        Toast.makeText(context, "الحد الأقصى ${WifiLogic.MAX_WORK_NETWORKS} شبكات عمل", Toast.LENGTH_SHORT).show()
                    }
                },
                color = p.accent,
                ink = p.onAccent,
                enabled = s.print != null && !s.atWork && savedNetworks.size < WifiLogic.MAX_WORK_NETWORKS,
                modifier = Modifier.fillMaxWidth().testTag("wifi_add_current_button")
            ) {
                Text("أضف الشبكة الحالية للعمل", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
            }
        }

        SettingsCard("شبكات العمل المحفوظة (${savedNetworks.size}/${WifiLogic.MAX_WORK_NETWORKS})") {
            if (savedNetworks.isEmpty()) {
                Text(
                    "لا توجد شبكات عمل محفوظة بعد. اتصل بشبكة العمل ثم اضغط «أضف الشبكة الحالية للعمل».",
                    style = AppType.Label,
                    color = p.sub
                )
            } else {
                savedNetworks.forEachIndexed { idx, net ->
                    if (idx > 0) HorizontalDivider(color = p.line)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Glyph(IconPaths.Wifi, size = 18.dp, color = p.accentText)
                        Column(Modifier.weight(1f)) {
                            Text(net.label, style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
                            Text(
                                if (net.isName) "اسم الشبكة" else "بصمة الراوتر",
                                style = AppType.Label,
                                color = p.sub
                            )
                        }
                        IconButton(
                            onClick = {
                                Probe.removeWorkNetwork(context, net.id)
                                if (trackingOn) WatchService.start(context, "حذف")
                                reloadLocal()
                            },
                            modifier = Modifier
                                .semantics { contentDescription = "حذف شبكة ${net.label}" }
                                .testTag("remove_wifi_$idx")
                        ) {
                            Glyph(IconPaths.Trash, size = 18.dp, color = p.red)
                        }
                    }
                }
            }
        }

        SettingsCard("البطارية والتشخيص") {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    if (s.exempt) "البطارية: مستثنى من القيود" else "البطارية: غير مستثنى",
                    style = AppType.Body.copy(fontWeight = FontWeight.Bold),
                    color = p.ink
                )
                if (!s.exempt) {
                    Tap(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                        setData(Uri.parse("package:${context.packageName}"))
                                    }
                                )
                            }
                        },
                        color = p.chip,
                        ink = p.ink,
                        modifier = Modifier.testTag("wifi_battery_exempt_button")
                    ) {
                        Text("استثناء", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
            val nowMs = remember(s) { System.currentTimeMillis() }
            val lastCbT = remember(s) { Probe.lastCallbackTime(context) }
            val lastCbSrc = remember(s) { Probe.lastCallbackSource(context) }
            val lastCheckT = remember(s) { Probe.lastCheckTime(context) }
            val lastStartT = remember(s) { Probe.lastStartTime(context) }
            HorizontalDivider(color = p.line)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    buildString {
                        append("آخر استيقاظ من النظام: ")
                        append(ltr(WifiLogic.formatDiagTime(lastCbT, nowMs)))
                        if (lastCbT > 0L && lastCbSrc.isNotBlank()) append(" ($lastCbSrc)")
                    },
                    style = AppType.Label,
                    color = p.sub
                )
                Text(
                    "آخر فحص: ${ltr(WifiLogic.formatDiagTime(lastCheckT, nowMs))}",
                    style = AppType.Label,
                    color = p.sub
                )
                Text(
                    "آخر فتح أو إقلاع: ${ltr(WifiLogic.formatDiagTime(lastStartT, nowMs))}",
                    style = AppType.Label,
                    color = p.sub
                )
            }
            HorizontalDivider(color = p.line)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tap(
                    onClick = { showLog = !showLog },
                    color = p.chip,
                    ink = p.ink,
                    modifier = Modifier.weight(1f).testTag("wifi_toggle_log_button")
                ) {
                    Text(if (showLog) "إخفاء السجل" else "عرض السجل", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                }
                Tap(
                    onClick = {
                        if (!armClearEvents) {
                            armClearEvents = true
                        } else {
                            Probe.clearEvents(context)
                            armClearEvents = false
                            Toast.makeText(context, "مُسحت أحداث الواي فاي", Toast.LENGTH_SHORT).show()
                            reloadLocal()
                        }
                    },
                    color = if (armClearEvents) p.red else p.card,
                    ink = if (armClearEvents) p.onAccent else p.red,
                    modifier = Modifier.weight(1f).testTag("wifi_clear_events_button")
                ) {
                    Text(
                        if (armClearEvents) "تأكيد المسح" else "مسح الأحداث",
                        style = AppType.Label.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }
            if (showLog) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = p.bg,
                    border = BorderStroke(1.dp, p.line)
                ) {
                    Text(
                        s.log.ifBlank { "لا توجد أحداث مسجلة بعد." },
                        Modifier.padding(12.dp),
                        style = AppType.Label.copy(textDirection = TextDirection.Ltr),
                        color = p.sub
                    )
                }
            }
        }
    }

    if (showSuggestions) {
        WifiSuggestionsSheet(
            data = data,
            shifts = shifts,
            showRemote = appPrefs.featureRemote,
            showCredit = appPrefs.featureCredit,
            showBreak = appPrefs.featureBreak,
            onDataChanged = {
                onDataChanged()
                reloadLocal()
            },
            onDismiss = { showSuggestions = false }
        )
    }
}
