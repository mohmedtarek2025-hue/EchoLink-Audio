package com.mohamedtarek.echolink.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val PureBlack = Color(0xFF000000)
private val CardSurface = Color(0xFF0E1015)
private val CardElevated = Color(0xFF151922)
private val SubtleBorder = Color(0xFF232834)
private val EchoCyan = Color(0xFF2CE6FF)
private val EchoViolet = Color(0xFFA78BFA)
private val EchoError = Color(0xFFFF6B6B)

private val FallbackAmoledScheme = darkColorScheme(
    primary = EchoCyan,
    onPrimary = Color(0xFF002026),
    primaryContainer = Color(0xFF082B33),
    onPrimaryContainer = Color(0xFFB5F5FF),
    secondary = EchoViolet,
    onSecondary = Color(0xFF1C1036),
    secondaryContainer = Color(0xFF22183B),
    onSecondaryContainer = Color(0xFFE4D9FF),
    background = PureBlack,
    onBackground = Color(0xFFF3F6FA),
    surface = PureBlack,
    onSurface = Color(0xFFF3F6FA),
    surfaceVariant = CardSurface,
    onSurfaceVariant = Color(0xFF9AA4B2),
    surfaceContainerLowest = PureBlack,
    surfaceContainerLow = Color(0xFF0A0C10),
    surfaceContainer = CardSurface,
    surfaceContainerHigh = CardElevated,
    outline = Color(0xFF343B4B),
    outlineVariant = SubtleBorder,
    error = EchoError,
    onError = Color(0xFF2B0000)
)

@Composable
fun EchoLinkTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val baseScheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        dynamicDarkColorScheme(context).copy(
            background = PureBlack,
            surface = PureBlack,
            surfaceContainerLowest = PureBlack,
            surfaceContainerLow = Color(0xFF0B0D11),
            surfaceContainer = CardSurface,
            surfaceContainerHigh = CardElevated,
            outlineVariant = SubtleBorder
        )
    } else {
        FallbackAmoledScheme
    }

    MaterialTheme(
        colorScheme = baseScheme,
        content = content
    )
}
