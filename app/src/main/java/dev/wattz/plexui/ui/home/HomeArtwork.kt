package dev.wattz.plexui.ui.home

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.decode.DataSource
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowRgb565
import coil3.size.Precision
import coil3.size.Scale
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.HomeArt
import dev.wattz.plexui.data.HomeSnapshot
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.data.homeArtDescriptor
import dev.wattz.plexui.ui.components.DpadHold
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.backdropDimensions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

internal val HomeContinueWidth = 200.dp
internal val HomeContinueHeight = 112.5.dp
internal const val HomeContinueImageWidth = 420
internal const val HomeContinueImageHeight = 236
internal const val HomeBackdropWidth = 1280
internal const val HomeBackdropHeight = 720
internal const val HomeLogoWidth = 420
internal const val HomeLogoHeight = 126

internal fun homeImageUrl(server: SelectedServer, path: String?, width: Int, height: Int): String? =
    buildTranscodePhotoUrl(server.baseUrl, path, server.accessToken, width, height)

internal fun homeCardPixelSize(density: Float): Pair<Int, Int> =
    (HomeContinueWidth.value * density).roundToInt().coerceAtLeast(1) to
        (HomeContinueHeight.value * density).roundToInt().coerceAtLeast(1)

internal fun visibleHomeContinueCards(viewportWidthDp: Float): Int {
    val gap = PlexDimensions.GapPoster.value
    val available = viewportWidthDp - PlexDimensions.SafeHorizontal.value * 2f
    return ((available + gap) / (HomeContinueWidth.value + gap)).toInt().coerceAtLeast(1)
}

/**
 * Collects the first-screen artwork descriptors (Spotlight backdrop, Spotlight clearLogo,
 * and visible Continue Watching cards) from a saved snapshot.
 */
internal fun startupHomeArtwork(snapshot: HomeSnapshot): List<HomeArt> {
    val continueItems = snapshot.libraryRows
        .firstOrNull { it.id == PlexServerApi.ROW_CONTINUE_WATCHING }
        ?.items
        .orEmpty()
    val fallbackHeroItem = continueItems.firstOrNull()
        ?: snapshot.libraryRows.firstOrNull()?.items?.firstOrNull()
    val heroArt = snapshot.heroArt
        ?: homeArtDescriptor(fallbackHeroItem?.artPath, HomeBackdropWidth, HomeBackdropHeight)
    val heroLogo = snapshot.heroLogo
        ?: homeArtDescriptor(fallbackHeroItem?.clearLogoPath, HomeLogoWidth, HomeLogoHeight)
    val continueArt = snapshot.continueArt.ifEmpty {
        continueItems.take(4).mapNotNull {
            homeArtDescriptor(it.landscapePath ?: it.artPath, HomeContinueImageWidth, HomeContinueImageHeight)
        }
    }
    return (listOfNotNull(heroArt, heroLogo) + continueArt).distinct()
}

internal enum class HomeArtRole {
    Backdrop,
    Logo,
    ContinueCard,
}

@Immutable
internal data class WarmArtTarget(
    val art: HomeArt,
    val role: HomeArtRole,
    val targetWidthPx: Int,
    val targetHeightPx: Int,
    val scale: Scale,
)

internal fun homeArtRole(art: HomeArt): HomeArtRole = when {
    (art.width == HomeBackdropWidth && art.height == HomeBackdropHeight) ||
        (art.width == 960 && art.height == 540) -> HomeArtRole.Backdrop
    art.width == HomeLogoWidth && art.height == HomeLogoHeight -> HomeArtRole.Logo
    else -> HomeArtRole.ContinueCard
}

internal fun planStartupWarmArtwork(
    artwork: List<HomeArt>,
    viewportWidthDp: Float,
    density: Float,
    lowSpec: Boolean = false,
): List<WarmArtTarget> {
    val visibleCards = visibleHomeContinueCards(viewportWidthDp)
    val (cardWidthPx, cardHeightPx) = homeCardPixelSize(density)
    val (backdropWidthPx, backdropHeightPx) = backdropDimensions(lowSpec)
    val backdrop = artwork.filter { homeArtRole(it) == HomeArtRole.Backdrop }.take(1)
    val logo = artwork.filter { homeArtRole(it) == HomeArtRole.Logo }.take(1)
    val cards = artwork.filter { homeArtRole(it) == HomeArtRole.ContinueCard }.take(visibleCards)
    return (backdrop + logo + cards).distinct().map { art ->
        when (val role = homeArtRole(art)) {
            HomeArtRole.Backdrop -> {
                val sizedArt = if (art.width == backdropWidthPx && art.height == backdropHeightPx) {
                    art
                } else {
                    art.copy(width = backdropWidthPx, height = backdropHeightPx)
                }
                WarmArtTarget(sizedArt, role, backdropWidthPx, backdropHeightPx, Scale.FILL)
            }
            HomeArtRole.Logo -> WarmArtTarget(art, role, HomeLogoWidth, HomeLogoHeight, Scale.FIT)
            HomeArtRole.ContinueCard -> WarmArtTarget(art, role, cardWidthPx, cardHeightPx, Scale.FILL)
        }
    }
}

/** Cards each side of the focused card whose logos Home warms, so the hero logo is usually cached. */
internal const val HomeLogoNeighbours = 3
internal const val HomeLogoWarmDebounceMs = 150L

/**
 * clearLogo paths Home warms: every band card, the first Continue Watching cards, and the focused
 * card's row neighbours (the hero follows focus there).
 */
internal fun homeLogoWarmPaths(band: TonightBand, rows: List<HomeRow>, anchor: HomeFocusAnchor?): List<String> {
    val continueItems = (rows.firstOrNull { it.id == PlexServerApi.ROW_CONTINUE_WATCHING } as? HomeRow.Media)
        ?.row?.items.orEmpty().take(4)
    val focusedRow = rows.firstOrNull { it.id == anchor?.rowId } as? HomeRow.Media
    val neighbours = if (focusedRow != null && anchor != null) {
        val items = focusedRow.row.items
        val index = resolveHomeRowItemIndex(focusedRow.id, items, anchor)
        if (index < 0) emptyList() else items.subList(
            (index - HomeLogoNeighbours).coerceAtLeast(0),
            (index + HomeLogoNeighbours + 1).coerceAtMost(items.size),
        )
    } else {
        emptyList()
    }
    return (band.cards.map { it.item } + continueItems + neighbours).mapNotNull { it.clearLogoPath }.distinct()
}

/**
 * Loads Home's title logos into the image cache at the size [TitleArt] asks for, once per raw path.
 * Reads [focus] via [snapshotFlow] with a debounce and pauses during held D-pad scrolling so
 * neighbor logo decodes never compete with visible card decodes.
 */
@Composable
internal fun WarmTitleLogos(
    app: PlexUiApp,
    server: SelectedServer,
    band: TonightBand,
    rows: List<HomeRow>,
    focus: State<HomeFocusAnchor?>,
) {
    val warmed = remember(server.id) { HashSet<String>() }
    LaunchedEffect(app, server.id, band, rows, focus) {
        val loader = SingletonImageLoader.get(app)
        snapshotFlow { focus.value }.collectLatest { anchor ->
            delay(HomeLogoWarmDebounceMs)
            if (DpadHold.isHeld()) DpadHold.held.first { !it }
            val paths = withContext(Dispatchers.Default) {
                homeLogoWarmPaths(band, rows, anchor)
            }
            val fresh = ArrayList<String>()
            for (path in paths) {
                if (warmed.add(path)) fresh.add(path)
            }
            if (fresh.isEmpty()) return@collectLatest
            val requests = withContext(Dispatchers.Default) {
                fresh.mapNotNull { path ->
                    val url = homeImageUrl(server, path, HomeLogoWidth, HomeLogoHeight) ?: return@mapNotNull null
                    ImageRequest.Builder(app)
                        .data(url)
                        .size(HomeLogoWidth, HomeLogoHeight)
                        .scale(Scale.FIT)
                        .precision(Precision.INEXACT)
                        .allowRgb565(false)
                        .build()
                }
            }
            for (request in requests) {
                loader.enqueue(request)
            }
        }
    }
}

internal fun warmHomeSnapshotArtwork(
    app: PlexUiApp,
    server: SelectedServer,
    artwork: List<HomeArt>,
    paint: HomeStartupPaint,
    viewportWidthDp: Float = app.resources.displayMetrics.let { it.widthPixels / it.density.coerceAtLeast(1f) },
    density: Float = app.resources.displayMetrics.density.coerceAtLeast(1f),
) {
    if (paint.savedArtDecoded || artwork.isEmpty()) return
    val targets = planStartupWarmArtwork(
        artwork = artwork,
        viewportWidthDp = viewportWidthDp,
        density = density,
        lowSpec = app.lowMemoryDevice,
    )
    val requests = targets.mapNotNull { target ->
        val url = homeImageUrl(server, target.art.path, target.art.width, target.art.height) ?: return@mapNotNull null
        ImageRequest.Builder(app)
            .data(url)
            .size(target.targetWidthPx, target.targetHeightPx)
            .scale(target.scale)
            .precision(Precision.INEXACT)
            .allowRgb565(target.role != HomeArtRole.Logo)
            .build()
    }
    if (requests.isEmpty()) return
    if (!paint.claimWarmStart()) return
    logHomeTiming("saved_art_warm_start", detail = "count=${requests.size}")
    val job = app.startupScope.launch(Dispatchers.IO) {
        val loader = SingletonImageLoader.get(app)
        val memHits = AtomicInteger(0)
        val diskHits = AtomicInteger(0)
        val netHits = AtomicInteger(0)
        val errors = AtomicInteger(0)
        requests.map { request ->
            async(Dispatchers.IO) {
                when (val result = loader.execute(request)) {
                    is SuccessResult -> when (result.dataSource) {
                        DataSource.MEMORY_CACHE, DataSource.MEMORY -> memHits.incrementAndGet()
                        DataSource.DISK -> diskHits.incrementAndGet()
                        DataSource.NETWORK -> netHits.incrementAndGet()
                    }
                    is ErrorResult -> {
                        errors.incrementAndGet()
                        logHomeTiming("saved_art_error")
                    }
                }
            }
        }.awaitAll()
        if (!paint.savedArtDecoded) {
            paint.savedArtDecoded = true
            logHomeTiming(
                "saved_art_decoded",
                detail = "memory=${memHits.get()} disk=${diskHits.get()} network=${netHits.get()} errors=${errors.get()}",
            )
        }
    }
    paint.attachWarmJob(job)
}

@Composable
internal fun WarmHomeArtwork(
    app: PlexUiApp,
    server: SelectedServer,
    artwork: List<HomeArt>,
    viewportWidth: Dp,
    paint: HomeStartupPaint,
) {
    val density = LocalDensity.current.density
    LaunchedEffect(app, server.id, artwork, viewportWidth, density, paint) {
        if (!paint.warmStarted && !paint.savedArtDecoded && artwork.isNotEmpty()) {
            warmHomeSnapshotArtwork(
                app = app,
                server = server,
                artwork = artwork,
                paint = paint,
                viewportWidthDp = viewportWidth.value,
                density = density,
            )
        }
    }
}

@Stable
internal class HomeStartupPaint {
    @Volatile var drawn = false
    @Volatile var savedRowsDrawn = false
    @Volatile var savedArtDecoded = false
    @Volatile var firstArtworkDrawn = false
    private val warmClaimed = AtomicBoolean(false)
    val warmStarted: Boolean get() = warmClaimed.get()
    var firstArtworkReady by mutableStateOf(false)
        private set
    @Volatile var firstArtworkSource: DataSource? = null
        private set
    @Volatile private var warmJob: Job? = null

    fun claimWarmStart(): Boolean = warmClaimed.compareAndSet(false, true)

    fun recordArtworkLoaded(source: DataSource) {
        if (firstArtworkSource == null) {
            firstArtworkSource = source
        }
        if (!firstArtworkReady) {
            firstArtworkReady = true
        }
    }

    fun attachWarmJob(job: Job) {
        warmJob = job
    }

    fun cancelWarm() {
        warmJob?.cancel()
        warmJob = null
    }
}

internal fun Modifier.homeStartupPaint(
    paint: HomeStartupPaint,
    savedRows: Boolean,
): Modifier = drawWithContent {
    drawContent()
    val artworkReady = paint.firstArtworkReady
    val needFirstDraw = !paint.drawn
    val needSavedRows = savedRows && !paint.savedRowsDrawn
    val needFirstArt = artworkReady && !paint.firstArtworkDrawn
    if (!needFirstDraw && !needSavedRows && !needFirstArt) return@drawWithContent
    val elapsed = SystemClock.elapsedRealtime()
    if (needFirstDraw) {
        paint.drawn = true
        logHomeTiming("home_first_draw", elapsed)
    }
    if (needSavedRows) {
        paint.savedRowsDrawn = true
        logHomeTiming("saved_rows_drawn", elapsed)
    }
    if (needFirstArt) {
        paint.firstArtworkDrawn = true
        logHomeTiming("first_artwork_drawn", elapsed, detail = "source=${paint.firstArtworkSource?.name ?: "UNKNOWN"}")
    }
}

internal fun logHomeTiming(
    mark: String,
    elapsedMs: Long = SystemClock.elapsedRealtime(),
    detail: String? = null,
) {
    val suffix = if (detail.isNullOrBlank()) "" else " $detail"
    Log.i("ReelhouseHome", "$mark elapsedMs=$elapsedMs$suffix")
}
