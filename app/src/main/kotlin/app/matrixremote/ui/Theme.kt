package app.matrixremote.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.matrixremote.R
import app.matrixremote.data.Language
import app.matrixremote.data.LocalText
import app.matrixremote.data.ThemeMode
import java.util.Locale

// لون العلامة برتقالي الجمر: الأشعة تحت الحمراء. الباقي رمادي هادئ حتى تبقى الأزرار هي الظاهرة.
private val Light = lightColorScheme(
    primary = Color(0xFFC2410C), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE4D8), onPrimaryContainer = Color(0xFF5B1B03),
    secondary = Color(0xFF4A5160), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE2E5EC), onSecondaryContainer = Color(0xFF1C2028),
    background = Color(0xFFF3F4F7), onBackground = Color(0xFF14161B),
    surface = Color(0xFFF3F4F7), onSurface = Color(0xFF14161B),
    surfaceVariant = Color(0xFFE2E5EC), onSurfaceVariant = Color(0xFF555B68),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAFBFC),
    surfaceContainer = Color(0xFFFFFFFF), surfaceContainerHigh = Color(0xFFE8EAF0), surfaceContainerHighest = Color(0xFFDCDFE7),
    outline = Color(0xFF8A90A0), outlineVariant = Color(0xFFD3D7E0), error = Color(0xFFB91C1C),
    errorContainer = Color(0xFFFDE2E2), onErrorContainer = Color(0xFF7F1212),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFFF8556), onPrimary = Color(0xFF2E0E02),
    primaryContainer = Color(0xFF43200F), onPrimaryContainer = Color(0xFFFFD9C9),
    secondary = Color(0xFFBAC1CF), onSecondary = Color(0xFF1C2028),
    secondaryContainer = Color(0xFF2A2F3A), onSecondaryContainer = Color(0xFFE2E5EC),
    background = Color(0xFF0C0D11), onBackground = Color(0xFFECEEF3),
    surface = Color(0xFF0C0D11), onSurface = Color(0xFFECEEF3),
    surfaceVariant = Color(0xFF2A2F3A), onSurfaceVariant = Color(0xFFA2A9B8),
    surfaceContainerLowest = Color(0xFF08090C), surfaceContainerLow = Color(0xFF111318),
    surfaceContainer = Color(0xFF16181F), surfaceContainerHigh = Color(0xFF22252E), surfaceContainerHighest = Color(0xFF2E323D),
    outline = Color(0xFF6D7484), outlineVariant = Color(0xFF2E323D), error = Color(0xFFFF7B72),
    errorContainer = Color(0xFF441818), onErrorContainer = Color(0xFFFFDAD6),
)

private val AppFont = FontFamily(
    Font(R.font.app_regular, FontWeight.Normal), Font(R.font.app_medium, FontWeight.Medium), Font(R.font.app_semibold, FontWeight.SemiBold),
)

private fun type(size: Int, line: Int, weight: FontWeight) = TextStyle(fontFamily = AppFont, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

private val AppType = Typography(
    headlineLarge = type(32, 42, FontWeight.SemiBold), headlineMedium = type(26, 36, FontWeight.SemiBold), headlineSmall = type(22, 32, FontWeight.SemiBold),
    titleLarge = type(20, 30, FontWeight.SemiBold), titleMedium = type(16, 26, FontWeight.SemiBold), titleSmall = type(14, 22, FontWeight.SemiBold),
    bodyLarge = type(16, 27, FontWeight.Normal), bodyMedium = type(14, 23, FontWeight.Normal), bodySmall = type(12, 19, FontWeight.Normal),
    labelLarge = type(14, 21, FontWeight.Medium), labelMedium = type(12, 18, FontWeight.Medium), labelSmall = type(11, 16, FontWeight.Medium),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(14.dp), medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(30.dp),
)

/** نصوص معدّلة من لوحة التحكم فوق نصوص التطبيق. */
@Suppress("DEPRECATION")
private class EditedResources(base: Resources, private val texts: Map<Int, String>) : Resources(base.assets, base.displayMetrics, base.configuration) {
    override fun getText(id: Int): CharSequence = texts[id] ?: super.getText(id)
    override fun getString(id: Int): String = texts[id] ?: super.getString(id)
}

private val PLACEHOLDER = Regex("%(?:[0-9]+[$])?[a-zA-Z%]")

/** التعديل يُقبل فقط بنفس رموز الأصل (مثل %1$s)، وإلا توقف التطبيق عند عرضه. */
private fun marks(s: String): List<String>? =
    PLACEHOLDER.findAll(s).map { it.value }.sorted().toList().takeIf { m -> s.count { it == '%' } == m.sumOf { x -> x.count { it == '%' } } }

@SuppressLint("DiscouragedApi")
internal fun edited(base: Resources, texts: Map<String, LocalText>, language: Language): Resources {
    val pkg = base.getResourcePackageName(R.string.app_name)
    val byId = HashMap<Int, String>()
    for ((key, value) in texts) {
        val id = base.getIdentifier(key, "string", pkg)
        val text = value.of(language)
        val marks = marks(text)
        if (id != 0 && text.isNotBlank() && marks != null && marks == marks(base.getString(id))) byId[id] = text
    }
    return if (byId.isEmpty()) base else EditedResources(base, byId)
}

/** يبقي الـ Activity في سلسلة الـ context ويغير الموارد فقط، فتعمل الـ launchers كالمعتاد. */
private class LocalizedContext(base: Context, private val localized: Resources) : ContextWrapper(base) {
    override fun getResources(): Resources = localized
}

@Composable
fun AppTheme(language: Language, theme: ThemeMode, texts: Map<String, LocalText> = emptyMap(), content: @Composable () -> Unit) {
    val base = LocalContext.current
    val current = LocalConfiguration.current
    val localized = remember(base, current, language, texts) {
        val config = Configuration(current)
        config.setLocale(Locale.forLanguageTag(if (language == Language.AR) "ar" else "en"))
        LocalizedContext(base, edited(base.createConfigurationContext(config).resources, texts, language))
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
        MaterialTheme(if (dark) Dark else Light, shapes = AppShapes, typography = AppType, content = content)
    }
}
