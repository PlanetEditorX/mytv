package com.mytv.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object MyTvColors {
    val background: Color = Color(0xFF0E0E12)
    val surface: Color = Color(0xFF16161C)
    val surfaceElevated: Color = Color(0xFF1E1E26)
    val onSurface: Color = Color(0xFFE8E8EE)
    val onSurfaceMuted: Color = Color(0xFF9A9AA6)
    val primary: Color = Color(0xFF7BB8FF)
    val onPrimary: Color = Color(0xFF0A0A0F)
    val focusRing: Color = Color(0xFF7BB8FF)
    val success: Color = Color(0xFF5AC37A)
    val warning: Color = Color(0xFFE8B44A)
    val error: Color = Color(0xFFE86A6A)
    val scrim: Color = Color(0xCC000000)

    val all: Map<String, Color> =
        mapOf(
            "background" to background,
            "surface" to surface,
            "surfaceElevated" to surfaceElevated,
            "onSurface" to onSurface,
            "onSurfaceMuted" to onSurfaceMuted,
            "primary" to primary,
            "onPrimary" to onPrimary,
            "focusRing" to focusRing,
            "success" to success,
            "warning" to warning,
            "error" to error,
            "scrim" to scrim,
        )
}

object MyTvSpacing {
    val xs: Dp = 4.dp
    val sm: Dp = 8.dp
    val md: Dp = 12.dp
    val lg: Dp = 16.dp
    val xl: Dp = 24.dp
    val xxl: Dp = 32.dp
    val xxxl: Dp = 48.dp

    val all: Map<String, Dp> =
        mapOf(
            "xs" to xs,
            "sm" to sm,
            "md" to md,
            "lg" to lg,
            "xl" to xl,
            "xxl" to xxl,
            "xxxl" to xxxl,
        )
}

object MyTvRadius {
    val sm: Dp = 6.dp
    val md: Dp = 10.dp
    val lg: Dp = 16.dp
    val pill: Dp = 999.dp

    val all: Map<String, Dp> =
        mapOf(
            "sm" to sm,
            "md" to md,
            "lg" to lg,
            "pill" to pill,
        )
}

data class MyTvTextStyle(
    val size: Int,
    val lineHeight: Int,
    val weight: Int,
)

object MyTvType {
    val display = MyTvTextStyle(size = 44, lineHeight = 52, weight = 600)
    val title = MyTvTextStyle(size = 28, lineHeight = 34, weight = 600)
    val headline = MyTvTextStyle(size = 22, lineHeight = 28, weight = 600)
    val body = MyTvTextStyle(size = 18, lineHeight = 26, weight = 400)
    val label = MyTvTextStyle(size = 16, lineHeight = 22, weight = 500)
    val caption = MyTvTextStyle(size = 14, lineHeight = 20, weight = 400)

    val all: Map<String, MyTvTextStyle> =
        mapOf(
            "display" to display,
            "title" to title,
            "headline" to headline,
            "body" to body,
            "label" to label,
            "caption" to caption,
        )

    fun sp(style: MyTvTextStyle) = style.size.sp
}

object MyTvFocus {
    val ringWidth: Dp = 3.dp
    val ringOffset: Dp = 4.dp

    val all: Map<String, Dp> =
        mapOf(
            "ringWidth" to ringWidth,
            "ringOffset" to ringOffset,
        )
}

object MyTvMotion {
    const val FAST: Int = 120
    const val NORMAL: Int = 200
    const val SLOW: Int = 300

    val all: Map<String, Int> =
        mapOf(
            "fast" to FAST,
            "normal" to NORMAL,
            "slow" to SLOW,
        )
}

object MyTvLayout {
    val navRailWidth: Dp = 280.dp
    val navItemHeight: Dp = 68.dp
    val minTouchTarget: Dp = 48.dp
    val safeArea: Dp = 48.dp

    val all: Map<String, Dp> =
        mapOf(
            "navRailWidth" to navRailWidth,
            "navItemHeight" to navItemHeight,
            "minTouchTarget" to minTouchTarget,
            "safeArea" to safeArea,
        )
}
