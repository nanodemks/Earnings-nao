package az.pdr.earning

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    appPrefs: AppPrefs,
    securityPrefs: SecurityPrefs,
    data: Snapshot?,
    probeScreen: ProbeScreen,
    onWork: () -> Unit,
    onFeatures: () -> Unit,
    onItems: () -> Unit,
    onAppearance: () -> Unit,
    onWidgets: () -> Unit,
    onSecurity: () -> Unit,
    onData: () -> Unit,
    onDiagnostics: () -> Unit,
    onAbout: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val wgCfg = androidx.compose.runtime.remember(context) { WidgetPrefs(context).loadConfig() }
    val currentCurrency = data?.currency ?: "DH"
    val currentRate = data?.defaultRate ?: 10
    val trashCount = (data?.records?.count { it.deletedAt > 0 } ?: 0) + (data?.jobs?.count { it.deletedAt > 0 } ?: 0)
    val backupOverdue = appPrefs.isManualBackupOverdue(data)
    val hasBackupError = appPrefs.lastBackupError.isNotBlank()

    val accentSummary = when (appPrefs.accentMode) {
        AccentMode.WARM_PAPER -> "ورق دافئ"
        AccentMode.DYNAMIC -> "Material You"
        AccentMode.PALETTE -> AppColorPalette.paletteIndexForHex(appPrefs.accentColorHex)
            ?.let { AppColorPalette.NAMES[it] } ?: ltr(appPrefs.accentColorHex)
        AccentMode.CUSTOM -> "مخصص (${ltr(appPrefs.accentColorHex)})"
    }

    val featuresSummary = "${appPrefs.enabledFeaturesCount()} من 6 ميزات مفعّلة"

    val itemsSummary = buildList {
        if (appPrefs.itemsSuggestionsEnabled) add("اقتراحات (${appPrefs.itemsSuggestionsLimit})")
        else add("الاقتراحات متوقفة")
        if (appPrefs.itemsLastPriceHint) add("تلميح آخر مرة")
    }.joinToString(" · ")

    val appearanceSummary = "$accentSummary · ${appPrefs.themeMode.label} · ${ltr("${appPrefs.fontScalePct}%")}"
    val widgetsSummary = buildList {
        add(if (wgCfg.workEnabled) "الودجت مفعّل" else "الودجت معطّل")
        add(if (wgCfg.liveNotificationEnabled) "العدّاد الدائم مفعّل" else "العدّاد متوقف")
    }.joinToString(" · ")

    val securitySummary = when {
        securityPrefs.hasPin && securityPrefs.biometricEnabled -> "قفل PIN والبصمة مفعّلان"
        securityPrefs.hasPin -> "قفل PIN مفعّل"
        else -> "غير مفعّل"
    }

    val dataSummary = when {
        hasBackupError -> "تنبيه: فشلت آخر نسخة احتياطية"
        backupOverdue -> "مرّ أكثر من 7 أيام دون نسخة يدوية"
        trashCount > 0 -> "السلة: $trashCount عنصر"
        appPrefs.backupTreeName.isNotBlank() -> "مجلد: ${appPrefs.backupTreeName}"
        else -> "النسخ الاحتياطي والاستيراد والتصدير"
    }

    val wifiTracking = androidx.compose.runtime.remember(context) { Probe.isTrackingEnabled(context) }
    val wifiPending = androidx.compose.runtime.remember(context, probeScreen) {
        if (!wifiTracking || probeScreen.works == 0) 0
        else WifiLogic.pendingCount(
            sessions = Probe.sessions(context),
            workIds = Probe.workIds(context),
            doneKeys = Probe.doneKeys(context),
            skippedKeys = Probe.skippedKeys(context),
            nowMs = System.currentTimeMillis()
        )
    }
    val wifiSummary = when {
        !wifiTracking -> "متوقف"
        probeScreen.atWork -> "متصل بشبكة العمل · ${probeScreen.works} محفوظة"
        wifiPending > 0 -> "${probeScreen.works} محفوظة · $wifiPending اقتراح بانتظار المراجعة"
        probeScreen.works > 0 -> "${probeScreen.works} شبكة عمل محفوظة"
        else -> "لا توجد شبكات عمل محفوظة"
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
        SettingsTopBar(title = "الإعدادات", backTag = "settings_back_button", onBack = onBack)

        SettingsCard("التخصيص والعمل") {
            SettingsRow(
                icon = IconPaths.Briefcase,
                title = "العمل",
                subtitle = "${ltr("$currentRate $currentCurrency")}/س · تنبيه الخروج ${appPrefs.alertHours} ساعة",
                badge = null,
                tag = "open_work_settings",
                onClick = onWork
            )
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.Sliders,
                title = "الميزات",
                subtitle = featuresSummary,
                badge = null,
                tag = "open_features_settings",
                onClick = onFeatures
            )
            if (appPrefs.featureItems) {
                HorizontalDivider(color = p.line)
                SettingsRow(
                    icon = IconPaths.Tag,
                    title = "العناصر",
                    subtitle = itemsSummary,
                    badge = null,
                    tag = "open_items_settings",
                    onClick = onItems
                )
            }
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.Palette,
                title = "المظهر",
                subtitle = appearanceSummary,
                badge = null,
                tag = "open_appearance_settings",
                onClick = onAppearance
            )
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.Bell,
                title = "الودجت والإشعارات",
                subtitle = widgetsSummary,
                badge = null,
                tag = "open_widgets_settings",
                onClick = onWidgets
            )
        }

        SettingsCard("الأمان والبيانات") {
            SettingsRow(
                icon = IconPaths.Shield,
                title = "الأمان",
                subtitle = securitySummary,
                badge = null,
                tag = "open_security_button",
                onClick = onSecurity
            )
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.Save,
                title = "البيانات",
                subtitle = dataSummary,
                badge = when {
                    hasBackupError || backupOverdue -> "!"
                    trashCount > 0 -> trashCount.toString()
                    else -> null
                },
                tag = "open_data_settings",
                onClick = onData
            )
            HorizontalDivider(color = p.line)
            SettingsRow(
                icon = IconPaths.Wifi,
                title = "الواي فاي",
                subtitle = wifiSummary,
                badge = null,
                tag = "open_diagnostics_button",
                onClick = onDiagnostics
            )
        }

        SettingsCard("عن التطبيق") {
            SettingsRow(
                icon = IconPaths.Info,
                title = "حول",
                subtitle = "earning · ${ltr("v${BuildConfig.VERSION_NAME}")}",
                badge = null,
                tag = "open_about_settings",
                onClick = onAbout
            )
        }
    }
}

@Composable
internal fun SettingsTopBar(
    title: String,
    backTag: String,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .semantics { contentDescription = "رجوع" }
                .testTag(backTag)
        ) {
            Glyph(IconPaths.Back, color = p.ink)
        }
        Text(title, style = AppType.Title, color = p.ink)
    }
}

@Composable
internal fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            style = AppType.Label.copy(fontWeight = FontWeight.Bold),
            color = p.sub,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Surface(
            modifier = Modifier.fillMaxWidth().appAnimateContentSize(),
            shape = RoundedCornerShape(AppLayout.CardRadius),
            color = p.card,
            contentColor = p.ink,
            border = BorderStroke(1.dp, p.line)
        ) {
            Column(
                Modifier.padding(AppLayout.CardPad),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content
            )
        }
    }
}

@Composable
internal fun SettingsRow(
    icon: String,
    title: String,
    subtitle: String,
    badge: String?,
    tag: String,
    onClick: () -> Unit
) {
    val p = LocalPalette.current
    val haptic = rememberLightHaptic()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable {
                haptic()
                onClick()
            }
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier
                .size(40.dp)
                .background(p.accentSoft, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            Glyph(icon, size = 20.dp, color = p.accentText)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
            Text(subtitle, style = AppType.Label, color = p.sub)
        }
        if (badge != null) {
            Surface(shape = RoundedCornerShape(10.dp), color = p.warn, contentColor = p.warnInk) {
                Text(
                    ltr(badge),
                    Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    style = AppType.Numeral.copy(fontSize = AppType.Label.fontSize)
                )
            }
        }
        Glyph(IconPaths.ChevronStart, size = 18.dp, color = p.sub)
    }
}

@Composable
internal fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    val p = LocalPalette.current
    val haptic = rememberLightHaptic()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable {
                haptic()
                onCheckedChange(!checked)
            }
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
            Text(subtitle, style = AppType.Label, color = p.sub)
        }
        Switch(
            checked = checked,
            onCheckedChange = {
                haptic()
                onCheckedChange(it)
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = p.onAccent,
                checkedTrackColor = p.accent,
                uncheckedThumbColor = p.sub,
                uncheckedTrackColor = p.chip
            )
        )
    }
}
