package az.pdr.earning

import android.Manifest
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun WidgetsSettingsScreen(
    modifier: Modifier = Modifier,
    appPrefs: AppPrefs,
    data: Snapshot?,
    shifts: ShiftState,
    onOpenWorkSettings: () -> Unit,
    onOpenAppearance: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val widgetPrefs = remember(context) { WidgetPrefs(context) }
    var config by remember { mutableStateOf(widgetPrefs.loadConfig()) }
    var notifGranted by remember { mutableStateOf(ShiftNotificationManager.hasPermission(context)) }
    var promotedAllowed by remember { mutableStateOf(ShiftNotificationManager.canPostPromoted(context)) }
    // Interactive preview state: 0=idle, 1=arm in, 2=open, 3=arm out
    var previewPhase by remember { mutableIntStateOf(if (shifts.shift != null) 2 else 0) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                notifGranted = ShiftNotificationManager.hasPermission(context)
                promotedAllowed = ShiftNotificationManager.canPostPromoted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifGranted = granted
        if (granted) {
            WidgetUpdater.syncFromRoom(context)
            Toast.makeText(context, "فُعّلت إشعارات الوردية", Toast.LENGTH_SHORT).show()
        }
    }

    fun updateConfig(transform: (WidgetConfig) -> WidgetConfig) {
        val next = transform(config)
        config = next
        widgetPrefs.saveConfig(next)
        WidgetUpdater.syncFromRoom(context)
    }

    fun pinWidget(providerClass: Class<*>, label: String) {
        val mgr = AppWidgetManager.getInstance(context)
        if (mgr == null || !mgr.isRequestPinAppWidgetSupported) {
            Toast.makeText(context, "أضف «$label» بالضغط المطوّل على الشاشة الرئيسية", Toast.LENGTH_LONG).show()
            return
        }
        val ok = runCatching {
            mgr.requestPinAppWidget(ComponentName(context, providerClass), null, null)
        }.getOrDefault(false)
        if (!ok) {
            Toast.makeText(context, "أضف «$label» من قائمة الودجت في الشاشة الرئيسية", Toast.LENGTH_LONG).show()
        }
    }

    val dueCents = remember(data) { data?.let { Backup.summarize(it).due } ?: 0L }
    val currency = data?.currency ?: "DH"
    val dueText = WidgetLogic.formatDueText(dueCents, currency, appPrefs.hideDueAmount)

    BackHandler(onBack = onBack)

    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppLayout.ScreenPadX, vertical = AppLayout.ScreenPadTop),
        verticalArrangement = Arrangement.spacedBy(AppLayout.CardGapY)
    ) {
        SettingsTopBar(
            title = "الودجت والإشعارات",
            backTag = "widgets_settings_back",
            onBack = onBack
        )

        // Live preview card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.line)
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("معاينة حية", style = AppType.Section, color = p.ink)
                    Text(
                        "اضغط لتجربة التأكيد",
                        style = AppType.Label,
                        color = p.sub
                    )
                }

                // Simulated wallpaper backdrop so transparent/glass previews read authentically
                val wallpaperBg = if (isSystemInDarkTheme()) Color(0xFF1A2226) else Color(0xFF8DA09E)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(wallpaperBg)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        WidgetWorkPreview(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 76.dp),
                            config = config,
                            open = previewPhase == 2 || previewPhase == 3,
                            armed = previewPhase == 1 || previewPhase == 3,
                            accentArgb = p.accent.toArgb(),
                            onClick = { previewPhase = (previewPhase + 1) % 4 }
                        )
                        WidgetTotalPreview(
                            modifier = Modifier
                                .weight(1.45f)
                                .heightIn(min = 76.dp),
                            config = config,
                            dueText = dueText,
                            open = previewPhase == 2 || previewPhase == 3
                        )
                    }
                    WidgetComboPreview(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp),
                        config = config,
                        open = previewPhase == 2 || previewPhase == 3,
                        armed = previewPhase == 1 || previewPhase == 3,
                        itemsEnabled = appPrefs.featureItems,
                        accentArgb = p.accent.toArgb(),
                        onWorkClick = { previewPhase = (previewPhase + 1) % 4 }
                    )
                }
            }
        }

        if (!notifGranted) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = p.warn,
                contentColor = p.warnInk
            ) {
                Column(
                    Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Glyph(IconPaths.Bell, size = 18.dp, color = p.warnInk)
                        Text("إذن الإشعارات غير مفعّل", style = AppType.Section, color = p.warnInk)
                    }
                    Text(
                        "نحتاج إذن الإشعارات لإظهار عدّاد الوردية الجارية وتنبيه نسيان تسجيل الخروج.",
                        style = AppType.Body,
                        color = p.warnInk
                    )
                    Tap(
                        onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                        color = p.card,
                        ink = p.ink,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("widget_grant_notif_button")
                    ) {
                        Text("تفعيل الإشعارات", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
        }

        SettingsCard("إشعارات الوردية") {
            SettingsToggleRow(
                title = "عدّاد الوردية الموحّد",
                subtitle = "إشعار واحد يجمع الواي فاي وعدّاد الوردية مع Live Update",
                checked = config.liveNotificationEnabled,
                tag = "toggle_live_notif",
                onCheckedChange = { checked ->
                    updateConfig { it.copy(liveNotificationEnabled = checked) }
                    if (checked && !notifGranted) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            )
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.Bell,
                title = "شريحة Live Update",
                subtitle = if (promotedAllowed) {
                    "مفعّلة — تظهر شريحة العدّاد في شريط الحالة أثناء الوردية"
                } else {
                    "اضغط لفتح إعدادات السماح بالتحديثات المباشرة في النظام"
                },
                badge = if (promotedAllowed) "مفعّلة" else "إعداد",
                tag = "open_live_update_settings",
                onClick = {
                    val opened = ShiftNotificationManager.openPromotionSettings(context)
                    if (!opened) {
                        Toast.makeText(
                            context,
                            "افتح إعدادات التطبيق ← الإشعارات لتفعيل التحديثات المباشرة",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            )
            HorizontalDivider(color = p.line)
            SettingsToggleRow(
                title = "تنبيه نسيان الخروج",
                subtitle = "تذكير تلقائي بعد مرور ${appPrefs.alertHours} ساعة على الدخول",
                checked = config.overdueAlertEnabled,
                tag = "toggle_overdue_alert",
                onCheckedChange = { checked ->
                    updateConfig { it.copy(overdueAlertEnabled = checked) }
                    if (checked && !notifGranted) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            )
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.Briefcase,
                title = "تعديل مدة التنبيه",
                subtitle = "الحالية: ${appPrefs.alertHours} ساعة في إعدادات العمل",
                badge = null,
                tag = "open_alert_hours_from_widgets",
                onClick = onOpenWorkSettings
            )
        }

        SettingsCard("تفعيل الودجات") {
            SettingsToggleRow(
                title = "تشغيل ودجت الدخول",
                subtitle = "يشمل تأكيد الضغطتين للدخول والخروج معاً",
                checked = config.workEnabled,
                tag = "toggle_widget_work",
                onCheckedChange = { checked ->
                    updateConfig { it.copy(workEnabled = checked) }
                    if (!checked && shifts.shift != null) {
                        Toast.makeText(
                            context,
                            "الودجت معطّل. دخولك الجاري محفوظ، اخرج من التطبيق.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            )
            HorizontalDivider(color = p.line)
            SettingsToggleRow(
                title = "تشغيل ودجت المجموع",
                subtitle = "يعرض المستحق الحالي ويحترم خيار الإخفاء",
                checked = config.totalEnabled,
                tag = "toggle_widget_total",
                onCheckedChange = { checked -> updateConfig { it.copy(totalEnabled = checked) } }
            )
            HorizontalDivider(color = p.line)
            SettingsToggleRow(
                title = "إظهار النصوص التوضيحية",
                subtitle = "عرض الكلمات تحت الأيقونات داخل الودجت",
                checked = config.showLabels,
                tag = "toggle_widget_labels",
                onCheckedChange = { checked -> updateConfig { it.copy(showLabels = checked) } }
            )
        }

        SettingsCard("مظهر الودجت") {
            WidgetChoiceRow(
                title = "الخلفية",
                options = WidgetBgStyle.entries.map { it.label },
                selectedIndex = WidgetBgStyle.entries.indexOf(config.bgStyle),
                tagPrefix = "wg_bg",
                onSelect = { idx -> updateConfig { it.copy(bgStyle = WidgetBgStyle.entries[idx]) } }
            )
            HorizontalDivider(color = p.line)
            WidgetChoiceRow(
                title = "لون الأيقونة والنص",
                options = WidgetFgStyle.entries.map { it.label },
                selectedIndex = WidgetFgStyle.entries.indexOf(config.fgStyle),
                tagPrefix = "wg_fg",
                onSelect = { idx -> updateConfig { it.copy(fgStyle = WidgetFgStyle.entries[idx]) } }
            )
            HorizontalDivider(color = p.line)
            WidgetChoiceRow(
                title = "شكل الأيقونات",
                options = WidgetIconStyle.entries.map { it.label },
                selectedIndex = WidgetIconStyle.entries.indexOf(config.iconStyle),
                tagPrefix = "wg_ic",
                onSelect = { idx -> updateConfig { it.copy(iconStyle = WidgetIconStyle.entries[idx]) } }
            )
        }

        SettingsCard("إضافة إلى الشاشة الرئيسية") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tap(
                    onClick = { pinWidget(WorkWidgetProvider::class.java, "دخول / خروج") },
                    color = p.chip,
                    ink = p.ink,
                    modifier = Modifier.weight(1f).testTag("pin_work_widget")
                ) {
                    Text("دخول / خروج", style = AppType.Label.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Tap(
                    onClick = { pinWidget(TotalWidgetProvider::class.java, "المجموع المستحق") },
                    color = p.chip,
                    ink = p.ink,
                    modifier = Modifier.weight(1f).testTag("pin_total_widget")
                ) {
                    Text("المجموع", style = AppType.Label.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tap(
                    onClick = { pinWidget(ItemWidgetProvider::class.java, "إضافة عنصر") },
                    color = p.chip,
                    ink = p.ink,
                    modifier = Modifier.weight(1f).testTag("pin_item_widget")
                ) {
                    Text("عنصر جديد", style = AppType.Label.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Tap(
                    onClick = { pinWidget(ComboWidgetProvider::class.java, "دخول وعنصر") },
                    color = p.chip,
                    ink = p.ink,
                    modifier = Modifier.weight(1f).testTag("pin_combo_widget")
                ) {
                    Text("المزدوج", style = AppType.Label.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        SettingsCard("زر الإعدادات السريعة") {
            SettingsRow(
                icon = IconPaths.Briefcase,
                title = "إضافة زر دخول / خروج للوحة العلوية",
                subtitle = "يعمل بضغطتين للتأكيد لكل من الدخول والخروج",
                badge = "إضافة",
                tag = "add_qs_tile_button",
                onClick = {
                    WorkTileService.requestAddTile(context) { result ->
                        val msg = when (result) {
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "أُضيف زر دخول / خروج إلى الإعدادات السريعة"
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "الزر مضاف بالفعل في الإعدادات السريعة"
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> "لم يُضف الزر — يمكنك إضافته يدوياً من اللوحة العلوية"
                            else -> "افتح لوحة الإعدادات السريعة ← تعديل وأضف زر دخول / خروج"
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }
            )
        }

        SettingsCard("الأيقونة والاختصارات") {
            SettingsRow(
                icon = IconPaths.Palette,
                title = "أيقونة «وهج» المتكيّفة",
                subtitle = if (appPrefs.iconFollowsColor) "تتبع لون التطبيق الحالي (مع دعم الأحادية)" else "لون ثابت — يمكنك تغييره من المظهر",
                badge = null,
                tag = "open_appearance_from_widgets",
                onClick = onOpenAppearance
            )
            Text(
                "الضغط المطوّل على الأيقونة يعرض: دخول · خروج${if (appPrefs.featureItems) " · عنصر جديد" else ""}.",
                style = AppType.Label,
                color = p.sub
            )
        }
    }
}

@Composable
private fun WidgetChoiceRow(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    tagPrefix: String,
    onSelect: (Int) -> Unit
) {
    val p = LocalPalette.current
    val haptic = rememberLightHaptic()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            options.forEachIndexed { idx, label ->
                val selected = idx == selectedIndex
                Surface(
                    onClick = {
                        haptic()
                        onSelect(idx)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("${tagPrefix}_$idx"),
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) p.accent else p.chip,
                    contentColor = if (selected) p.onAccent else p.ink,
                    border = if (selected) null else BorderStroke(1.dp, p.line)
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                        Text(
                            label,
                            style = AppType.Label.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun previewSurfaceColors(config: WidgetConfig): Triple<Color, Color, Color> {
    val dark = isSystemInDarkTheme()
    val bg = when (config.bgStyle) {
        WidgetBgStyle.AUTO -> if (dark) Color(0xFF24211E) else Color(0xFFF8F4ED)
        WidgetBgStyle.GLASS -> Color(0x661F1C18)
        WidgetBgStyle.DARK -> Color(0xEB1C1917)
        WidgetBgStyle.NONE -> Color.Transparent
    }
    val fg = when (config.fgStyle) {
        WidgetFgStyle.WHITE -> Color.White
        WidgetFgStyle.BLACK -> Color(0xFF1A1714)
        WidgetFgStyle.AUTO -> when (config.bgStyle) {
            WidgetBgStyle.DARK, WidgetBgStyle.GLASS -> Color(0xFFF5EFE6)
            WidgetBgStyle.NONE -> if (dark) Color.White else Color(0xFF1A1714)
            WidgetBgStyle.AUTO -> if (dark) Color(0xFFF3ECE1) else Color(0xFF1F1C18)
        }
    }
    val border = when (config.bgStyle) {
        WidgetBgStyle.AUTO -> if (dark) Color(0xFF3C362F) else Color(0xFFDFD6C9)
        WidgetBgStyle.GLASS -> Color(0x40FFFFFF)
        WidgetBgStyle.DARK -> Color(0x33FFFFFF)
        WidgetBgStyle.NONE -> Color.Transparent
    }
    return Triple(bg, fg, border)
}

@Composable
private fun WidgetWorkPreview(
    modifier: Modifier,
    config: WidgetConfig,
    open: Boolean,
    armed: Boolean,
    accentArgb: Int,
    onClick: () -> Unit
) {
    val (bg, baseFg, border) = previewSurfaceColors(config)
    val isHot = config.workEnabled && (armed || open)
    val innerBg = when {
        !isHot -> Color.Transparent
        armed -> Color(accentArgb)
        else -> Color(0xEBB83A32)
    }
    val fg = when {
        !config.workEnabled -> Color(0xFF8A837A)
        isHot -> Color(AppColorPalette.bestOnColor(innerBg.toArgb()))
        else -> baseFg
    }
    val glyph = when {
        armed -> WidgetGlyphKind.CHECK
        open -> WidgetGlyphKind.STOP
        else -> WidgetGlyphKind.PLAY
    }
    val bmp = remember(glyph, config.iconStyle, fg.toArgb()) {
        WidgetIcons.render(glyph, config.iconStyle, fg.toArgb(), 96).asImageBitmap()
    }
    Surface(
        modifier = modifier
            .clickable(onClick = onClick)
            .semantics { contentDescription = "معاينة ودجت الدخول والخروج" },
        shape = RoundedCornerShape(20.dp),
        color = bg,
        border = if (border == Color.Transparent) null else BorderStroke(1.dp, border)
    ) {
        Box(Modifier.padding(6.dp)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .background(innerBg, RoundedCornerShape(15.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (config.workEnabled) {
                    Image(bmp, contentDescription = null, modifier = Modifier.size(24.dp))
                }
                if (config.showLabels || !config.workEnabled) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        WidgetLogic.resolveActionLabel(open, armed, config.workEnabled),
                        style = AppType.Label.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp),
                        color = fg,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun WidgetTotalPreview(
    modifier: Modifier,
    config: WidgetConfig,
    dueText: String,
    open: Boolean
) {
    val p = LocalPalette.current
    val (bg, fg, border) = previewSurfaceColors(config)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = bg,
        border = if (border == Color.Transparent) null else BorderStroke(1.dp, border)
    ) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                if (config.totalEnabled) "المستحق الآن" else "ودجت المجموع",
                style = AppType.Label.copy(fontSize = 11.sp),
                color = fg.copy(alpha = 0.72f),
                maxLines = 1
            )
            Text(
                if (config.totalEnabled) ltr(dueText) else "معطّل",
                style = AppType.Numeral.copy(fontSize = 17.sp),
                color = if (config.totalEnabled) fg else Color(0xFF8A837A),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (config.totalEnabled && open) {
                Text(
                    "وردية جارية",
                    style = AppType.Label.copy(fontSize = 10.sp),
                    color = p.accent,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun WidgetComboPreview(
    modifier: Modifier,
    config: WidgetConfig,
    open: Boolean,
    armed: Boolean,
    itemsEnabled: Boolean,
    accentArgb: Int,
    onWorkClick: () -> Unit
) {
    val (bg, baseFg, border) = previewSurfaceColors(config)
    val isHot = config.workEnabled && (armed || open)
    val innerBg = when {
        !isHot -> Color.Transparent
        armed -> Color(accentArgb)
        else -> Color(0xEBB83A32)
    }
    val workFg = when {
        !config.workEnabled -> Color(0xFF8A837A)
        isHot -> Color(AppColorPalette.bestOnColor(innerBg.toArgb()))
        else -> baseFg
    }
    val itemFg = if (itemsEnabled) baseFg else Color(0xFF8A837A)
    val workGlyph = when {
        armed -> WidgetGlyphKind.CHECK
        open -> WidgetGlyphKind.STOP
        else -> WidgetGlyphKind.PLAY
    }
    val workBmp = remember(workGlyph, config.iconStyle, workFg.toArgb()) {
        WidgetIcons.render(workGlyph, config.iconStyle, workFg.toArgb(), 88).asImageBitmap()
    }
    val itemBmp = remember(config.iconStyle, itemFg.toArgb()) {
        WidgetIcons.render(WidgetGlyphKind.PLUS, config.iconStyle, itemFg.toArgb(), 88).asImageBitmap()
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = bg,
        border = if (border == Color.Transparent) null else BorderStroke(1.dp, border)
    ) {
        Row(
            Modifier.padding(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp)
                    .background(innerBg, RoundedCornerShape(14.dp))
                    .clickable(onClick = onWorkClick)
                    .padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (config.workEnabled) {
                    Image(workBmp, contentDescription = null, modifier = Modifier.size(22.dp))
                }
                if (config.showLabels || !config.workEnabled) {
                    Text(
                        WidgetLogic.resolveShortLabel(open, armed, config.workEnabled),
                        style = AppType.Label.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp),
                        color = workFg,
                        maxLines = 1
                    )
                }
            }
            Box(
                Modifier
                    .width(1.dp)
                    .height(34.dp)
                    .background(baseFg.copy(alpha = 0.25f))
            )
            Column(
                Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp)
                    .padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Image(itemBmp, contentDescription = null, modifier = Modifier.size(22.dp))
                if (config.showLabels) {
                    Text(
                        if (itemsEnabled) "عنصر جديد" else "معطّل",
                        style = AppType.Label.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp),
                        color = itemFg,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
