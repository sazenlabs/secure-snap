package com.zeshan.securesnap

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/** Listed in this order in Settings. */
enum class ThemeMode(@StringRes val labelRes: Int) {
    System(R.string.theme_system),
    Light(R.string.theme_light),
    Dark(R.string.theme_dark),
    MaterialYou(R.string.theme_you),
}

object ThemePrefs {
    private const val PREFS = "settings"
    private const val KEY = "theme"

    fun get(context: Context): ThemeMode {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        return ThemeMode.entries.firstOrNull { it.name == name } ?: ThemeMode.System
    }

    fun set(context: Context, mode: ThemeMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, mode.name).apply()
        apply(context, mode)
    }

    /** Pins the app's night mode so window background, status bar and resources match the choice. */
    fun apply(context: Context, mode: ThemeMode) {
        val ui = context.getSystemService(UiModeManager::class.java) ?: return
        ui.setApplicationNightMode(
            when (mode) {
                ThemeMode.System, ThemeMode.MaterialYou -> UiModeManager.MODE_NIGHT_AUTO
                ThemeMode.Light -> UiModeManager.MODE_NIGHT_NO
                ThemeMode.Dark -> UiModeManager.MODE_NIGHT_YES
            }
        )
    }
}

private val Blue = Color(0xFF1A73E8)

private val DarkScheme = darkColorScheme(
    primary = Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1A3A6B),
    onPrimaryContainer = Color(0xFFD0E4FF),
    secondaryContainer = Color(0xFF2B3B54),
    onSecondaryContainer = Color(0xFFD6E3FF),
    surface = Color(0xFF121212),
    surfaceVariant = Color(0xFF1E1E1E),
    background = Color(0xFF0A0A0A),
    onBackground = Color(0xFFE0E0E0),
    onSurface = Color(0xFFE0E0E0),
    onSurfaceVariant = Color(0xFF9E9E9E),
    outline = Color(0xFF8E9099),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF0B57D0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD8E2FF),
    onPrimaryContainer = Color(0xFF001A41),
    secondaryContainer = Color(0xFFDCE6F5),
    onSecondaryContainer = Color(0xFF1A2C44),
    surface = Color.White,
    surfaceVariant = Color(0xFFEEF1F8),
    background = Color(0xFFF8F9FF),
    onBackground = Color(0xFF1A1C1E),
    onSurface = Color(0xFF1A1C1E),
    onSurfaceVariant = Color(0xFF44474F),
    outline = Color(0xFF6F7276),
    error = Color(0xFFBA1A1A),
)

/** "OK" colour for status dots and labels; darker in light mode so it stays readable on white. */
val LocalSuccessColor = staticCompositionLocalOf { Color(0xFF66BB6A) }

/** Card colours for "needs your attention": something is stopped or unfinished, but nothing failed. */
class AttentionColors(val container: Color, val content: Color)

private val LightAttention = AttentionColors(Color(0xFFFDECCB), Color(0xFF2B2000))
private val DarkAttention = AttentionColors(Color(0xFF453612), Color(0xFFFFE9B8))
val LocalAttentionColors = staticCompositionLocalOf { LightAttention }

@Composable
fun SecureSnapTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val context = LocalContext.current
    // ThemePrefs.apply() pins the app's night mode for Light/Dark, so this reflects every choice.
    val dark = isSystemInDarkTheme()
    val scheme = when {
        mode == ThemeMode.MaterialYou && dark -> dynamicDarkColorScheme(context)
        mode == ThemeMode.MaterialYou -> dynamicLightColorScheme(context)
        dark -> DarkScheme
        else -> LightScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }

    CompositionLocalProvider(
        LocalSuccessColor provides if (dark) Color(0xFF66BB6A) else Color(0xFF1B6E30),
        LocalAttentionColors provides if (dark) DarkAttention else LightAttention,
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
