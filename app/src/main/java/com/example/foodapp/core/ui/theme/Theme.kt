package com.example.foodapp.core.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.example.foodapp.core.ui.motion.FoodAppMotionConfig
import com.example.foodapp.core.ui.motion.LocalFoodAppMotion
import com.example.foodapp.core.ui.motion.rememberFoodAppMotionConfig

private val FoodAppGreen = Color(0xFF0FB85B)
private val FoodAppOrange = Color(0xFFF3C024)
private val FoodAppBackground = Color(0xFF212121)
private val FoodAppSurface = Color(0xFF303030)
private val FoodAppSurfaceVariant = Color(0xFF3A3A3A)

private val FoodAppDarkColorScheme =
    darkColorScheme(
        primary = FoodAppGreen,
        onPrimary = Color.White,
        primaryContainer = Color(0xFF12462A),
        onPrimaryContainer = Color.White,
        secondary = FoodAppOrange,
        onSecondary = Color.Black,
        tertiary = FoodAppOrange,
        onTertiary = Color.Black,
        background = FoodAppBackground,
        onBackground = Color.White,
        surface = FoodAppSurface,
        onSurface = Color.White,
        surfaceVariant = FoodAppSurfaceVariant,
        onSurfaceVariant = Color(0xFFD6D6D6),
        error = FoodAppOrange,
        onError = Color.Black,
    )

@Composable
fun FoodAppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    motionConfigOverride: FoodAppMotionConfig? = null,
    content: @Composable () -> Unit,
) {
    val colorScheme =
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                val context = LocalContext.current
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }

            else -> FoodAppDarkColorScheme
        }
    val motionConfig = rememberFoodAppMotionConfig(overrideConfig = motionConfigOverride)

    CompositionLocalProvider(LocalFoodAppMotion provides motionConfig) {
        MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
    }
}
