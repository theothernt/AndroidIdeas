package com.neilturner.playerexp.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.neilturner.playerexp.R
import com.neilturner.playerexp.data.plex.displayTitle
import com.neilturner.playerexp.ui.viewmodels.PlexOnDeckShelves
import com.neilturner.playerexp.ui.viewmodels.PlexOnDeckUiState
import com.neilturner.playerexp.ui.viewmodels.PlexOnDeckViewModel
import coil3.compose.AsyncImage
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The Plex home screen's row transition, rebuilt on this app's own shelves.
 *
 * It exists to study the motion rather than to be a home screen: pressing a card does nothing, and
 * the hero shows the focused item's poster after the D-pad has been still for 400 ms, and stays
 * flat while the focus moves, because the On Deck shelves do not carry Plex's wide artwork.
 * Everything that moves, and when, is the point — see [PlexHomeMotionSpec] for what was measured
 * and where the numbers came from.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PlexHomeMotionScreen(
    modifier: Modifier = Modifier,
    viewModel: PlexOnDeckViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val posterSize = rememberPosterSize()
    val spec = remember { PlexHomeMotionSpec() }

    // Keyed on the size so a resolution change re-asks Plex for posters at the new size.
    LaunchedEffect(posterSize) {
        viewModel.loadOnDeck(posterSize.pixels)
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        when (val current = state) {
            is PlexOnDeckUiState.Loading -> CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary
            )

            is PlexOnDeckUiState.NotAuthorised -> StatusMessage(
                text = stringResource(R.string.plex_on_deck_not_authorised)
            )

            is PlexOnDeckUiState.Error -> StatusMessage(text = current.message)

            is PlexOnDeckUiState.Success -> {
                val continueWatching = stringResource(R.string.plex_on_deck_continue_watching)
                val latestEpisodes = stringResource(R.string.plex_on_deck_latest_episodes)
                val latestMovies = stringResource(R.string.plex_on_deck_latest_movies)
                val shelves = remember(current.shelves, continueWatching, latestEpisodes, latestMovies) {
                    current.shelves.toMotionShelves(continueWatching, latestEpisodes, latestMovies)
                }
                if (shelves.isEmpty()) {
                    StatusMessage(text = stringResource(R.string.plex_on_deck_empty))
                } else {
                    MotionHome(shelves, posterSize, spec)
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MotionHome(
    shelves: List<MotionShelf>,
    posterSize: PosterSize,
    spec: PlexHomeMotionSpec
) {
    // Keyed on the shelf count: a refetch that drops a row would otherwise leave the focus on a row
    // that is no longer there, and the offsets pointing at it.
    var activeIndex by remember(shelves.size) { mutableIntStateOf(0) }
    var focusedItem by remember { mutableStateOf<MotionItem?>(null) }
    var currentHero by remember { mutableStateOf<MotionItem?>(null) }
    var previousHero by remember { mutableStateOf<MotionItem?>(null) }
    var heroArt by remember { mutableStateOf<MotionItem?>(null) }
    val heroArtAlpha = remember { Animatable(0f) }
    val heroArtSize = rememberHeroArtSize()

    // The slots and animations a row reads while drawing. They live in stable objects so a focus
    // move changes what the rows draw without recomposing the rows or the cards inside them.
    val placement = remember(shelves.size) { MotionPlacement() }
    val motion = remember { MotionAnimation() }

    // One callback for every row, remembered for the current shelf count so a refetch that changes
    // the count cannot leave it writing the old activeIndex state. The state setters it captures
    // are stable.
    val onItemFocused: (shelfIndex: Int, item: MotionItem) -> Unit = remember(shelves.size) {
        { shelfIndex, item ->
            activeIndex = shelfIndex
            focusedItem = item
        }
    }

    // Every animation is zeroed before the state it belongs to moves, never after. The other order
    // lets a frame through that shows the new row or the new title at the old animation's value.
    LaunchedEffect(activeIndex, shelves.size) {
        val target = activeIndex.coerceIn(0, shelves.lastIndex)
        if (target == placement.toIndex) return@LaunchedEffect
        motion.travel.snapTo(0f)
        motion.depart.snapTo(0f)
        placement.fromIndex = placement.toIndex
        placement.toIndex = target
        coroutineScope {
            launch { motion.travel.animateTo(1f, tween(spec.rowTravelMillis, easing = PLEX_HOME_ROW_EASING)) }
            launch { motion.depart.animateTo(1f, tween(spec.departingMillis, easing = PLEX_HOME_ROW_EASING)) }
        }
    }

    LaunchedEffect(focusedItem?.ratingKey) {
        val item = focusedItem ?: return@LaunchedEffect
        if (item.ratingKey == currentHero?.ratingKey) return@LaunchedEffect
        motion.heroFade.snapTo(0f)
        motion.watermark.snapTo(0f)
        previousHero = currentHero
        currentHero = item
        coroutineScope {
            launch { motion.heroFade.animateTo(1f, tween(spec.heroCrossfadeMillis)) }
            launch {
                delay(spec.watermarkDelayMillis)
                motion.watermark.animateTo(1f, tween(spec.watermarkFadeMillis))
            }
        }
    }

    // The hero poster follows focus only after it has been still for 400 ms. Hide it as soon as
    // the focus moves, then wait the full 400 ms even when the focus returns to the same item.
    LaunchedEffect(focusedItem?.ratingKey) {
        val item = focusedItem ?: return@LaunchedEffect
        heroArtAlpha.snapTo(0f)
        delay(HERO_ART_DELAY_MILLIS)
        heroArt = item
        heroArtAlpha.animateTo(1f, tween(HERO_ART_FADE_MILLIS))
    }

    Box(modifier = Modifier.fillMaxSize()) {
        HeroBackdrop(heroArt, heroArtSize, { heroArtAlpha.value })
        HeroWatermark(currentHero, motion.watermark, spec)
        HeroText(previousHero, currentHero, motion.heroFade)

        shelves.forEachIndexed { shelfIndex, shelf ->
            MotionShelfRow(
                shelf = shelf,
                shelfIndex = shelfIndex,
                placement = placement,
                motion = motion,
                spec = spec,
                posterSize = posterSize,
                onItemFocused = onItemFocused
            )
        }
    }
}

/**
 * One shelf, placed and faded by how far through a row change the screen is.
 *
 * Every shelf stays in the tree even when it is not drawn: the rows either side of the focused one
 * are invisible, but they are still the only thing a D-pad press can land on, so removing them
 * would leave the screen able to go down and never back up. The offset and the alpha are read
 * inside the draw lambda, so a transition moves the rows without recomposing a single card.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MotionShelfRow(
    shelf: MotionShelf,
    shelfIndex: Int,
    placement: MotionPlacement,
    motion: MotionAnimation,
    spec: PlexHomeMotionSpec,
    posterSize: PosterSize,
    onItemFocused: (shelfIndex: Int, item: MotionItem) -> Unit
) {
    Column(
        modifier = Modifier
            // Move the row while drawing, not while laying out. An offset modifier is a layout
            // modifier, and moving a lazy row with one re-lays out every card on every frame of
            // the transition. A draw translation only moves the finished layer.
            .graphicsLayer {
                val fromSlot = shelfIndex - placement.fromIndex
                val toSlot = shelfIndex - placement.toIndex
                val travel = motion.travel.value
                val depart = motion.depart.value
                translationY = spec.shelfOffsetDp(fromSlot, toSlot, travel, depart).dp.toPx()
                alpha = spec.shelfAlpha(fromSlot, toSlot, travel, depart)
            }
    ) {
        Text(
            text = shelf.heading,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            modifier = Modifier.padding(
                start = SCREEN_HORIZONTAL_PADDING,
                end = SCREEN_HORIZONTAL_PADDING,
                bottom = SHELF_TITLE_GAP
            )
        )
        PlexPosterRow(
            itemCount = shelf.items.size,
            claimsInitialFocus = shelfIndex == 0,
            key = { index -> shelf.items[index].ratingKey },
            onItemFocused = { index -> onItemFocused(shelfIndex, shelf.items[index]) }
        ) { index, itemModifier ->
            val item = shelf.items[index]
            PlexPosterCard(
                imageUrl = item.thumb,
                posterSize = posterSize,
                modifier = itemModifier
            ) {
                item.progressFraction?.let { fraction ->
                    ProgressOverlay(
                        fraction = fraction,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(POSTER_BAR_INSET)
                    )
                }
            }
        }
    }
}

/**
 * The hero poster, over the flat surface. Plex crossfades the focused item's picture here; this
 * screen shows the poster only after the focus has been still for 400 ms, so a fast D-pad move does
 * not flicker through every poster. One solid scrim keeps the text readable without the two
 * full-screen gradients this used to draw on every frame.
 */
@Composable
private fun HeroBackdrop(
    item: MotionItem?,
    heroArtSize: IntSize,
    artAlpha: () -> Float
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
    ) {
        if (item != null) {
            var artLoaded by remember(item.thumb) { mutableStateOf(false) }
            val loadAlpha = animateFloatAsState(
                targetValue = if (artLoaded) 1f else 0f,
                animationSpec = tween(HERO_ART_LOAD_FADE_MILLIS),
                label = "heroArtLoad"
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = artAlpha() * loadAlpha.value }
            ) {
                AsyncImage(
                    model = rememberPosterRequest(item.thumb, heroArtSize),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    onSuccess = { artLoaded = true }
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(HERO_ART_SCRIM)
                )
            }
        }
    }
}

@Composable
private fun rememberHeroArtSize(): IntSize {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    return remember(configuration.screenWidthDp, configuration.screenHeightDp, density) {
        IntSize(
            with(density) { configuration.screenWidthDp.dp.roundToPx() },
            with(density) { configuration.screenHeightDp.dp.roundToPx() }
        )
    }
}

/**
 * The title and the line under it, crossfading from the item that was focused to the one that is.
 *
 * The old pair used to slide up as it left, which put it behind the departing row and read as text
 * coming up from underneath the cards. It stays where it is now and only fades.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HeroText(
    previous: MotionItem?,
    current: MotionItem?,
    fade: Animatable<Float, AnimationVector1D>
) {
    Box(modifier = Modifier.fillMaxSize()) {
        previous?.let { item ->
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(HERO_TEXT_PADDING)
                    .graphicsLayer { alpha = 1f - fade.value }
            ) {
                HeroLines(item)
            }
        }
        current?.let { item ->
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(HERO_TEXT_PADDING)
                    .graphicsLayer { alpha = fade.value }
            ) {
                HeroLines(item)
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HeroLines(item: MotionItem) {
    Text(
        text = item.title,
        style = MaterialTheme.typography.headlineLarge,
        color = Color.White,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
    Spacer(modifier = Modifier.height(HERO_TEXT_GAP))
    Text(
        text = item.subtitle,
        style = MaterialTheme.typography.titleMedium,
        color = Color.White.copy(alpha = HERO_SUBTITLE_ALPHA)
    )
}

/**
 * The oversized translucent title on the right of the hero. Plex draws the item's logo there; this
 * draws its name, because the shelves carry no logo. What is reproduced is the beat it arrives on:
 * a pause after the row has settled, then a slow fade.
 *
 * Held to the band above the focused row, and drawn under the rows, so it can never sit across a
 * card the way the screen's own title would if it were laid over them.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HeroWatermark(
    item: MotionItem?,
    watermark: Animatable<Float, AnimationVector1D>,
    spec: PlexHomeMotionSpec
) {
    if (item == null) return
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(spec.rowAnchor)
            .padding(HERO_WATERMARK_PADDING),
        contentAlignment = Alignment.CenterEnd
    ) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.displayLarge.copy(
                fontSize = HERO_WATERMARK_FONT_SIZE,
                fontWeight = FontWeight.Black
            ),
            color = Color.White.copy(alpha = HERO_WATERMARK_ALPHA),
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = HERO_WATERMARK_MAX_WIDTH)
                .graphicsLayer { alpha = watermark.value }
        )
    }
}

/**
 * The rows a transition moves between, as state the rows read while drawing.
 *
 * The old and new row numbers are read only while drawing: changing them invalidates the rows'
 * draw layers, not the rows themselves. That is what lets a press move the shelves without
 * recomposing every card on them.
 */
@Stable
private class MotionPlacement {
    var fromIndex by mutableIntStateOf(0)
    var toIndex by mutableIntStateOf(0)
}

/**
 * The four animations of the transition: the rows' travel, the departing row's fade, the hero
 * crossfade and the watermark. Each snaps to zero and runs again rather than retargeting, so two
 * quick presses play the transition twice instead of blending one into the next.
 */
@Stable
private class MotionAnimation {
    val travel = Animatable(1f)
    val depart = Animatable(1f)
    val heroFade = Animatable(1f)
    val watermark = Animatable(0f)
}

@Immutable
private data class MotionShelf(
    val heading: String,
    val items: List<MotionItem>
)

@Immutable
private data class MotionItem(
    val ratingKey: String,
    val title: String,
    val subtitle: String,
    val thumb: String,
    /** Null for a shelf with nothing to resume, which draws no bar. */
    val progressFraction: Float?
)

private fun PlexOnDeckShelves.toMotionShelves(
    continueWatchingHeading: String,
    latestEpisodesHeading: String,
    latestMoviesHeading: String
): List<MotionShelf> = buildList {
    if (continueWatching.isNotEmpty()) {
        add(
            MotionShelf(
                heading = continueWatchingHeading,
                items = continueWatching.map {
                    MotionItem(
                        ratingKey = it.ratingKey,
                        title = it.displayTitle,
                        subtitle = continueWatchingHeading,
                        thumb = it.thumb,
                        progressFraction = it.progressFraction
                    )
                }
            )
        )
    }
    if (latestEpisodes.isNotEmpty()) {
        add(
            MotionShelf(
                heading = latestEpisodesHeading,
                items = latestEpisodes.map {
                    MotionItem(
                        ratingKey = it.ratingKey,
                        title = it.showTitle ?: it.title.orEmpty(),
                        subtitle = latestEpisodesHeading,
                        thumb = it.thumb,
                        progressFraction = null
                    )
                }
            )
        )
    }
    if (latestMovies.isNotEmpty()) {
        add(
            MotionShelf(
                heading = latestMoviesHeading,
                items = latestMovies.map {
                    MotionItem(
                        ratingKey = it.ratingKey,
                        title = it.title.orEmpty(),
                        subtitle = latestMoviesHeading,
                        thumb = it.thumb,
                        progressFraction = null
                    )
                }
            )
        )
    }
}

private val SHELF_TITLE_GAP = 6.dp

private val HERO_TEXT_PADDING = PaddingValues(
    start = SCREEN_HORIZONTAL_PADDING,
    end = SCREEN_HORIZONTAL_PADDING,
    top = 72.dp
)
private val HERO_TEXT_GAP = 8.dp
private const val HERO_SUBTITLE_ALPHA = 0.75f

private val HERO_WATERMARK_PADDING = PaddingValues(end = 64.dp)
private val HERO_WATERMARK_FONT_SIZE = 64.sp
private val HERO_WATERMARK_MAX_WIDTH = 640.dp
/** How long the D-pad must be still before the hero poster appears. */
private const val HERO_ART_DELAY_MILLIS = 400L
private const val HERO_ART_FADE_MILLIS = 250
private const val HERO_ART_LOAD_FADE_MILLIS = 200
/** Dark enough for the white text, light enough to see the poster. */
private const val HERO_ART_SCRIM_ALPHA = 0.55f
private val HERO_ART_SCRIM = Color.Black.copy(alpha = HERO_ART_SCRIM_ALPHA)
private const val HERO_WATERMARK_ALPHA = 0.1f
