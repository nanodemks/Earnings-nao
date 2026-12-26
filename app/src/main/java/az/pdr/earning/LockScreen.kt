package az.pdr.earning

import android.os.CancellationSignal
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.roundToInt

@Composable
fun LockScreen(
    securityPrefs: SecurityPrefs,
    onUnlocked: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pinLen = securityPrefs.pinLength
    val bioReady = remember(securityPrefs.biometricEnabled) {
        securityPrefs.biometricEnabled && BiometricHelper.canAuthenticate(context)
    }

    var entered by remember { mutableStateOf("") }
    var verifying by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }
    var lockWaitSec by remember { mutableIntStateOf(0) }
    val shake = remember { Animatable(0f) }

    // Prevent bypassing the lock screen via Back gesture/button
    BackHandler(enabled = true) {}

    // Live lockout countdown
    LaunchedEffect(securityPrefs.pinLockUntilMs) {
        while (true) {
            val remainingMs = securityPrefs.pinLockUntilMs - System.currentTimeMillis()
            if (remainingMs <= 0L) {
                lockWaitSec = 0
                break
            }
            lockWaitSec = ceil(remainingMs / 1000.0).toInt()
            delay(500)
        }
    }

    var bioSignal by remember { mutableStateOf<CancellationSignal?>(null) }
    var bioAutoPrompted by rememberSaveable { mutableStateOf(false) }

    fun triggerBio() {
        if (!bioReady || lockWaitSec > 0) return
        bioSignal?.cancel()
        bioSignal = BiometricHelper.authenticate(
            context = context,
            onSuccess = {
                securityPrefs.resetPinFailures()
                onUnlocked()
            },
            onFailure = { msg ->
                if (!msg.isNullOrBlank()) errorMsg = msg
            }
        )
    }

    DisposableEffect(bioReady) {
        if (bioReady && !bioAutoPrompted && securityPrefs.pinLockUntilMs <= System.currentTimeMillis()) {
            bioAutoPrompted = true
            bioSignal = BiometricHelper.authenticate(
                context = context,
                onSuccess = {
                    securityPrefs.resetPinFailures()
                    onUnlocked()
                },
                onFailure = { msg ->
                    if (!msg.isNullOrBlank()) errorMsg = msg
                }
            )
        }
        onDispose { bioSignal?.cancel() }
    }

    fun checkPin(candidate: String) {
        verifying = true
        errorMsg = ""
        scope.launch {
            val ok = withContext(Dispatchers.Default) {
                PinCrypto.verify(candidate, securityPrefs.pinHash)
            }
            verifying = false
            if (ok) {
                securityPrefs.resetPinFailures()
                entered = ""
                onUnlocked()
            } else {
                val wait = securityPrefs.recordPinFailure()
                errorMsg = if (wait > 0) {
                    "5 محاولات خاطئة. انتظر ${ltr("$wait")} ثانية"
                } else {
                    "الرمز غير صحيح"
                }
                for (target in listOf(-14f, 14f, -10f, 10f, -5f, 5f, 0f)) {
                    shake.animateTo(target, tween(42))
                }
                entered = ""
            }
        }
    }

    fun pressDigit(d: String) {
        if (verifying || lockWaitSec > 0 || entered.length >= pinLen) return
        val next = entered + d
        entered = next
        errorMsg = ""
        if (next.length == pinLen) checkPin(next)
    }

    fun pressBackspace() {
        if (verifying || entered.isEmpty()) return
        entered = entered.dropLast(1)
        errorMsg = ""
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(p.bg)
            .systemBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .widthIn(max = 340.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Box(
                Modifier
                    .size(56.dp)
                    .background(p.card, CircleShape)
                    .padding(14.dp),
                contentAlignment = Alignment.Center
            ) {
                Glyph(IconPaths.Lock, size = 26.dp, color = p.ink)
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("earning مقفل", style = AppType.Title, color = p.ink)
                Text(
                    if (lockWaitSec > 0) "انتظر ${ltr("$lockWaitSec")} ثانية قبل المحاولة"
                    else "أدخل رمز المرور (${ltr("$pinLen")} أرقام)",
                    style = AppType.Label.tabular(),
                    color = if (lockWaitSec > 0) p.red else p.sub
                )
            }

            // PIN dots
            Row(
                Modifier.offset { IntOffset(shake.value.roundToInt(), 0) },
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val motion = LocalMotionLevel.current
                repeat(pinLen) { idx ->
                    val filled = idx < entered.length
                    val dotColor by animateColorAsState(
                        targetValue = if (filled) p.ink else p.chip,
                        animationSpec = AppMotion.colorSpec(motion),
                        label = "pin_dot_c_$idx"
                    )
                    val dotScale by animateFloatAsState(
                        targetValue = if (filled) 1.15f else 1f,
                        animationSpec = when (motion) {
                            MotionLevel.OFF -> tween(0)
                            MotionLevel.SUBTLE -> tween(110)
                            MotionLevel.FULL -> spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)
                        },
                        label = "pin_dot_s_$idx"
                    )
                    Surface(
                        modifier = Modifier
                            .size(16.dp)
                            .graphicsLayer {
                                scaleX = dotScale
                                scaleY = dotScale
                            },
                        shape = CircleShape,
                        color = dotColor,
                        border = BorderStroke(1.5.dp, if (filled) p.ink else p.edge)
                    ) {}
                }
            }

            if (errorMsg.isNotEmpty()) {
                Text(errorMsg, style = AppType.Label.copy(fontWeight = FontWeight.Bold), color = p.red)
            } else {
                Spacer(Modifier.height(16.dp))
            }

            // Numeric keypad (4 rows x 3 cols, always LTR digits order)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9")
                )
                rows.forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally)
                    ) {
                        row.forEach { digit ->
                            KeypadButton(
                                label = digit,
                                enabled = !verifying && lockWaitSec == 0,
                                tag = "lock_key_$digit",
                                onClick = { pressDigit(digit) }
                            )
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally)
                ) {
                    if (bioReady) {
                        val bioSrc = remember { MutableInteractionSource() }
                        Surface(
                            onClick = { triggerBio() },
                            enabled = !verifying && lockWaitSec == 0,
                            interactionSource = bioSrc,
                            modifier = Modifier
                                .size(68.dp)
                                .pressScale(bioSrc, enabled = !verifying && lockWaitSec == 0, pressedScale = 0.92f)
                                .semantics { contentDescription = "فتح بالبصمة" }
                                .testTag("lock_bio_button"),
                            shape = CircleShape,
                            color = p.chip,
                            contentColor = p.ink
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Glyph(IconPaths.Fingerprint, size = 26.dp, color = p.ink)
                            }
                        }
                    } else {
                        Spacer(Modifier.size(68.dp))
                    }

                    KeypadButton(
                        label = "0",
                        enabled = !verifying && lockWaitSec == 0,
                        tag = "lock_key_0",
                        onClick = { pressDigit("0") }
                    )

                    val bsSrc = remember { MutableInteractionSource() }
                    Surface(
                        onClick = { pressBackspace() },
                        enabled = !verifying && entered.isNotEmpty(),
                        interactionSource = bsSrc,
                        modifier = Modifier
                            .size(68.dp)
                            .pressScale(bsSrc, enabled = !verifying && entered.isNotEmpty(), pressedScale = 0.92f)
                            .semantics { contentDescription = "حذف رقم" }
                            .testTag("lock_backspace_button"),
                        shape = CircleShape,
                        color = p.card,
                        contentColor = p.ink,
                        border = BorderStroke(1.dp, p.line)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Glyph(IconPaths.Backspace, size = 22.dp, color = if (entered.isNotEmpty()) p.ink else p.disabledInk)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeypadButton(
    label: String,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit
) {
    val p = LocalPalette.current
    val src = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = src,
        modifier = Modifier
            .size(68.dp)
            .pressScale(src, enabled = enabled, pressedScale = 0.92f)
            .testTag(tag),
        shape = CircleShape,
        color = if (enabled) p.card else p.disabledBg,
        contentColor = if (enabled) p.ink else p.disabledInk,
        border = BorderStroke(1.dp, p.edge)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(ltr(label), style = AppType.Title.tabular().copy(fontSize = 24.sp))
        }
    }
}
