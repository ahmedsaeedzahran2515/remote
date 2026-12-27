package app.matrixremote.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.LayoutDirection
import app.matrixremote.data.Language
import app.matrixremote.data.ThemeMode
import java.util.Locale

private val Light = lightColorScheme(
    primary = Color(0xFF0E5A66), onPrimary = Color.White,
    primaryContainer = Color(0xFFC9E7EC), onPrimaryContainer = Color(0xFF062F36),
    secondary = Color(0xFF8A5300), onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDDB3), onSecondaryContainer = Color(0xFF2C1700),
    background = Color(0xFFF6F7F9), onBackground = Color(0xFF161C1E),
    surface = Color(0xFFF6F7F9), onSurface = Color(0xFF161C1E),
    surfaceVariant = Color(0xFFDFE5E8), onSurfaceVariant = Color(0xFF3F484B),
    surfaceContainer = Color(0xFFFFFFFF), surfaceContainerHigh = Color(0xFFE9EDF0),
    outline = Color(0xFF6F797C), error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8AD1DE), onPrimary = Color(0xFF00363F),
    primaryContainer = Color(0xFF12444E), onPrimaryContainer = Color(0xFFC9E7EC),
    secondary = Color(0xFFF0B45C), onSecondary = Color(0xFF452B00),
    secondaryContainer = Color(0xFF5F3E05), onSecondaryContainer = Color(0xFFFFDDB3),
    background = Color(0xFF0F1416), onBackground = Color(0xFFDFE3E5),
    surface = Color(0xFF0F1416), onSurface = Color(0xFFDFE3E5),
    surfaceVariant = Color(0xFF333B3E), onSurfaceVariant = Color(0xFFBFC8CB),
    surfaceContainer = Color(0xFF1A2124), surfaceContainerHigh = Color(0xFF283034),
    outline = Color(0xFF899295), error = Color(0xFFFFB4AB),
)

/** يبقي الـ Activity في سلسلة الـ context ويغير الموارد فقط، فتعمل الـ launchers كالمعتاد. */
private class LocalizedContext(base: Context, private val localized: Resources) : ContextWrapper(base) {
    override fun getResources(): Resources = localized
}

@Composable
fun AppTheme(language: Language, theme: ThemeMode, content: @Composable () -> Unit) {
    val base = LocalContext.current
    val current = LocalConfiguration.current
    val localized = remember(base, current, language) {
        val config = Configuration(current)
        config.setLocale(Locale.forLanguageTag(if (language == Language.AR) "ar" else "en"))
        LocalizedContext(base, base.createConfigurationContext(config).resources)
    }
    val dark = when (theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    CompositionLocalProvider(
        LocalContext provides localized,
        LocalResources provides localized.resources,
        LocalConfiguration provides localized.resources.configuration,
        LocalLayoutDirection provides if (language == Language.AR) LayoutDirection.Rtl else LayoutDirection.Ltr,
    ) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
    }
}
