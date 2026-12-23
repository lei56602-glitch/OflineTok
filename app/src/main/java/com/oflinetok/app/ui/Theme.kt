package com.oflinetok.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val TokPink = Color(0xFFFE2C55)
val TokCyan = Color(0xFF25F4EE)
val TokGold = Color(0xFFFACE15)

private val colors = darkColorScheme(
    primary = Color(0xFF65D8FF),
    onPrimary = Color(0xFF10232B),
    secondary = Color(0xFF91B5C7),
    onSecondary = Color.Black,
    background = Color(0xFF101216),
    onBackground = Color.White,
    surface = Color(0xFF171A20),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF252A32),
    onSurfaceVariant = Color(0xFFBBBBBB),
    surfaceContainer = Color(0xFF161616),
    surfaceContainerHigh = Color(0xFF1E1E1E),
    surfaceContainerHighest = Color(0xFF262626),
)

@Composable
fun OflineTokTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme=colors,shapes=Shapes(extraSmall=RoundedCornerShape(8.dp),small=RoundedCornerShape(12.dp),medium=RoundedCornerShape(18.dp),large=RoundedCornerShape(24.dp),extraLarge=RoundedCornerShape(30.dp)),content=content)
}
