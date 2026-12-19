package com.gpsmapcamera.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared Apple iOS 26-inspired Liquid Glass tokens and translucent specular surface helpers.
 */
object LiquidGlassTokens {
    val AccentGold = Color(0xFFFFD60A)
    val AccentSky = Color(0xFF38BDF8)

    val GlassBaseTop = Color(0x8E242B37)
    val GlassBaseMid = Color(0x6E151A23)
    val GlassBaseBottom = Color(0x821D232E)

    val GoldGlassTop = Color(0x4DFFD60A)
    val GoldGlassMid = Color(0x2EFFD60A)
    val GoldGlassBottom = Color(0x3DFFB800)

    val SpecularBorderLight = Color(0x78FFFFFF)
    val SpecularBorderMid = Color(0x1EFFFFFF)
    val SpecularBorderBottom = Color(0x42FFFFFF)

    val GoldBorderTop = Color(0xD9FFE566)
    val GoldBorderBottom = Color(0x7AFFB800)

    val CardGlassTop = Color(0x9E19202C)
    val CardGlassBottom = Color(0x8C0E131C)
    val CardBorderTop = Color(0x52FFFFFF)
    val CardBorderBottom = Color(0x1CFFFFFF)
}

/**
 * Applies multi-layered translucent Liquid Glass styling with a soft refraction gradient,
 * upper specular sheen, and directional bright-edge glass rim stroke.
 */
fun Modifier.liquidGlass(
    shape: Shape = RoundedCornerShape(99.dp),
    highlighted: Boolean = false,
    tintColor: Color? = null,
    borderWidth: Dp = 0.9.dp,
    surfaceAlphaScale: Float = 1f
): Modifier = composed {
    val fillBrush = remember(highlighted, tintColor, surfaceAlphaScale) {
        when {
            highlighted && tintColor == null -> Brush.verticalGradient(
                colors = listOf(
                    LiquidGlassTokens.GoldGlassTop,
                    LiquidGlassTokens.GoldGlassMid,
                    LiquidGlassTokens.GoldGlassBottom
                )
            )
            tintColor != null -> Brush.verticalGradient(
                colors = listOf(
                    tintColor.copy(alpha = (0.34f * surfaceAlphaScale).coerceIn(0f, 1f)),
                    tintColor.copy(alpha = (0.18f * surfaceAlphaScale).coerceIn(0f, 1f)),
                    tintColor.copy(alpha = (0.26f * surfaceAlphaScale).coerceIn(0f, 1f))
                )
            )
            else -> Brush.verticalGradient(
                colors = listOf(
                    LiquidGlassTokens.GlassBaseTop.copy(alpha = (0.56f * surfaceAlphaScale).coerceIn(0f, 1f)),
                    LiquidGlassTokens.GlassBaseMid.copy(alpha = (0.43f * surfaceAlphaScale).coerceIn(0f, 1f)),
                    LiquidGlassTokens.GlassBaseBottom.copy(alpha = (0.51f * surfaceAlphaScale).coerceIn(0f, 1f))
                )
            )
        }
    }

    val strokeBrush = remember(highlighted, tintColor) {
        when {
            highlighted && tintColor == null -> Brush.linearGradient(
                colors = listOf(
                    LiquidGlassTokens.GoldBorderTop,
                    Color(0x55FFD60A),
                    LiquidGlassTokens.GoldBorderBottom
                )
            )
            tintColor != null -> Brush.linearGradient(
                colors = listOf(
                    tintColor.copy(alpha = 0.85f),
                    tintColor.copy(alpha = 0.30f),
                    tintColor.copy(alpha = 0.55f)
                )
            )
            else -> Brush.linearGradient(
                colors = listOf(
                    LiquidGlassTokens.SpecularBorderLight,
                    LiquidGlassTokens.SpecularBorderMid,
                    LiquidGlassTokens.SpecularBorderBottom
                )
            )
        }
    }

    this
        .clip(shape)
        .background(fillBrush)
        .drawWithContent {
            drawContent()
            // Upper liquid specular highlight arc/sheen (glass refraction illusion)
            drawRect(
                brush = Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = if (highlighted) 0.16f else 0.13f),
                    0.42f to Color.White.copy(alpha = 0.03f),
                    1.0f to Color.Transparent
                )
            )
        }
        .border(width = borderWidth, brush = strokeBrush, shape = shape)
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
    val clickMod = if (onClick != null) {
        Modifier.clickable(
            enabled = enabled,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .liquidGlass(
                shape = RoundedCornerShape(99.dp),
                highlighted = highlighted,
                tintColor = tintColor
            )
            .then(clickMod),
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
    Box(
        modifier = modifier
            .liquidGlass(
                shape = CircleShape,
                highlighted = highlighted
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content
    )
}
