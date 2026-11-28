package com.storymotion.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val StoryMotionDarkColorScheme = darkColorScheme(
    primary = RoyalGold,
    onPrimary = Color(0xFF1A1405),
    primaryContainer = Color(0xFF33290E),
    onPrimaryContainer = RoyalGold,
    secondary = RoyalGoldDeep,
    onSecondary = Color(0xFF1A1405),
    background = MidnightBottom,
    onBackground = PrimaryText,
    surface = CardSurface,
    onSurface = PrimaryText,
    surfaceVariant = ElevatedSurface,
    onSurfaceVariant = MutedText,
    outline = SubtleBorder,
    error = ErrorRed,
    onError = Color.White
)

@Composable
fun StoryMotionTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = StoryMotionDarkColorScheme,
        typography = StoryMotionTypography,
        content = content
    )
}
