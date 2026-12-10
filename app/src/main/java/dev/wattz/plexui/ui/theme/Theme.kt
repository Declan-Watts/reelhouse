package dev.wattz.plexui.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import dev.wattz.plexui.R

object PlexColors {
    val Background = Color(0xFF0F1117)
    val Surface = Color(0xFF1A1D26)
    val RaisedSurface = Color(0xFF2B3142)
    val RaisedSurface2 = Color(0xFF363D52)
    val TextPrimary = Color(0xFFF4F1EA)
    val TextMuted = Color(0xFF8A91A5)
    val TextMutedAA = Color(0xFFA7AEC0)
    val Accent = Color(0xFFFF5C39)
    val Line = Color(0x1AF4F1EA)
    val Scrim = Color(0xC70F1117)
    val Glass = Color(0xE614171F)

    /** Softer body ink for longer copy inside dialogs and option rows. */
    val TextSoft = Color(0xFFD9D5CB)
    /** Ink for destructive actions at rest. Focus on a destructive control is cream like any other. */
    val Danger = Color(0xFFFFB9AD)

    /* DS-A Marquee (round 2). Coral is for the primary action and progress only. */
    /** Ink on a coral fill (primary buttons, the play badge). */
    val AccentInk = Color(0xFFFFF8F2)
    /** Quietest readable ink: counts, hints, timestamps. Same as [TextMuted]. */
    val TextDim = Color(0xFF8A91A5)

    /* Status colours: one meaning each, used for badges, dots and progress fills. */
    /** Ready to watch / done: a cream tick. */
    val StatusReady = Color(0xFFF4F1EA)
    /** Waiting, looking, queued: amber. */
    val StatusWaiting = Color(0xFFF2B84B)
    /** Failed: soft red. */
    val StatusFailed = Color(0xFFFF8A7A)

    /** The header once content has scrolled under it: fully opaque, never a translucent layer. */
    val HeaderSolid = Background
    /** Opaque panel fill (menus, side panels, sheets). Never a full-screen scrim. */
    val PanelFill = Color(0xFF161922)
    /** Fill of a badge over art. */
    val BadgeFill = Color(0xDB0A0B0F)
    /** Hairline of an outlined badge. */
    val BadgeEdge = Color(0x61F4F1EA)

    /*
     * Glass controls (R4). Every non-primary control rests on the same faint neutral tint with one
     * hairline, so the backdrop shows through. Focus is always the cream fill with dark ink.
     * No blur: it costs frames on TV GPUs. Mirrored in web/src/styles/tokens.css.
     */
    val GlassFill = Color(0x6B33353B)
    val GlassEdge = Color(0x2EF4F1EA)
    /** Fill of a selected chip or segment that does not hold focus. */
    val GlassSelected = Color(0x2EF4F1EA)
    /** Focus is cream and only focus is cream: fill on text controls, ring on art. */
    val FocusFill = TextPrimary
    val FocusInk = Background
    val FocusRing = TextPrimary
    /** The one selected mark: a coral underline (tabs, chips, segments) or bar (list rows). */
    val SelectedMark = Accent
}

object PlexDimensions {
    /** DS-A spacing grid: every gap and padding is a multiple of 8 dp (4 dp for hairline nudges). */
    val Grid = 8.dp
    val SafeHorizontal = 48.dp
    val SafeTop = 27.dp
    val FocusBorderWidth = 3.dp
    /** Gap between a coral primary control and its cream focus ring. */
    val FocusRingGap = 3.dp
    const val FocusScale = 1.04f
    const val FocusScaleCard = 1.04f
    const val FocusScaleButton = 1.04f
    const val FocusScaleRow = 1.02f
    const val FocusScaleNone = 1.0f

    /** Width of the glass outline and of dividers. */
    val Hairline = 1.dp
    /** Height of buttons and round icon buttons. Chips use [ChipHeight]. */
    val ControlHeight = 44.dp
    val ControlHeightLarge = 52.dp
    val ChipHeight = 34.dp
    val BadgeHeight = 24.dp

    /** The selected mark: 3 dp tall, 22 dp wide under tabs, inset under chips. */
    val SelectedMarkHeight = 3.dp
    val SelectedMarkWidth = 22.dp

    /*
     * Radii. Free-standing controls (buttons, chips, tabs, toasts) are capsules like the header.
     * Content keeps corners: badges 6, rows inside panels 8, cards 10, panels 12, dialogs 18.
     */
    val RadiusBadge = 6.dp
    val RadiusChip = 6.dp
    val RadiusControl = 8.dp
    val RadiusCard = 10.dp
    val RadiusArtLarge = 12.dp
    val RadiusPanel = 12.dp
    val RadiusDialog = 18.dp

    val GapPoster = 12.dp
    val GapLandscape = 16.dp
}

/**
 * Density shared by TV and web (web/src/ui/kit/density.ts). Every poster grid and its skeleton
 * use [PosterGridColumns]; a row of posters shows the same count across the safe area.
 */
object PlexDensity {
    const val PosterGridColumns = 7
    const val LandscapeGridColumns = 4
    const val GenreGridColumns = 4
}

/**
 * DS-A type scale: 64 / 40 / 28 / 20 / 18 / 16 / 14. The TV floor is 16 sp for body copy and 18 sp
 * for captions under art; 14 sp is only for badges, counts and other short labels.
 * These map onto MaterialTheme.typography: Display = displayLarge, H1 = displayMedium,
 * H2 = headlineMedium, H3 = titleLarge, Caption = titleMedium, Body = bodyLarge, Small = bodyMedium.
 */
object PlexType {
    val Display = 64.sp
    val H1 = 40.sp
    val H2 = 28.sp
    val H3 = 20.sp
    val Caption = 18.sp
    val Body = 16.sp
    val Small = 14.sp
}

val OutfitFontFamily = FontFamily(
    Font(R.font.outfit_regular, FontWeight.Normal),
    Font(R.font.outfit_semibold, FontWeight.SemiBold),
)

/** Pre-built small label and caption variants so hot paths avoid per-composition TextStyle.copy(). */
object PlexTextStyles {
    val MicroBadge = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        color = PlexColors.TextPrimary,
    )
    val CaptionSmall = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        color = PlexColors.TextMutedAA,
    )
    val LabelSmall13 = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = PlexColors.TextPrimary,
    )
    val CardSubtitle = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = PlexColors.TextMuted,
    )
    val LabelMediumSemiBold = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        color = PlexColors.TextPrimary,
    )
    val CardTitle = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        color = PlexColors.TextPrimary,
    )
    val LabelSemiBold15 = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 18.sp,
        color = PlexColors.TextPrimary,
    )
    val ToastText = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        color = PlexColors.TextPrimary,
    )
    val BodyLargeSemiBold = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        color = PlexColors.TextPrimary,
    )
    val BrandWordmark = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.2).sp,
        color = PlexColors.TextPrimary,
    )
    val GenreTitle = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp,
        color = PlexColors.TextPrimary,
    )
}

private val PlexColorScheme = darkColorScheme(
    primary = PlexColors.TextPrimary,
    onPrimary = PlexColors.Background,
    secondary = PlexColors.RaisedSurface,
    onSecondary = PlexColors.TextPrimary,
    background = PlexColors.Background,
    onBackground = PlexColors.TextPrimary,
    surface = PlexColors.Surface,
    onSurface = PlexColors.TextPrimary,
    surfaceVariant = PlexColors.RaisedSurface,
    onSurfaceVariant = PlexColors.TextMuted,
    border = PlexColors.RaisedSurface,
)

private val PlexTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 64.sp,
        lineHeight = 70.sp,
        letterSpacing = (-0.6).sp,
        color = PlexColors.TextPrimary,
    ),
    displayMedium = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 40.sp,
        lineHeight = 46.sp,
        letterSpacing = (-0.4).sp,
        color = PlexColors.TextPrimary,
    ),
    headlineMedium = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.2).sp,
        color = PlexColors.TextPrimary,
    ),
    titleLarge = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        color = PlexColors.TextPrimary,
    ),
    titleMedium = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        color = PlexColors.TextPrimary,
    ),
    bodyLarge = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        color = PlexColors.TextPrimary,
    ),
    bodyMedium = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        color = PlexColors.TextMutedAA,
    ),
    labelLarge = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 20.sp,
        color = PlexColors.TextPrimary,
    ),
    labelMedium = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        color = PlexColors.TextPrimary,
    ),
    labelSmall = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        color = PlexColors.TextMutedAA,
    ),
)

@Composable
fun PlexUiTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = PlexColorScheme,
        typography = PlexTypography,
        content = content,
    )
}
