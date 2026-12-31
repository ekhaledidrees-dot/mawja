package com.khaled.mawja

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.booleanResource
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp

// تباعد Material الافتراضي بين الحروف يفكّ اتصال الحروف العربية، فنصفّره في كل الأنماط.
private val Plex = FontFamily(
    Font(R.font.plex_regular, FontWeight.Normal),
    Font(R.font.plex_semibold, FontWeight.SemiBold),
)

private fun TextStyle.joined() = copy(
    letterSpacing = 0.sp,
    fontFamily = Plex,
    fontWeight = if ((fontWeight ?: FontWeight.Normal) >= FontWeight.Medium) FontWeight.SemiBold else FontWeight.Normal,
)

/** لون الحكم على الإشارة والاتصال، منفصل عن لون العلامة. */
@Composable
fun Quality.color(): Color {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return when (this) {
        Quality.Excellent, Quality.Good -> if (dark) Color(0xFF6FD99A) else Color(0xFF17803D)
        Quality.Fair -> if (dark) Color(0xFFF2C14E) else Color(0xFF946000)
        Quality.Weak, Quality.VeryWeak -> if (dark) Color(0xFFFF9A85) else Color(0xFFC0341D)
        Quality.None -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

private val ArabicTypography = Typography().run {
    copy(
        displayLarge = displayLarge.joined(), displayMedium = displayMedium.joined(), displaySmall = displaySmall.joined(),
        headlineLarge = headlineLarge.joined(), headlineMedium = headlineMedium.joined(), headlineSmall = headlineSmall.joined(),
        titleLarge = titleLarge.joined(), titleMedium = titleMedium.joined(), titleSmall = titleSmall.joined(),
        bodyLarge = bodyLarge.joined(), bodyMedium = bodyMedium.joined(), bodySmall = bodySmall.joined(),
        labelLarge = labelLarge.joined(), labelMedium = labelMedium.joined(), labelSmall = labelSmall.joined(),
    )
}

@Composable
fun AppTheme(dark: Boolean, content: @Composable () -> Unit) {
    val brand = colorResource(R.color.brand)
    val onBrand = colorResource(R.color.on_brand)
    val soft = lerp(brand, Color.White, 0.55f)
    val scheme = if (dark) {
        darkColorScheme(
            primary = soft,
            onPrimary = Color(0xFF10131B),
            secondary = soft,
            secondaryContainer = lerp(brand, Color.Black, 0.18f),
            onSecondaryContainer = Color.White,
            background = Color(0xFF10131B),
            surface = Color(0xFF10131B),
            surfaceContainerLow = Color(0xFF1A1E29),
            surfaceContainer = Color(0xFF1A1E29),
            onSurfaceVariant = Color(0xFFB4BBCC),
            surfaceContainerHigh = Color(0xFF242936),
        )
    } else {
        lightColorScheme(
            primary = brand,
            onPrimary = onBrand,
            secondary = brand,
            secondaryContainer = lerp(brand, Color.White, 0.85f),
            onSecondaryContainer = lerp(brand, Color.Black, 0.6f),
            background = Color(0xFFFAFBFE),
            surface = Color(0xFFFAFBFE),
            surfaceContainerLow = Color(0xFFFAFBFE),
            surfaceContainer = Color(0xFFEEF1F8),
            onSurfaceVariant = Color(0xFF535B6E),
            surfaceContainerHigh = Color(0xFFE4E8F2),
        )
    }
    val direction = if (booleanResource(R.bool.is_rtl)) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        MaterialTheme(colorScheme = scheme, typography = ArabicTypography, content = content)
    }
}
