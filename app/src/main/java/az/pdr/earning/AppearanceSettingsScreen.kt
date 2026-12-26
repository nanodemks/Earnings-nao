package az.pdr.earning

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AppearanceSettingsScreen(
    modifier: Modifier = Modifier,
    appPrefs: AppPrefs,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = rememberLightHaptic()

    var showCustomDialog by remember { mutableStateOf(false) }
    var hexDraft by remember(appPrefs.accentColorHex) { mutableStateOf(appPrefs.accentColorHex) }
    var fontError by remember { mutableStateOf("") }

    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        fontError = ""
        scope.launch {
            val res = withContext(Dispatchers.IO) { appPrefs.importCustomFont(uri) }
            res.onSuccess { name ->
                haptic()
                Toast.makeText(context, "تم تفعيل الخط: $name", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                fontError = err.message ?: "تعذر تحميل ملف الخط"
                ErrorLog.record(context, "FontImport", err)
            }
        }
    }

    val activeIconIdx = appPrefs.activeIconIndex()
    val iconBgRes = remember(activeIconIdx) { wahajBgRes(activeIconIdx) }

    BackHandler(onBack = onBack)

    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppLayout.ScreenPadX, vertical = AppLayout.ScreenPadTop),
        verticalArrangement = Arrangement.spacedBy(AppLayout.CardGapY)
    ) {
        SettingsTopBar(title = "المظهر", backTag = "appearance_settings_back", onBack = onBack)

        // Live preview card on warm paper
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.line)
        ) {
            Row(
                Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, p.edge, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(iconBgRes),
                        contentDescription = "معاينة أيقونة التطبيق",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                    Image(
                        painter = painterResource(R.drawable.ic_wahaj_fg),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(1.22f),
                        contentScale = ContentScale.Crop
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("معاينة سريعة", style = AppType.Section, color = p.ink)
                    Text(
                        "125.00 DH · ورق دافئ مع إبراز اللون المختار",
                        style = AppType.Label.tabular(),
                        color = p.sub
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = p.accent,
                    contentColor = p.onAccent
                ) {
                    Text(
                        "+ عنصر",
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = AppType.Label.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }
        }

        SettingsCard("وضع العرض") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { mode ->
                    val selected = appPrefs.themeMode == mode
                    Surface(
                        onClick = {
                            haptic()
                            appPrefs.updateTheme(mode)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("theme_${mode.key}"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) p.accent else p.chip,
                        contentColor = if (selected) p.onAccent else p.ink
                    ) {
                        Box(Modifier.padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                            Text(
                                mode.label,
                                style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        SettingsCard("الألوان") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AccentMode.entries.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { mode ->
                            val selected = appPrefs.accentMode == mode
                            Surface(
                                onClick = {
                                    haptic()
                                    if (mode == AccentMode.CUSTOM) {
                                        hexDraft = appPrefs.accentColorHex
                                        showCustomDialog = true
                                    } else {
                                        appPrefs.updateAccent(mode)
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("accent_mode_${mode.key}"),
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) p.accent else p.chip,
                                contentColor = if (selected) p.onAccent else p.ink
                            ) {
                                Box(Modifier.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        mode.label,
                                        style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (appPrefs.accentMode == AccentMode.PALETTE || appPrefs.accentMode == AccentMode.CUSTOM) {
                HorizontalDivider(color = p.line)
                Text("اختر لوناً من الألوان الـ12", style = AppType.Label, color = p.sub)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppColorPalette.swatches.chunked(4).forEach { rowSwatches ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            rowSwatches.forEach { swatch ->
                                val col = Color(AppColorPalette.parseHexColor(swatch.appHex)!!)
                                val selected = appPrefs.accentMode == AccentMode.PALETTE &&
                                    appPrefs.accentColorHex.equals(swatch.appHex, ignoreCase = true)
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(if (selected) p.accentSoft else Color.Transparent)
                                        .clickable {
                                            haptic()
                                            appPrefs.updateAccent(AccentMode.PALETTE, swatch.appHex)
                                        }
                                        .semantics { contentDescription = swatch.name }
                                        .testTag("swatch_${swatch.index}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        Modifier
                                            .size(if (selected) 36.dp else 32.dp)
                                            .clip(CircleShape)
                                            .background(col)
                                            .border(
                                                width = if (selected) 2.5.dp else 1.dp,
                                                color = if (selected) p.ink else p.edge,
                                                shape = CircleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (selected) {
                                            Glyph(
                                                IconPaths.Check,
                                                size = 16.dp,
                                                color = Color(AppColorPalette.bestOnColor(col.toArgb()))
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (appPrefs.accentMode == AccentMode.CUSTOM) {
                Tap(
                    onClick = { hexDraft = appPrefs.accentColorHex; showCustomDialog = true },
                    color = p.chip,
                    modifier = Modifier.fillMaxWidth().testTag("edit_custom_color_button")
                ) {
                    Text("تعديل اللون المخصص (${ltr(appPrefs.accentColorHex)})", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                }
            }
        }

        SettingsCard("الخط وحجم النص") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("حجم الخط (فوق إعداد النظام)", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
                Text(ltr("${appPrefs.fontScalePct}%"), style = AppType.Numeral, color = p.accentText)
            }
            var fontDraftPct by remember(appPrefs.fontScalePct) { mutableIntStateOf(appPrefs.fontScalePct) }
            Slider(
                value = fontDraftPct.toFloat(),
                onValueChange = { fontDraftPct = Math.round(it / 5f) * 5 },
                onValueChangeFinished = { appPrefs.updateFontScale(fontDraftPct) },
                valueRange = FontScaleUtils.MIN_PCT.toFloat()..FontScaleUtils.MAX_PCT.toFloat(),
                steps = (FontScaleUtils.MAX_PCT - FontScaleUtils.MIN_PCT) / 5 - 1,
                colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent),
                modifier = Modifier.testTag("font_scale_slider")
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(ltr("${FontScaleUtils.MIN_PCT}%"), style = AppType.Label.tabular(), color = p.sub)
                TextButton(
                    onClick = {
                        haptic()
                        appPrefs.updateFontScale(FontScaleUtils.DEFAULT_PCT)
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("إعادة لـ 100%", style = AppType.Label, color = p.accentText)
                }
                Text(ltr("${FontScaleUtils.MAX_PCT}%"), style = AppType.Label.tabular(), color = p.sub)
            }

            HorizontalDivider(color = p.line)

            Text(
                if (appPrefs.customFontName.isBlank()) "الخط الحالي: IBM Plex Sans Arabic (الافتراضي)"
                else "الخط المخصص: ${appPrefs.customFontName}",
                style = AppType.Body,
                color = p.ink
            )
            if (fontError.isNotEmpty()) {
                Text(fontError, style = AppType.Label, color = p.red)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tap(
                    onClick = { fontPicker.launch(arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-opentype", "*/*")) },
                    color = p.chip,
                    modifier = Modifier.weight(1f).testTag("pick_custom_font_button")
                ) {
                    Text("اختيار خط (.ttf/.otf)", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                }
                if (appPrefs.customFontName.isNotBlank()) {
                    Tap(
                        onClick = {
                            haptic()
                            appPrefs.clearCustomFont()
                            fontError = ""
                        },
                        color = p.card,
                        ink = p.red,
                        modifier = Modifier.testTag("reset_custom_font_button")
                    ) {
                        Text("الافتراضي", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
        }

        SettingsCard("الأيقونة التكيفية («وهج»)") {
            SettingsToggleRow(
                title = "لون الأيقونة يتبع لون التطبيق",
                subtitle = if (appPrefs.accentMode == AccentMode.DYNAMIC) {
                    "ألوان Material You تظهر تلقائياً عبر أيقونات النظام الموحدة"
                } else {
                    "يتحول رمز التطبيق لأقرب لون من الألوان الـ12 تلقائياً"
                },
                checked = appPrefs.iconFollowsColor,
                tag = "toggle_icon_follow",
                onCheckedChange = appPrefs::updateIconFollowsColor
            )
        }

        SettingsCard("الحركات والاهتزاز") {
            Text("مستوى الحركة", style = AppType.Label, color = p.sub)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MotionLevel.entries.forEach { level ->
                    val selected = appPrefs.motionLevel == level
                    Surface(
                        onClick = {
                            haptic()
                            appPrefs.updateMotionLevel(level)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("motion_${level.code}"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) p.accent else p.chip,
                        contentColor = if (selected) p.onAccent else p.ink
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                level.label,
                                style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            Text(
                when (appPrefs.motionLevel) {
                    MotionLevel.FULL -> "انتقالات كاملة باتجاه عربي مع نوابض وحركة أرقام."
                    MotionLevel.SUBTLE -> "حركة هادئة وقصيرة وسريعة دون تكبير أو نوابض."
                    MotionLevel.OFF -> "انتقالات فورية دون أي حركة."
                },
                style = AppType.Label,
                color = p.sub
            )

            HorizontalDivider(color = p.line)

            SettingsToggleRow(
                title = "الاهتزاز الخفيف",
                subtitle = "استجابة لمسية لطيفة عند الأزرار والإجراءات الرئيسية",
                checked = appPrefs.hapticsEnabled,
                tag = "toggle_haptics",
                onCheckedChange = appPrefs::updateHapticsEnabled
            )
        }
    }

    if (showCustomDialog) {
        val parsed = AppColorPalette.parseHexColor(hexDraft)
        val previewColor = Color(parsed ?: AppColorPalette.parseHexColor(AppColorPalette.DEFAULT_HEX)!!)
        AlertDialog(
            onDismissRequest = { showCustomDialog = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("لون مخصص", style = AppType.Section) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    var r by remember(showCustomDialog) { mutableFloatStateOf(((parsed ?: 0xFF2C6E69.toInt()) ushr 16 and 0xFF).toFloat()) }
                    var g by remember(showCustomDialog) { mutableFloatStateOf(((parsed ?: 0xFF2C6E69.toInt()) ushr 8 and 0xFF).toFloat()) }
                    var b by remember(showCustomDialog) { mutableFloatStateOf(((parsed ?: 0xFF2C6E69.toInt()) and 0xFF).toFloat()) }
                    fun updateFromRgb() {
                        val argb = (0xFF shl 24) or (r.toInt() shl 16) or (g.toInt() shl 8) or b.toInt()
                        hexDraft = AppColorPalette.formatHexColor(argb)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(previewColor)
                                .border(1.dp, p.edge, RoundedCornerShape(14.dp))
                        )
                        Column {
                            Text("أقرب أيقونة «وهج»:", style = AppType.Label, color = p.sub)
                            val nearIdx = AppColorPalette.nearestIconIndex(previewColor.toArgb())
                            Text(AppColorPalette.NAMES[nearIdx], style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
                        }
                    }
                    OutlinedTextField(
                        value = hexDraft,
                        onValueChange = { raw ->
                            hexDraft = raw.take(7)
                            AppColorPalette.parseHexColor(raw)?.let { c ->
                                r = ((c ushr 16) and 0xFF).toFloat()
                                g = ((c ushr 8) and 0xFF).toFloat()
                                b = (c and 0xFF).toFloat()
                            }
                        },
                        singleLine = true,
                        label = { Text("رمز اللون (HEX)") },
                        placeholder = { Text("#2C6E69") },
                        isError = parsed == null,
                        supportingText = if (parsed == null) { { Text("مثال: #2C6E69", color = p.red) } } else null,
                        modifier = Modifier.fillMaxWidth().testTag("custom_hex_input")
                    )
                    Text("أحمر: ${r.toInt()}", style = AppType.Label.tabular(), color = p.sub)
                    Slider(value = r, onValueChange = { r = it; updateFromRgb() }, valueRange = 0f..255f)
                    Text("أخضر: ${g.toInt()}", style = AppType.Label.tabular(), color = p.sub)
                    Slider(value = g, onValueChange = { g = it; updateFromRgb() }, valueRange = 0f..255f)
                    Text("أزرق: ${b.toInt()}", style = AppType.Label.tabular(), color = p.sub)
                    Slider(value = b, onValueChange = { b = it; updateFromRgb() }, valueRange = 0f..255f)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (parsed != null) {
                            haptic()
                            appPrefs.updateAccent(AccentMode.CUSTOM, AppColorPalette.formatHexColor(parsed))
                            showCustomDialog = false
                        }
                    },
                    enabled = parsed != null,
                    modifier = Modifier.testTag("save_custom_color_button")
                ) { Text("حفظ", color = p.money, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDialog = false }) { Text("إلغاء", color = p.sub) }
            }
        )
    }
}

private fun wahajBgRes(index: Int): Int = when (index.coerceIn(0, 11)) {
    0 -> R.drawable.ic_b0_bg
    1 -> R.drawable.ic_b1_bg
    2 -> R.drawable.ic_b2_bg
    3 -> R.drawable.ic_b3_bg
    4 -> R.drawable.ic_b4_bg
    5 -> R.drawable.ic_b5_bg
    6 -> R.drawable.ic_b6_bg
    7 -> R.drawable.ic_b7_bg
    8 -> R.drawable.ic_b8_bg
    9 -> R.drawable.ic_b9_bg
    10 -> R.drawable.ic_b10_bg
    else -> R.drawable.ic_b11_bg
}
