package com.aistudio.sevenzipmobile.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class WindowWidthTier {
    COMPACT,
    MEDIUM,
    EXPANDED,
}

@Immutable
data class AdaptiveLayoutMetrics(
    val windowWidth: Dp,
    val windowHeight: Dp,
    val fontScale: Float,
) {
    val widthTier: WindowWidthTier = when {
        windowWidth >= 840.dp -> WindowWidthTier.EXPANDED
        windowWidth >= 600.dp -> WindowWidthTier.MEDIUM
        else -> WindowWidthTier.COMPACT
    }

    val isNarrowWidth: Boolean = windowWidth < 360.dp
    val isShortViewport: Boolean = windowHeight < 440.dp
    val isLargeFont: Boolean = fontScale >= 1.3f
    val isExtraLargeFont: Boolean = fontScale >= 1.6f

    val compactTopBarActions: Boolean =
        windowWidth < 350.dp ||
            (windowWidth < 420.dp && fontScale >= 1.25f) ||
            fontScale >= 1.55f

    val contentMaxWidth: Dp = when (widthTier) {
        WindowWidthTier.COMPACT -> 720.dp
        WindowWidthTier.MEDIUM -> 760.dp
        WindowWidthTier.EXPANDED -> 860.dp
    }

    val dialogMaxWidth: Dp = when (widthTier) {
        WindowWidthTier.COMPACT -> 560.dp
        WindowWidthTier.MEDIUM -> 600.dp
        WindowWidthTier.EXPANDED -> 640.dp
    }

    val horizontalPadding: Dp = when {
        windowWidth < 340.dp -> 12.dp
        widthTier == WindowWidthTier.EXPANDED -> 24.dp
        widthTier == WindowWidthTier.MEDIUM -> 20.dp
        else -> 16.dp
    }

    val itemTitleMaxLines: Int = if (fontScale >= 1.3f) 2 else 1
    val itemSubtitleMaxLines: Int = if (fontScale >= 1.45f) 2 else 1

    val fabBottomPadding: Dp = (88f * fontScale.coerceIn(1f, 1.45f)).dp

    fun topBarHeight(hasSubtitle: Boolean): Dp {
        val clampedScale = fontScale.coerceIn(1f, 2.2f)
        return if (hasSubtitle) {
            val base = if (isShortViewport) 62f else 68f
            (base * (0.55f + 0.45f * clampedScale)).dp.coerceAtLeast(64.dp)
        } else {
            val base = if (isShortViewport) 56f else 64f
            (base * (0.70f + 0.30f * clampedScale)).dp.coerceAtLeast(
                if (isShortViewport) 56.dp else 64.dp,
            )
        }
    }

    fun shouldStackDualButtons(availableWidth: Dp, minSideBySideWidth: Dp = 300.dp): Boolean =
        availableWidth < minSideBySideWidth ||
            (availableWidth < (minSideBySideWidth + 50.dp) && fontScale >= 1.35f) ||
            fontScale >= 1.6f
}

@Composable
fun rememberAdaptiveLayout(
    maxWidth: Dp,
    maxHeight: Dp,
): AdaptiveLayoutMetrics {
    val configuration = LocalConfiguration.current
    val fontScale = LocalDensity.current.fontScale
    val resolvedWidth = if (maxWidth == Dp.Infinity || maxWidth == Dp.Unspecified) {
        configuration.screenWidthDp.dp
    } else {
        maxWidth
    }
    val resolvedHeight = if (maxHeight == Dp.Infinity || maxHeight == Dp.Unspecified) {
        configuration.screenHeightDp.dp
    } else {
        maxHeight
    }
    return remember(resolvedWidth, resolvedHeight, fontScale) {
        AdaptiveLayoutMetrics(
            windowWidth = resolvedWidth,
            windowHeight = resolvedHeight,
            fontScale = fontScale,
        )
    }
}
