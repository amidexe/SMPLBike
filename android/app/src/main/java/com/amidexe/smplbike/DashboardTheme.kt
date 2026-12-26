package com.amidexe.smplbike

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal val BikeCardRadius = 16.dp
internal val BikeSheetRadius = 28.dp
internal const val BikeDividerAlpha = 0.30f

@OptIn(ExperimentalTextApi::class)
private val Geist = FontFamily(
    Font(R.font.geist_variable, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.geist_variable, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
)

private val BikeShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(BikeCardRadius),
    extraLarge = RoundedCornerShape(24.dp),
)

private val BikeType = Typography().let { scale ->
    val face = TextStyle(
        fontFamily = Geist,
        fontSynthesis = FontSynthesis.None,
        fontFeatureSettings = "\"cv11\", \"ss01\", \"ss03\"",
    )
    Typography(
        displayLarge = scale.displayLarge.merge(face),
        displayMedium = scale.displayMedium.merge(face),
        displaySmall = scale.displaySmall.merge(face),
        headlineLarge = scale.headlineLarge.merge(face),
        headlineMedium = scale.headlineMedium.merge(face),
        headlineSmall = scale.headlineSmall.merge(face),
        titleLarge = scale.titleLarge.merge(face),
        titleMedium = scale.titleMedium.merge(face),
        titleSmall = scale.titleSmall.merge(face),
        bodyLarge = scale.bodyLarge.merge(face),
        bodyMedium = scale.bodyMedium.merge(face),
        bodySmall = scale.bodySmall.merge(face),
        labelLarge = scale.labelLarge.merge(face),
        labelMedium = scale.labelMedium.merge(face),
        labelSmall = scale.labelSmall.merge(face),
    )
}

@Composable
internal fun BikeTheme(dark: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val palette = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    // Keep secondary readings legible on a dashboard viewed outdoors.
    val foreground = lerp(palette.surface, palette.onSurface, if (dark) 0.88f else 0.84f)
    MaterialExpressiveTheme(
        colorScheme = palette.copy(
            onSurfaceVariant = foreground,
            primaryFixed = palette.primary,
            onPrimaryFixed = palette.onPrimary,
        ),
        shapes = BikeShapes,
        typography = BikeType,
        content = content,
    )
}
