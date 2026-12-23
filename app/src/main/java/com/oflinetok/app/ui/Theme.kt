package com.oflinetok.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.ui.graphics.Color

val TokPink = Color(0xFFFE2C55)
val TokCyan = Color(0xFF25F4EE)
val TokGold = Color(0xFFFACE15)

private val colors = darkColorScheme(
    primary = Color(0xFF65D8FF),
    onPrimary = Color(0xFF10232B),
    secondary = Color(0xFF91B5C7),
    onSecondary = Color(0xFF10232B),
    primaryContainer=Color(0xFF263F4C),onPrimaryContainer=Color(0xFFE4F6FF),
    secondaryContainer=Color(0xFF293D49),onSecondaryContainer=Color(0xFFEDF5F8),
    tertiaryContainer=Color(0xFF303943),onTertiaryContainer=Color(0xFFF1F5F9),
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
    MaterialTheme(colorScheme=colors,shapes=Shapes(extraSmall=RoundedCornerShape(8.dp),small=RoundedCornerShape(12.dp),medium=RoundedCornerShape(18.dp),large=RoundedCornerShape(24.dp),extraLarge=RoundedCornerShape(30.dp))){
        CompositionLocalProvider(LocalContentColor provides Color(0xFFF2F5F9)) {
            ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(color=Color.Unspecified),content=content)
        }
    }
}
