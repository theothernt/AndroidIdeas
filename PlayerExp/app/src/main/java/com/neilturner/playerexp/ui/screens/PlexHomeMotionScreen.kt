package com.neilturner.playerexp.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The Plex home screen's row transition, rebuilt on this app's own shelves.
 *
 * It exists to study the motion rather than to be a home screen: pressing a card does nothing, and
 * the hero is the focused card's poster stretched behind the rows rather than Plex's wide artwork,
 * because the On Deck shelves do not carry it. Everything that moves, and when, is the point — see
 * [PlexHomeMotionSpec] for what was measured and where the numbers came from.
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
    var fromIndex by remember(shelves.size) { mutableIntStateOf(0) }
    var toIndex by remember(shelves.size) { mutableIntStateOf(0) }
    var focusedItem by remember { mutableStateOf<MotionItem?>(null) }
    var currentHero by remember { mutableStateOf<MotionItem?>(null) }
    var previousHero by remember { mutableStateOf<MotionItem?>(null) }

    // One animation per thing that moves, each snapping to zero and running again rather than
    // retargeting: two quick presses should play the transition twice, not blend one into the next.
    val travel = remember { Animatable(1f) }
    val depart = remember { Animatable(1f) }
    val heroFade = remember { Animatable(1f) }
    val watermark = remember { Animatable(0f) }

    // Every animation is zeroed before the state it belongs to moves, never after. The other order
    // lets a frame through that shows the new row or the new title at the old animation's value.
    LaunchedEffect(activeIndex, shelves.size) {
        val target = activeIndex.coerceIn(0, shelves.lastIndex)
        if (target == toIndex) return@LaunchedEffect
        travel.snapTo(0f)
        depart.snapTo(0f)
        fromIndex = toIndex
        toIndex = target
        coroutineScope {
            launch { travel.animateTo(1f, tween(spec.rowTravelMillis, easing = PLEX_HOME_ROW_EASING)) }
            depart.animateTo(1f, tween(spec.departingMillis, easing = PLEX_HOME_ROW_EASING))
        }
    }

    LaunchedEffect(focusedItem?.ratingKey) {
        val item = focusedItem ?: return@LaunchedEffect
        if (item.ratingKey == currentHero?.ratingKey) return@LaunchedEffect
        heroFade.snapTo(0f)
        watermark.snapTo(0f)
        previousHero = currentHero
        currentHero = item
        coroutineScope {
            launch { heroFade.animateTo(1f, tween(spec.heroCrossfadeMillis)) }
            launch {
                delay(spec.watermarkDelayMillis)
                watermark.animateTo(1f, tween(spec.watermarkFadeMillis))
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        HeroBackdrop()
        HeroWatermark(currentHero, watermark, spec)
        HeroText(previousHero, currentHero, heroFade)

        shelves.forEachIndexed { shelfIndex, shelf ->
            MotionShelfRow(
                shelf = shelf,
                shelfIndex = shelfIndex,
                fromIndex = fromIndex,
                toIndex = toIndex,
                travel = travel,
                depart = depart,
                spec = spec,
                posterSize = posterSize,
                onFocused = { item ->
                    activeIndex = shelfIndex
                    focusedItem = item
                }
            )
        }
    }
}

/**
 * One shelf, placed and faded by how far through a row change the screen is.
 *
 * Every shelf stays in the tree even when it is not drawn: the rows either side of the focused one
 * are invisible, but they are still the only thing a D-pad press can land on, so removing them
 * would leave the screen able to go down and never back up. Both the offset and the alpha are read
 * inside their lambdas, so a transition moves the rows without recomposing a single card.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MotionShelfRow(
    shelf: MotionShelf,
    shelfIndex: Int,
    fromIndex: Int,
    toIndex: Int,
    travel: Animatable<Float, AnimationVector1D>,
    depart: Animatable<Float, AnimationVector1D>,
    spec: PlexHomeMotionSpec,
    posterSize: PosterSize,
    onFocused: (MotionItem) -> Unit
) {
    val fromSlot = shelfIndex - fromIndex
    val toSlot = shelfIndex - toIndex

    Column(
        modifier = Modifier
            .offset {
                IntOffset(0, spec.shelfOffsetDp(fromSlot, toSlot, travel.value, depart.value).dp.roundToPx())
            }
            .graphicsLayer {
                alpha = spec.shelfAlpha(fromSlot, toSlot, travel.value, depart.value)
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
            onItemFocused = { index -> onFocused(shelf.items[index]) }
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
 * The picture behind everything, which Plex crossfades from the item that was focused to the one
 * that is.
 *
 * The poster is switched off for now: it flickers on a row change, and the transition is easier to
 * read against a flat backdrop while it is being tuned.
 */
@Composable
private fun HeroBackdrop() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
    ) {
        Box(modifier = Modifier.fillMaxSize().background(HERO_SCRIM_START))
        Box(modifier = Modifier.fillMaxSize().background(HERO_SCRIM_BOTTOM))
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

/** Darkens the left of the hero, where its text sits, without flattening the picture on the right. */
private val HERO_SCRIM_START = Brush.horizontalGradient(
    0f to Color.Black.copy(alpha = 0.85f),
    0.5f to Color.Black.copy(alpha = 0.45f),
    1f to Color.Black.copy(alpha = 0.2f)
)

/** Darkens the lower half, so the rows read against the picture rather than through it. */
private val HERO_SCRIM_BOTTOM = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = 0.1f),
    0.45f to Color.Black.copy(alpha = 0.55f),
    1f to Color.Black.copy(alpha = 0.85f)
)

private val HERO_WATERMARK_PADDING = PaddingValues(end = 64.dp)
private val HERO_WATERMARK_FONT_SIZE = 64.sp
private val HERO_WATERMARK_MAX_WIDTH = 640.dp
private const val HERO_WATERMARK_ALPHA = 0.1f
