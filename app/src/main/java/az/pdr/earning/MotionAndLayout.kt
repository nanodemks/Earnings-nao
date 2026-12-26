package az.pdr.earning

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * Single source of truth for tight, consistent Warm Paper spacing and corner rhythm
 * across all screens, cards, docks, and modal sheets.
 */
object AppLayout {
    val ScreenPadX = 8.dp
    val ScreenPadTop = 8.dp
    val ScreenPadBottom = 12.dp
    val CardGapY = 10.dp
    val DockPadX = 8.dp
    val DockPadY = 8.dp
    val SheetPadX = 12.dp
    val SheetPadBottom = 14.dp
    val HeroCardPad = 14.dp
    val CardPad = 12.dp
    val CardHeaderPadX = 12.dp
    val CardHeaderPadY = 10.dp
    val CardRadius = 20.dp
    val InnerRadius = 12.dp
}

/**
 * Centralized Material 3 motion tokens tuned distinctly for FULL, SUBTLE, and OFF modes.
 * All horizontal motion is RTL-aware: pushing deeper enters from start-opposite (left in RTL)
 * and popping back exits smoothly in reverse with explicit z-ordering to prevent flashing.
 */
object AppMotion {
    val EmphasizedDecel = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
    val EmphasizedAccel = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)
    val StandardDecel = CubicBezierEasing(0.0f, 0.0f, 0.2f, 1.0f)
    val StandardAccel = CubicBezierEasing(0.4f, 0.0f, 1.0f, 1.0f)

    fun colorSpec(level: MotionLevel) = when (level) {
        MotionLevel.OFF -> tween<Color>(0)
        MotionLevel.SUBTLE -> tween<Color>(150, easing = StandardDecel)
        MotionLevel.FULL -> tween<Color>(220, easing = EmphasizedDecel)
    }

    fun sizeSpring(level: MotionLevel) = when (level) {
        MotionLevel.OFF -> tween<IntSize>(0)
        MotionLevel.SUBTLE -> tween<IntSize>(160, easing = StandardDecel)
        MotionLevel.FULL -> spring<IntSize>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        )
    }

    fun sectionEnter(level: MotionLevel): EnterTransition = when (level) {
        MotionLevel.OFF -> EnterTransition.None
        MotionLevel.SUBTLE -> fadeIn(tween(150, easing = StandardDecel)) +
            expandVertically(tween(160, easing = StandardDecel), expandFrom = Alignment.Top)
        MotionLevel.FULL -> fadeIn(tween(220, easing = EmphasizedDecel)) +
            expandVertically(
                spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
                expandFrom = Alignment.Top
            )
    }

    fun sectionExit(level: MotionLevel): ExitTransition = when (level) {
        MotionLevel.OFF -> ExitTransition.None
        MotionLevel.SUBTLE -> fadeOut(tween(120, easing = StandardAccel)) +
            shrinkVertically(tween(140, easing = StandardAccel), shrinkTowards = Alignment.Top)
        MotionLevel.FULL -> fadeOut(tween(160, easing = EmphasizedAccel)) +
            shrinkVertically(tween(200, easing = EmphasizedAccel), shrinkTowards = Alignment.Top)
    }

    /**
     * Full RTL-aware screen transition matching Material 3 Shared Axis X (tabs)
     * and native hierarchical Push / Pop (settings & sub-screens) with explicit z-index.
     */
    fun routeTransition(
        level: MotionLevel,
        isTabSwitch: Boolean,
        isForward: Boolean,
        isRtl: Boolean = true
    ): ContentTransform {
        // In RTL, forward tab/push glides toward the right/start side naturally.
        val rtlSign = if (isRtl) -1 else 1
        return when (level) {
            MotionLevel.OFF -> EnterTransition.None togetherWith ExitTransition.None

            MotionLevel.SUBTLE -> {
                val shiftDir = if (isForward) 1 else -1
                val enter = slideInHorizontally(
                    animationSpec = tween(175, easing = StandardDecel),
                    initialOffsetX = { (it * 0.06f).toInt() * shiftDir * rtlSign }
                ) + fadeIn(tween(165, easing = StandardDecel))
                val exit = slideOutHorizontally(
                    animationSpec = tween(145, easing = StandardAccel),
                    targetOffsetX = { -(it * 0.04f).toInt() * shiftDir * rtlSign }
                ) + fadeOut(tween(130, easing = StandardAccel))
                ContentTransform(
                    targetContentEnter = enter,
                    initialContentExit = exit,
                    targetContentZIndex = if (isForward) 1f else 0f,
                    sizeTransform = SizeTransform(clip = false)
                )
            }

            MotionLevel.FULL -> {
                if (isTabSwitch) {
                    val shiftDir = if (isForward) 1 else -1
                    val enter = slideInHorizontally(
                        animationSpec = tween(290, easing = EmphasizedDecel),
                        initialOffsetX = { (it * 0.28f).toInt() * shiftDir * rtlSign }
                    ) + fadeIn(tween(220, delayMillis = 40, easing = EmphasizedDecel))
                    val exit = slideOutHorizontally(
                        animationSpec = tween(220, easing = EmphasizedAccel),
                        targetOffsetX = { -(it * 0.20f).toInt() * shiftDir * rtlSign }
                    ) + fadeOut(tween(150, easing = EmphasizedAccel))
                    ContentTransform(
                        targetContentEnter = enter,
                        initialContentExit = exit,
                        targetContentZIndex = 1f,
                        sizeTransform = SizeTransform(clip = false)
                    )
                } else if (isForward) {
                    // Push deeper screen cleanly OVER the parent with subtle background depth.
                    val enter = slideInHorizontally(
                        animationSpec = tween(320, easing = EmphasizedDecel),
                        initialOffsetX = { (it * 0.92f).toInt() * rtlSign }
                    ) + scaleIn(
                        animationSpec = tween(320, easing = EmphasizedDecel),
                        initialScale = 0.97f,
                        transformOrigin = TransformOrigin.Center
                    ) + fadeIn(tween(190, easing = EmphasizedDecel))
                    val exit = slideOutHorizontally(
                        animationSpec = tween(290, easing = EmphasizedAccel),
                        targetOffsetX = { -(it * 0.18f).toInt() * rtlSign }
                    ) + scaleOut(
                        animationSpec = tween(290, easing = EmphasizedAccel),
                        targetScale = 0.95f,
                        transformOrigin = TransformOrigin.Center
                    ) + fadeOut(tween(220, easing = EmphasizedAccel))
                    ContentTransform(
                        targetContentEnter = enter,
                        initialContentExit = exit,
                        targetContentZIndex = 1f,
                        sizeTransform = SizeTransform(clip = false)
                    )
                } else {
                    // Pop back: reveal parent underneath while top screen slides out cleanly.
                    val enter = slideInHorizontally(
                        animationSpec = tween(290, easing = EmphasizedDecel),
                        initialOffsetX = { -(it * 0.20f).toInt() * rtlSign }
                    ) + scaleIn(
                        animationSpec = tween(290, easing = EmphasizedDecel),
                        initialScale = 0.95f,
                        transformOrigin = TransformOrigin.Center
                    ) + fadeIn(tween(210, easing = EmphasizedDecel))
                    val exit = slideOutHorizontally(
                        animationSpec = tween(270, easing = EmphasizedAccel),
                        targetOffsetX = { (it * 0.92f).toInt() * rtlSign }
                    ) + fadeOut(tween(200, easing = EmphasizedAccel))
                    ContentTransform(
                        targetContentEnter = enter,
                        initialContentExit = exit,
                        targetContentZIndex = 0f,
                        sizeTransform = SizeTransform(clip = false)
                    )
                }
            }
        }
    }

    fun amountTransition(level: MotionLevel): ContentTransform = when (level) {
        MotionLevel.OFF -> ContentTransform(
            targetContentEnter = EnterTransition.None,
            initialContentExit = ExitTransition.None,
            sizeTransform = SizeTransform(clip = false)
        )
        MotionLevel.SUBTLE -> ContentTransform(
            targetContentEnter = fadeIn(tween(150, easing = StandardDecel)),
            initialContentExit = fadeOut(tween(110, easing = StandardAccel)),
            sizeTransform = SizeTransform(clip = false)
        )
        MotionLevel.FULL -> ContentTransform(
            targetContentEnter = slideInVertically(tween(240, easing = EmphasizedDecel)) { it / 3 } +
                fadeIn(tween(200, easing = EmphasizedDecel)),
            initialContentExit = slideOutVertically(tween(160, easing = EmphasizedAccel)) { -it / 4 } +
                fadeOut(tween(120, easing = EmphasizedAccel)),
            sizeTransform = SizeTransform(clip = false)
        )
    }
}

/**
 * Adds tactile spring press feedback without changing layout measurement or touch targets.
 */
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = 0.965f
): Modifier = composed {
    val level = LocalMotionLevel.current
    val pressed by interactionSource.collectIsPressedAsState()
    val target = when {
        !enabled || !pressed || level == MotionLevel.OFF -> 1f
        level == MotionLevel.SUBTLE -> 0.985f
        else -> pressedScale
    }
    val scale by animateFloatAsState(
        targetValue = target,
        animationSpec = when (level) {
            MotionLevel.OFF -> tween(0)
            MotionLevel.SUBTLE -> tween(110, easing = AppMotion.StandardDecel)
            MotionLevel.FULL -> spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow)
        },
        label = "press_scale"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Animates size changes gracefully according to the user's selected MotionLevel.
 */
fun Modifier.appAnimateContentSize(): Modifier = composed {
    val level = LocalMotionLevel.current
    if (level == MotionLevel.OFF) this
    else this.animateContentSize(animationSpec = AppMotion.sizeSpring(level))
}

/**
 * Animated number/amount readout that cross-slides/fades cleanly when values or mask state change.
 */
@Composable
fun AnimatedAmountText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis
) {
    val level = LocalMotionLevel.current
    AnimatedContent(
        targetState = text,
        modifier = modifier,
        transitionSpec = { AppMotion.amountTransition(level) },
        label = "animated_amount"
    ) { value ->
        Text(
            text = value,
            style = style,
            color = color,
            maxLines = maxLines,
            overflow = overflow
        )
    }
}
