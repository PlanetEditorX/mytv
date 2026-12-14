package com.mytv.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

@Composable
fun MyTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme =
            darkColorScheme(
                primary = MyTvColors.primary,
                onPrimary = MyTvColors.onPrimary,
                background = MyTvColors.background,
                onBackground = MyTvColors.onSurface,
                surface = MyTvColors.surface,
                onSurface = MyTvColors.onSurface,
                surfaceVariant = MyTvColors.surfaceElevated,
                onSurfaceVariant = MyTvColors.onSurfaceMuted,
            ),
        content = content,
    )
}

fun Modifier.focusRing(
    focused: Boolean,
    shape: RoundedCornerShape = RoundedCornerShape(MyTvRadius.md),
    width: Dp = MyTvFocus.ringWidth,
    color: Color = MyTvColors.focusRing,
): Modifier =
    then(
        if (focused) {
            Modifier
                .clip(shape)
                .background(MyTvColors.surfaceElevated)
                .border(width = width, color = color, shape = shape)
        } else {
            Modifier
        },
    )
