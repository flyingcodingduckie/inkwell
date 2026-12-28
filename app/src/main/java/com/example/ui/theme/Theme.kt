package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.ai.IssueCategory

private val LightColorScheme = lightColorScheme(
    primary = EmeraldPrimary,
    onPrimary = OnEmerald,
    primaryContainer = MintContainer,
    onPrimaryContainer = OnMintContainer,
    secondary = InkSecondary,
    onSecondary = OnInkSecondary,
    secondaryContainer = WarmMistContainer,
    onSecondaryContainer = OnWarmMistContainer,
    tertiary = AmberTertiary,
    onTertiary = OnAmber,
    tertiaryContainer = AmberContainer,
    onTertiaryContainer = OnAmberContainer,
    background = PaperBackground,
    onBackground = OnPaper,
    surface = CardSurface,
    onSurface = OnPaper,
    surfaceVariant = SurfaceContainer,
    onSurfaceVariant = SlateMuted,
    surfaceContainerLowest = CardSurface,
    surfaceContainerLow = SurfaceLow,
    surfaceContainer = SurfaceContainer,
    surfaceContainerHigh = SurfaceHigh,
    surfaceContainerHighest = SurfaceHighest,
    outline = PaperOutline,
    outlineVariant = PaperOutlineVariant,
    error = ErrorCrimson,
    onError = Color.White,
    errorContainer = ErrorContainerLight,
    onErrorContainer = OnErrorContainerLight
)

private val DarkColorScheme = darkColorScheme(
    primary = JadePrimaryDark,
    onPrimary = OnJadeDark,
    primaryContainer = DeepForestContainer,
    onPrimaryContainer = OnDeepForest,
    secondary = SlateSecondaryDark,
    onSecondary = OnSlateDark,
    secondaryContainer = CharcoalContainer,
    onSecondaryContainer = OnCharcoalContainer,
    tertiary = OchreTertiaryDark,
    onTertiary = OnOchreDark,
    tertiaryContainer = OchreContainerDark,
    onTertiaryContainer = OnOchreContainerDark,
    background = ObsidianBackground,
    onBackground = ParchmentText,
    surface = SlateSurfaceDark,
    onSurface = ParchmentText,
    surfaceVariant = SurfaceContainerDark,
    onSurfaceVariant = AshMuted,
    surfaceContainerLowest = ObsidianBackground,
    surfaceContainerLow = SlateSurfaceDark,
    surfaceContainer = SurfaceContainerDark,
    surfaceContainerHigh = SurfaceHighDark,
    surfaceContainerHighest = SurfaceHighestDark,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    error = ErrorCoralDark,
    onError = Color(0xFF470C0C),
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Immutable
data class InkwellCategoryColors(
    val grammar: Color,
    val clarity: Color,
    val engagement: Color,
    val tone: Color
) {
    fun colorFor(category: IssueCategory): Color = when (category) {
        IssueCategory.GRAMMAR, IssueCategory.SPELLING -> grammar
        IssueCategory.CLARITY -> clarity
        IssueCategory.ENGAGEMENT -> engagement
        IssueCategory.TONE -> tone
    }
}

val LocalInkwellCategoryColors = staticCompositionLocalOf {
    InkwellCategoryColors(
        grammar = GrammarLight,
        clarity = ClarityLight,
        engagement = EngagementLight,
        tone = ToneLight
    )
}

@Composable
fun InkwellTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val categoryColors = if (darkTheme) {
        InkwellCategoryColors(
            grammar = GrammarDark,
            clarity = ClarityDark,
            engagement = EngagementDark,
            tone = ToneDark
        )
    } else {
        InkwellCategoryColors(
            grammar = GrammarLight,
            clarity = ClarityLight,
            engagement = EngagementLight,
            tone = ToneLight
        )
    }

    CompositionLocalProvider(LocalInkwellCategoryColors provides categoryColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content
        )
    }
}
