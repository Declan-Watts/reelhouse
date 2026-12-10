package dev.wattz.plexui.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.decode.DataSource
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.DownloadArtwork
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.trailerTarget
import dev.wattz.plexui.ui.components.DpadHold
import dev.wattz.plexui.ui.kit.TitleArt
import dev.wattz.plexui.ui.theme.BackdropScrim
import dev.wattz.plexui.ui.theme.PlexBackdrop
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.backdropLayer
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import dev.wattz.plexui.ui.theme.rememberTrailerPlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

private val HeroTextWidth = 440.dp
private val HeroLogoWidth = 320.dp
private val HeroLogoHeight = 72.dp
private const val HeroTextFadeInMs = 100
private val HeroTextFadeSpec = tween<Float>(durationMillis = HeroTextFadeInMs, easing = PlexMotion.EnterEasing)
private val HeroReasonSpanStyle = SpanStyle(color = PlexColors.Accent)

private class HeroKeyRef(var value: String? = null)

/**
 * Google TV style Home header: the focused title's art fills the top of the screen (right-aligned,
 * faded only on the left and bottom) and its logo, reason/meta line and synopsis sit on the left.
 * Follows focus anywhere on Home (band and every row) once it rests [PlexMotion.Rest]; a held key
 * keeps cancelling the wait without recomposing this layer. Not focusable. The trailer only plays
 * while the resume card holds focus.
 */
@Composable
internal fun HomeHeroLayer(
    app: PlexUiApp,
    server: SelectedServer,
    band: TonightBand,
    rows: List<HomeRow>,
    focus: State<HomeFocusAnchor?>,
    geometry: HeroGeometry,
    previewsAllowedBase: Boolean,
    inRowsState: State<Boolean>,
    /** 0 at rest, 1 once focus is in the rows (draw-phase read, from the list scroll). */
    rowsProgress: () -> Float,
    onArtworkLoaded: ((DataSource) -> Unit)?,
) {
    val downloadArt = remember(app) { DownloadArtwork.shared(app.catalogRepository) }
    fun resolve(anchor: HomeFocusAnchor?): HomeHero? = anchor?.let {
        homeHeroForAnchor(it, band, rows, HomeSpotlightRow) { item -> downloadArt.peek(server.id, item) }
    }
    fun fallback(): HomeHero? = band.cards.firstOrNull()?.let(::bandHero)
        ?: (rows.firstOrNull { it is HomeRow.Media } as? HomeRow.Media)?.let { row ->
            row.row.items.firstOrNull()?.let { homeHero(it, row.title) }
        }

    // Read initial focus without subscribing HomeHeroLayer's composition scope to focus changes.
    var hero by remember {
        val initialAnchor = Snapshot.withoutReadObservation { focus.value }
        mutableStateOf(resolve(initialAnchor) ?: fallback())
    }
    LaunchedEffect(focus, band, rows) {
        var first = true
        snapshotFlow { focus.value }.collectLatest { anchor ->
            if (first) {
                first = false
                val resolved = resolve(anchor) ?: hero?.takeIf { anchor != null } ?: fallback()
                if (resolved != hero) hero = resolved
                return@collectLatest
            }
            delay(PlexMotion.Rest.toLong())
            if (DpadHold.isHeld()) DpadHold.held.first { !it }
            hero = resolve(anchor) ?: hero?.takeIf { anchor != null } ?: fallback()
        }
    }
    WarmTitleLogos(app = app, server = server, band = band, rows = rows, focus = focus)
    val current = hero ?: return

    val resume = band.resume
    val resumeFocused = remember(resume, focus) {
        derivedStateOf {
            val a = focus.value
            resume != null && a?.rowId == HomeSpotlightRow && a.key == BandResumeFocusKey
        }
    }
    val previewsAllowed = remember(previewsAllowedBase, inRowsState) {
        derivedStateOf { previewsAllowedBase && !inRowsState.value }
    }
    val trailerFocusKey by remember(resume, resumeFocused, previewsAllowed) {
        derivedStateOf { resume?.id?.takeIf { resumeFocused.value && previewsAllowed.value } }
    }
    val trailerTarget = remember(resume) { resume?.item?.trailerTarget() }
    val trailer = rememberTrailerPlayer(
        app = app,
        server = server,
        target = trailerTarget,
        focusKey = trailerFocusKey,
    )
    val showsResume = resume != null && current.item.ratingKey == resume.item.ratingKey
    val heroTrailer = trailer.takeIf { showsResume }
    val density = LocalDensity.current
    val liftPx = with(density) { geometry.textLift.dp.toPx() }
    val reducedMotion = rememberReducedMotion()
    val lowSpec = isLowSpecTv()

    // Single-slot HeroText with fast alpha-in (100ms Standard, 0ms LowSpec/reducedMotion) and no offscreen FBO.
    val textAlpha = remember { Animatable(1f) }
    val previousHeroKey = remember { HeroKeyRef() }
    val heroIdentity = "${current.item.ratingKey}|${current.reason.orEmpty()}|${current.line}"
    LaunchedEffect(heroIdentity, reducedMotion, lowSpec) {
        val isInitial = previousHeroKey.value == null
        val changed = previousHeroKey.value != heroIdentity
        previousHeroKey.value = heroIdentity
        if (isInitial || !changed || reducedMotion || lowSpec) {
            if (textAlpha.value != 1f) textAlpha.snapTo(1f)
        } else {
            textAlpha.snapTo(0f)
            textAlpha.animateTo(1f, HeroTextFadeSpec)
        }
    }

    Box(Modifier.fillMaxWidth().height(geometry.artHeight.dp)) {
        PlexBackdrop(
            imagePath = current.artPath,
            server = server,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(geometry.artWidth.dp, geometry.artHeight.dp)
                .backdropLayer(heroTrailer),
            trailer = heroTrailer,
            onImageSuccess = onArtworkLoaded,
            scrim = BackdropScrim.Hero,
        )
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(geometry.textBottom.dp)
            .graphicsLayer { translationY = -rowsProgress() * liftPx },
    ) {
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = PlexDimensions.SafeHorizontal)
                .width(HeroTextWidth)
                .graphicsLayer {
                    alpha = textAlpha.value
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
        ) {
            HeroText(current, server)
        }
    }
}

@Composable
private fun HeroText(hero: HomeHero, server: SelectedServer) {
    val item = hero.item
    Column {
        TitleArt(
            title = item.primaryTitle,
            logoUrl = remember(server, item.clearLogoPath) {
                homeImageUrl(server, item.clearLogoPath, HomeLogoWidth, HomeLogoHeight)
            },
            modifier = Modifier.height(HeroLogoHeight).width(HeroLogoWidth),
            maxWidth = HeroLogoWidth,
            maxHeight = HeroLogoHeight,
            textStyle = MaterialTheme.typography.headlineMedium,
            maxLines = 2,
            imageWidthPx = HomeLogoWidth,
            imageHeightPx = HomeLogoHeight,
        )
        val line = remember(hero) {
            buildAnnotatedString {
                hero.reason?.let { withStyle(HeroReasonSpanStyle) { append(it) } }
                if (hero.reason != null && hero.line.isNotEmpty()) append("  |  ")
                append(hero.line)
            }
        }
        if (line.isNotEmpty()) {
            Text(
                line,
                modifier = Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.titleMedium,
                color = PlexColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        hero.synopsis?.let {
            Text(
                it,
                modifier = Modifier.padding(top = 6.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = PlexColors.TextSoft,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        hero.hint?.let {
            Text(
                if (it == HeroHint.RESUME) HomeCopy.HINT_RESUME else HomeCopy.HINT_PICK,
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = PlexColors.TextMutedAA,
                maxLines = 1,
            )
        }
    }
}
