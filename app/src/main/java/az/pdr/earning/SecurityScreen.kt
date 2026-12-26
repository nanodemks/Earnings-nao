package az.pdr.earning

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil

@Composable
fun SecurityScreen(
    modifier: Modifier = Modifier,
    securityPrefs: SecurityPrefs,
    onSecurityChanged: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bioAvailable = remember { BiometricHelper.canAuthenticate(context) }

    var showPinDialog by remember { mutableStateOf(false) }
    var showRemoveDialog by remember { mutableStateOf(false) }
    var oldPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var targetLen by remember { mutableIntStateOf(4) }
    var pinError by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppLayout.ScreenPadX, vertical = AppLayout.ScreenPadTop),
        verticalArrangement = Arrangement.spacedBy(AppLayout.CardGapY)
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
                    .testTag("security_back_button")
            ) {
                Glyph(IconPaths.Back, color = p.ink)
            }
            Text("الأمان والخصوصية", style = AppType.Title, color = p.ink)
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.line)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Glyph(IconPaths.Lock, size = 20.dp, color = p.ink)
                    Column(Modifier.weight(1f)) {
                        Text("قفل التطبيق برمز PIN", style = AppType.Section, color = p.ink)
                        Text(
                            if (securityPrefs.hasPin) "مفعّل (${ltr("${securityPrefs.pinLength}")} أرقام)"
                            else "غير مفعّل",
                            style = AppType.Label,
                            color = if (securityPrefs.hasPin) p.money else p.sub
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tap(
                        onClick = {
                            oldPin = ""
                            newPin = ""
                            confirmPin = ""
                            pinError = ""
                            targetLen = if (securityPrefs.hasPin) securityPrefs.pinLength else 4
                            showPinDialog = true
                        },
                        color = p.green,
                        ink = p.onGreen,
                        modifier = Modifier.weight(1f).testTag("security_set_pin_button")
                    ) {
                        Text(
                            if (securityPrefs.hasPin) "تغيير رمز PIN" else "تفعيل رمز PIN",
                            style = AppType.Body.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                    if (securityPrefs.hasPin) {
                        Tap(
                            onClick = {
                                oldPin = ""
                                pinError = ""
                                showRemoveDialog = true
                            },
                            color = p.card,
                            ink = p.red,
                            modifier = Modifier.testTag("security_remove_pin_button")
                        ) {
                            Text("إزالة", style = AppType.Body.copy(fontWeight = FontWeight.Bold))
                        }
                    }
                }

                if (securityPrefs.hasPin) {
                    HorizontalDivider(color = p.line)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clickable(enabled = bioAvailable) {
                                securityPrefs.updateBiometricEnabled(!securityPrefs.biometricEnabled)
                            }
                            .testTag("security_bio_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Glyph(IconPaths.Fingerprint, size = 20.dp, color = if (bioAvailable) p.ink else p.disabledInk)
                        Column(Modifier.weight(1f)) {
                            Text("الفتح بالبصمة", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
                            Text(
                                if (bioAvailable) "استخدام بصمة الجهاز بجانب الرمز"
                                else "لا توجد بصمة مفعّلة على هذا الجهاز",
                                style = AppType.Label,
                                color = p.sub
                            )
                        }
                        Switch(
                            checked = securityPrefs.biometricEnabled && bioAvailable,
                            enabled = bioAvailable,
                            onCheckedChange = { securityPrefs.updateBiometricEnabled(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = p.onGreen,
                                checkedTrackColor = p.green,
                                uncheckedThumbColor = p.sub,
                                uncheckedTrackColor = p.chip
                            )
                        )
                    }

                    HorizontalDivider(color = p.line)
                    Text("مهلة القفل التلقائي", style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.sub)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            0 to "فوري",
                            30 to "30 ث",
                            60 to "دقيقة",
                            300 to "5 د"
                        ).forEach { (sec, label) ->
                            val selected = securityPrefs.lockAfterSeconds == sec
                            Surface(
                                onClick = { securityPrefs.updateLockAfterSeconds(sec) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("lock_timeout_$sec"),
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) p.ink else p.chip,
                                contentColor = if (selected) p.bg else p.ink
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                                    Text(
                                        label,
                                        style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.line)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        securityPrefs.updateHideRecents(!securityPrefs.hideRecents)
                        onSecurityChanged()
                    }
                    .padding(16.dp)
                    .heightIn(min = 52.dp)
                    .testTag("security_hide_recents_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Glyph(IconPaths.Shield, size = 20.dp, color = p.ink)
                Column(Modifier.weight(1f)) {
                    Text("إخفاء الأرقام في التطبيقات الأخيرة", style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
                    Text("يخفي معاينة الشاشة في قائمة التطبيقات ويمنع لقطات الشاشة", style = AppType.Label, color = p.sub)
                }
                Switch(
                    checked = securityPrefs.hideRecents,
                    onCheckedChange = {
                        securityPrefs.updateHideRecents(it)
                        onSecurityChanged()
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = p.onGreen,
                        checkedTrackColor = p.green,
                        uncheckedThumbColor = p.sub,
                        uncheckedTrackColor = p.chip
                    )
                )
            }
        }

        Text(
            "ملاحظة: رمز PIN يُحفظ كبصمة مشفّرة (PBKDF2 بملح عشوائي) ولا يدخل داخل ملفات النسخ الاحتياطي.",
            style = AppType.Label,
            color = p.sub,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }

    if (showPinDialog) {
        AlertDialog(
            onDismissRequest = { if (!busy) showPinDialog = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text(if (securityPrefs.hasPin) "تغيير رمز PIN" else "تفعيل رمز PIN", style = AppType.Section) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (securityPrefs.hasPin) {
                        OutlinedTextField(
                            value = oldPin,
                            onValueChange = { oldPin = it.filter(Char::isDigit).take(6); pinError = "" },
                            label = { Text("الرمز الحالي") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            modifier = Modifier.fillMaxWidth().testTag("security_old_pin_input")
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(4, 6).forEach { len ->
                            val selected = targetLen == len
                            Surface(
                                onClick = {
                                    targetLen = len
                                    newPin = ""
                                    confirmPin = ""
                                    pinError = ""
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) p.ink else p.chip,
                                contentColor = if (selected) p.bg else p.ink
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("${ltr("$len")} أرقام", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = newPin,
                        onValueChange = { newPin = it.filter(Char::isDigit).take(targetLen); pinError = "" },
                        label = { Text("الرمز الجديد (${ltr("$targetLen")} أرقام)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth().testTag("security_new_pin_input")
                    )
                    OutlinedTextField(
                        value = confirmPin,
                        onValueChange = { confirmPin = it.filter(Char::isDigit).take(targetLen); pinError = "" },
                        label = { Text("تأكيد الرمز الجديد") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth().testTag("security_confirm_pin_input")
                    )
                    if (pinError.isNotEmpty()) {
                        Text(pinError, style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.red)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    modifier = Modifier.testTag("security_save_pin_confirm"),
                    onClick = {
                        val remainMs = securityPrefs.pinLockUntilMs - System.currentTimeMillis()
                        when {
                            securityPrefs.hasPin && remainMs > 0L -> {
                                val sec = ceil(remainMs / 1000.0).toInt()
                                pinError = "محاولات كثيرة. انتظر ${ltr("$sec")} ثانية"
                            }
                            newPin.length != targetLen -> pinError = "أدخل $targetLen أرقام بالضبط"
                            newPin != confirmPin -> pinError = "الرمزان غير متطابقين"
                            else -> {
                                busy = true
                                val old = oldPin
                                val next = newPin
                                scope.launch {
                                    val oldOk = !securityPrefs.hasPin || withContext(Dispatchers.Default) {
                                        PinCrypto.verify(old, securityPrefs.pinHash)
                                    }
                                    if (!oldOk) {
                                        val wait = securityPrefs.recordPinFailure()
                                        busy = false
                                        pinError = if (wait > 0) {
                                            "5 محاولات خاطئة. انتظر ${ltr("$wait")} ثانية"
                                        } else {
                                            "الرمز الحالي غير صحيح"
                                        }
                                    } else {
                                        securityPrefs.resetPinFailures()
                                        val hash = withContext(Dispatchers.Default) { PinCrypto.hash(next) }
                                        securityPrefs.savePinHash(hash)
                                        val enabledRecentsGuard = !securityPrefs.hideRecents
                                        if (enabledRecentsGuard) {
                                            securityPrefs.updateHideRecents(true)
                                        }
                                        busy = false
                                        showPinDialog = false
                                        onSecurityChanged()
                                        val msg = if (enabledRecentsGuard) {
                                            "تم حفظ رمز PIN وتفعيل إخفاء الشاشة"
                                        } else {
                                            "تم حفظ رمز PIN"
                                        }
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                    }
                ) { Text(if (busy) "جارٍ الحفظ…" else "حفظ الرمز", color = p.money, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showPinDialog = false }) { Text("إلغاء", color = p.sub) }
            }
        )
    }

    if (showRemoveDialog) {
        AlertDialog(
            onDismissRequest = { if (!busy) showRemoveDialog = false },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("إزالة رمز PIN؟", style = AppType.Section) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("أدخل الرمز الحالي لتأكيد تعطيل قفل التطبيق والبصمة.", style = AppType.Label, color = p.sub)
                    OutlinedTextField(
                        value = oldPin,
                        onValueChange = { oldPin = it.filter(Char::isDigit).take(6); pinError = "" },
                        label = { Text("الرمز الحالي") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth().testTag("security_remove_pin_input")
                    )
                    if (pinError.isNotEmpty()) {
                        Text(pinError, style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.red)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    modifier = Modifier.testTag("security_remove_pin_confirm"),
                    onClick = {
                        val remainMs = securityPrefs.pinLockUntilMs - System.currentTimeMillis()
                        if (remainMs > 0L) {
                            val sec = ceil(remainMs / 1000.0).toInt()
                            pinError = "محاولات كثيرة. انتظر ${ltr("$sec")} ثانية"
                            return@TextButton
                        }
                        busy = true
                        val old = oldPin
                        scope.launch {
                            val ok = withContext(Dispatchers.Default) {
                                PinCrypto.verify(old, securityPrefs.pinHash)
                            }
                            busy = false
                            if (!ok) {
                                val wait = securityPrefs.recordPinFailure()
                                pinError = if (wait > 0) {
                                    "5 محاولات خاطئة. انتظر ${ltr("$wait")} ثانية"
                                } else {
                                    "الرمز غير صحيح"
                                }
                            } else {
                                securityPrefs.resetPinFailures()
                                securityPrefs.removePin()
                                showRemoveDialog = false
                                onSecurityChanged()
                                Toast.makeText(context, "تمت إزالة رمز PIN", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                ) { Text("إزالة القفل", color = p.red, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showRemoveDialog = false }) { Text("إلغاء", color = p.sub) }
            }
        )
    }
}
