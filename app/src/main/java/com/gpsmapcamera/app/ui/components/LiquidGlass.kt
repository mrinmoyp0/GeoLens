package com.gpsmapcamera.app.ui.components

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared Apple iOS 26-inspired Liquid Glass tokens, water-like springs, and zero-draw-alloc specular surface helpers.
 */
object LiquidGlassTokens {
    val AccentGold = Color(0xFFFFD60A)
    val AccentSky = Color(0xFF38BDF8)

    val GlassBaseTop = Color(0x8E242B37)
    val GlassBaseMid = Color(0x6E151A23)
    val GlassBaseBottom = Color(0x821D232E)

    val GoldGlassTop = Color(0x52FFD60A)
    val GoldGlassMid = Color(0x32FFD60A)
    val GoldGlassBottom = Color(0x42FFB800)

    val SpecularBorderLight = Color(0x78FFFFFF)
    val SpecularBorderMid = Color(0x1EFFFFFF)
    val SpecularBorderBottom = Color(0x42FFFFFF)

    val GoldBorderTop = Color(0xE6FFE566)
    val GoldBorderMid = Color(0x66FFD60A)
    val GoldBorderBottom = Color(0x85FFB800)

    val DefaultBaseFillColors = listOf(
        GlassBaseTop.copy(alpha = 0.56f),
        GlassBaseMid.copy(alpha = 0.43f),
        GlassBaseBottom.copy(alpha = 0.51f)
    )
    val DefaultGoldFillColors = listOf(GoldGlassTop, GoldGlassMid, GoldGlassBottom)
    val DefaultBaseBorderColors = listOf(SpecularBorderLight, SpecularBorderMid, SpecularBorderBottom)
    val DefaultGoldBorderColors = listOf(GoldBorderTop, GoldBorderMid, GoldBorderBottom)

    val BaseSheenStops = arrayOf(
        0.0f to Color.White.copy(alpha = 0.13f),
        0.44f to Color.White.copy(alpha = 0.03f),
        1.0f to Color.Transparent
    )
    val GoldSheenStops = arrayOf(
        0.0f to Color.White.copy(alpha = 0.18f),
        0.44f to Color.White.copy(alpha = 0.03f),
        1.0f to Color.Transparent
    )

    fun <T> flowSpring(): AnimationSpec<T> = spring(
        dampingRatio = 0.70f,
        stiffness = 340f
    )

    fun <T> snappyFlowSpring(): AnimationSpec<T> = spring(
        dampingRatio = 0.76f,
        stiffness = 440f
    )

    fun <T> softTween(durationMs: Int = 240): AnimationSpec<T> = tween(
        durationMillis = durationMs,
        easing = FastOutSlowInEasing
    )
}

/**
 * Applies multi-layered translucent Liquid Glass styling with smooth [highlightAmount] (0..1)
 * morphing, upper specular sheen, and directional bright-edge glass rim stroke using
 * [drawWithCache] so steady-state draws allocate zero Brush/List objects per frame.
 */
fun Modifier.liquidGlass(
    shape: Shape = RoundedCornerShape(99.dp),
    highlighted: Boolean = false,
    highlightAmount: Float = if (highlighted) 1f else 0f,
    tintColor: Color? = null,
    borderWidth: Dp = 0.9.dp,
    surfaceAlphaScale: Float = 1f
): Modifier {
    val t = highlightAmount.coerceIn(0f, 1f)
    val scale = surfaceAlphaScale.coerceAtLeast(0f)

    return this
        .clip(shape)
        .drawWithCache {
            val fillColors = when {
                tintColor != null -> {
                    val tintTop = tintColor.copy(alpha = (0.34f * scale).coerceIn(0f, 1f))
                    val tintMid = tintColor.copy(alpha = (0.18f * scale).coerceIn(0f, 1f))
                    val tintBot = tintColor.copy(alpha = (0.26f * scale).coerceIn(0f, 1f))
                    listOf(
                        lerp(tintTop, LiquidGlassTokens.GoldGlassTop, t),
                        lerp(tintMid, LiquidGlassTokens.GoldGlassMid, t),
                        lerp(tintBot, LiquidGlassTokens.GoldGlassBottom, t)
                    )
                }
                scale == 1f && t == 0f -> LiquidGlassTokens.DefaultBaseFillColors
                scale == 1f && t == 1f -> LiquidGlassTokens.DefaultGoldFillColors
                else -> {
                    val baseTop = LiquidGlassTokens.GlassBaseTop.copy(alpha = (0.56f * scale).coerceIn(0f, 1f))
                    val baseMid = LiquidGlassTokens.GlassBaseMid.copy(alpha = (0.43f * scale).coerceIn(0f, 1f))
                    val baseBot = LiquidGlassTokens.GlassBaseBottom.copy(alpha = (0.51f * scale).coerceIn(0f, 1f))
                    listOf(
                        lerp(baseTop, LiquidGlassTokens.GoldGlassTop, t),
                        lerp(baseMid, LiquidGlassTokens.GoldGlassMid, t),
                        lerp(baseBot, LiquidGlassTokens.GoldGlassBottom, t)
                    )
                }
            }

            val borderColors = when {
                tintColor != null -> listOf(
                    lerp(tintColor.copy(alpha = 0.85f), LiquidGlassTokens.GoldBorderTop, t),
                    lerp(tintColor.copy(alpha = 0.30f), LiquidGlassTokens.GoldBorderMid, t),
                    lerp(tintColor.copy(alpha = 0.55f), LiquidGlassTokens.GoldBorderBottom, t)
                )
                t == 0f -> LiquidGlassTokens.DefaultBaseBorderColors
                t == 1f -> LiquidGlassTokens.DefaultGoldBorderColors
                else -> listOf(
                    lerp(LiquidGlassTokens.SpecularBorderLight, LiquidGlassTokens.GoldBorderTop, t),
                    lerp(LiquidGlassTokens.SpecularBorderMid, LiquidGlassTokens.GoldBorderMid, t),
                    lerp(LiquidGlassTokens.SpecularBorderBottom, LiquidGlassTokens.GoldBorderBottom, t)
                )
            }

            val fillBrush = Brush.verticalGradient(colors = fillColors)
            val sheenBrush = when (t) {
                0f -> Brush.verticalGradient(*LiquidGlassTokens.BaseSheenStops)
                1f -> Brush.verticalGradient(*LiquidGlassTokens.GoldSheenStops)
                else -> Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = 0.13f + 0.05f * t),
                    0.44f to Color.White.copy(alpha = 0.03f),
                    1.0f to Color.Transparent
                )
            }
            val borderBrush = Brush.linearGradient(colors = borderColors)
            val outline = shape.createOutline(size, layoutDirection, this)
            // Outer half of stroke is clipped cleanly by .clip(shape), leaving exact [borderWidth] inside
            val stroke = Stroke(width = (borderWidth.toPx() * 2f).coerceAtLeast(1f))

            onDrawWithContent {
                drawRect(brush = fillBrush)
                drawContent()
                drawRect(brush = sheenBrush)
                drawOutline(outline = outline, brush = borderBrush, style = stroke)
            }
        }
}

/**
 * Adds soft water-droplet scale compression when pressed.
 */
fun Modifier.liquidPressClickable(
    enabled: Boolean = true,
    pressedScale: Float = 0.92f,
    onClick: () -> Unit
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 480f),
        label = "liquidPressScale"
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
        )
}

@Composable
fun LiquidGlassPill(
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    tintColor: Color? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val highlightAmount by animateFloatAsState(
        targetValue = if (highlighted) 1f else 0f,
        animationSpec = LiquidGlassTokens.flowSpring(),
        label = "pillHighlight"
    )
    val baseMod = modifier.liquidGlass(
        shape = RoundedCornerShape(99.dp),
        highlightAmount = highlightAmount,
        tintColor = tintColor
    )
    val interactiveMod = if (onClick != null) {
        baseMod.liquidPressClickable(enabled = enabled, onClick = onClick)
    } else {
        baseMod
    }

    Box(
        modifier = interactiveMod,
        contentAlignment = Alignment.Center,
        content = content
    )
}

@Composable
fun LiquidGlassCircleButton(
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val highlightAmount by animateFloatAsState(
        targetValue = if (highlighted) 1f else 0f,
        animationSpec = LiquidGlassTokens.flowSpring(),
        label = "circleHighlight"
    )
    Box(
        modifier = modifier
            .liquidGlass(
                shape = CircleShape,
                highlightAmount = highlightAmount
            )
            .liquidPressClickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content
    )
}
