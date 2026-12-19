@file:OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)

package com.neilturner.playerexp.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Button
import androidx.tv.material3.Border
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.neilturner.playerexp.R
import com.neilturner.playerexp.data.plex.PlexShow
import com.neilturner.playerexp.data.plex.PlexShowEpisode
import com.neilturner.playerexp.data.plex.PlexShowSeason
import com.neilturner.playerexp.data.plex.displayTitle
import com.neilturner.playerexp.ui.modifiers.rememberLeftEdgeSpec
import com.neilturner.playerexp.ui.viewmodels.PlexShowImageSizes
import com.neilturner.playerexp.ui.viewmodels.PlexShowUiState
import com.neilturner.playerexp.ui.viewmodels.PlexShowViewModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * A season page, laid out the way Plex lays its own out: the show's backdrop behind everything, a
 * row of season chips across the top, the season's episodes as a carousel of landscape stills, and
 * the focused episode's own details above them.
 *
 * Everything on screen follows the focus rather than the season alone. Moving along the carousel
 * re-reads the hero block with the episode now under focus, which is what makes this a page to
 * browse rather than a list to scroll.
 */
@Composable
fun PlexShowScreen(
    showRatingKey: String,
    showTitle: String? = null,
    initialEpisodeRatingKey: String? = null,
    modifier: Modifier = Modifier,
    onNavigateToPlayer: (ratingKey: String, title: String) -> Unit,
    viewModel: PlexShowViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val sizes = rememberShowImageSizes()

    LaunchedEffect(showRatingKey, sizes) {
        viewModel.loadShow(showRatingKey, sizes)
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (val current = state) {
            is PlexShowUiState.Loading -> CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)

            is PlexShowUiState.NotAuthorised -> StatusMessage(text = stringResource(R.string.plex_on_deck_not_authorised))

            is PlexShowUiState.Error -> StatusMessage(text = current.message)

            is PlexShowUiState.Success -> ShowPage(
                show = current.show,
                showTitle = showTitle,
                sizes = sizes,
                initialEpisodeRatingKey = initialEpisodeRatingKey,
                onNavigateToPlayer = onNavigateToPlayer
            )
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

/**
 * The pixel sizes every image on this screen is fetched at, so Plex serves each one at roughly the
 * size it is drawn rather than sending the full-size scan.
 */
@Composable
fun rememberShowImageSizes(): PlexShowImageSizes {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    return remember(configuration.screenWidthDp, configuration.screenHeightDp, density) {
        fun pixels(dp: Dp): Int = with(density) { dp.roundToPx() }

        val stillWidth = (configuration.screenWidthDp * STILL_WIDTH_FRACTION).dp
        // 16:9 landscape, so the height is the width times the ratio, not divided by it.
        val stillHeight = stillWidth * STILL_ASPECT_RATIO
        val art = configuration.screenWidthDp.dp

        // Title art is a wide transparent logo, drawn in the slot the text title used to take, so it
        // is fetched at a box of that shape: wide enough to read the logo, tall enough to fit it.
        val titleArtWidth = (configuration.screenWidthDp * TITLE_ART_WIDTH_FRACTION).dp
        val titleArtHeight = titleArtWidth * TITLE_ART_ASPECT_RATIO

        PlexShowImageSizes(
            poster = IntSize(pixels((configuration.screenHeightDp * 0.48f).dp), pixels((configuration.screenHeightDp * 0.32f).dp)),
            art = IntSize(pixels(art), pixels(configuration.screenHeightDp.dp)),
            still = IntSize(pixels(stillWidth), pixels(stillHeight)),
            title = IntSize(pixels(titleArtWidth), pixels(titleArtHeight))
        )
    }
}

@Composable
private fun ShowPage(
    show: PlexShow,
    showTitle: String?,
    sizes: PlexShowImageSizes,
    initialEpisodeRatingKey: String?,
    onNavigateToPlayer: (ratingKey: String, title: String) -> Unit,
) {
    if (show.seasons.isEmpty()) {
        ShowBackdrop(show = show, sizes = sizes)
        Centered { StatusMessage(text = stringResource(R.string.plex_show_no_episodes)) }
        return
    }

    val (initialSeasonIndex, initialEpisodeIndex) = remember(show.ratingKey, initialEpisodeRatingKey) {
        if (initialEpisodeRatingKey != null) {
            findEpisodeIndex(show, initialEpisodeRatingKey) ?: Pair(0, 0)
        } else {
            Pair(0, 0)
        }
    }
    var seasonIndex by remember(show.ratingKey) { mutableIntStateOf(initialSeasonIndex) }
    var episodeIndex by remember(show.ratingKey) { mutableIntStateOf(initialEpisodeIndex) }

    val safeSeasonIndex = seasonIndex.coerceIn(0, show.seasons.lastIndex)
    val season = show.seasons[safeSeasonIndex]
    val episodes = season.episodes
    // The episode under focus, as a read rather than a value: the carousel moves it on every D-pad
    // step, and reading it at this level recomposed the whole page — backdrop, every season chip
    // and every still on screen — to redraw two lines of text. It is read where it is drawn, in
    // [FocusedEpisodeDetails], so that is all a focus move costs.
    val focusedEpisode: () -> PlexShowEpisode? = {
        episodes.getOrNull(episodeIndex.coerceIn(0, episodes.lastIndex.coerceAtLeast(0)))
    }
    // Likewise for the carousel's landing card, which is only needed once per set of episodes: it
    // is taken inside the carousel's own effect, away from any composition scope.
    val carouselLandingIndex: () -> Int = {
        episodeIndex.coerceIn(0, episodes.lastIndex.coerceAtLeast(0))
    }

    Box(modifier = Modifier.fillMaxSize()) {
        ShowBackdrop(show = show, sizes = sizes)

        Column(modifier = Modifier.fillMaxSize()) {
            SeasonChips(
                seasons = show.seasons,
                // Read per chip so only the two chips whose selection actually changed recompose,
                // rather than every chip on the row with them.
                isSelected = { index -> index == seasonIndex },
                onSelect = { index ->
                    // Switching seasons starts the new season on its first episode, so the hero
                    // and the carousel both begin at the top rather than at a clamped position.
                    if (index != seasonIndex) {
                        seasonIndex = index
                        episodeIndex = 0
                    }
                }
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Top
            ) {
                Spacer(modifier = Modifier.height(HERO_TOP_GAP))

                ShowHero(
                    show = show,
                    season = season,
                    episode = focusedEpisode,
                    showTitle = showTitle,
                    titleArtSize = sizes.title,
                    modifier = Modifier.padding(horizontal = SCREEN_HORIZONTAL_PADDING)
                )

                Spacer(modifier = Modifier.height(HERO_TO_CAROUSEL_GAP))

                EpisodeCarousel(
                    episodes = episodes,
                    focusedIndex = carouselLandingIndex,
                    stillSize = sizes.still,
                    onFocused = { episodeIndex = it },
                    onPlay = { episode ->
                        onNavigateToPlayer(episode.ratingKey, episode.displayTitle(showTitle))
                    }
                )
            }
        }
    }
}

/**
 * The show's own art, dimmed under a gradient so white text stays readable over whatever the
 * artwork happens to be. A show with no art falls back to its poster rather than showing nothing.
 */
@Composable
private fun ShowBackdrop(show: PlexShow, sizes: PlexShowImageSizes) {
    Box(modifier = Modifier.fillMaxSize()) {
        val artUrl = show.artUrl ?: show.posterUrl
        if (artUrl != null) {
            AsyncImage(
                model = rememberPosterRequest(artUrl, sizes.art),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        // Darker at the top and bottom than in the middle, so the chips and the carousel both sit
        // on something that will hold their edges.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.72f),
                        0.35f to Color.Black.copy(alpha = 0.45f),
                        0.7f to Color.Black.copy(alpha = 0.78f),
                        1f to Color.Black.copy(alpha = 0.94f)
                    )
                )
        )
    }
}

/** "Show | Season 1 | Season 2", one chip per season, the selected one picked out. */
@Composable
private fun SeasonChips(
    seasons: List<PlexShowSeason>,
    isSelected: (Int) -> Boolean,
    onSelect: (Int) -> Unit
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = SCREEN_HORIZONTAL_PADDING, vertical = CHIP_VERTICAL_PADDING),
        horizontalArrangement = Arrangement.spacedBy(CHIP_SPACING)
    ) {
        itemsIndexed(
            seasons,
            key = { index, season -> "season-${season.seasonNumber}" },
            // Every chip is the same pill, so the row reuses one composition as it scrolls.
            contentType = { _, _ -> SEASON_CHIP_TYPE }
        ) { index, season ->
            SeasonChip(
                label = season.title,
                // Read per chip, so a season change redraws the two chips whose selection moved
                // rather than the whole row with them.
                selected = isSelected(index),
                onClick = { onSelect(index) }
            )
        }
    }
}

@Composable
private fun SeasonChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier,
        shape = ButtonDefaults.shape(shape = CHIP_SHAPE),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) CHIP_SELECTED_COLOR else CHIP_COLOR
        ),
        scale = ButtonDefaults.scale(focusedScale = CHIP_FOCUSED_SCALE, pressedScale = PRESSED_CHIP_SCALE),
        border = ButtonDefaults.border(
            focusedBorder = Border(border = BorderStroke(CHIP_FOCUS_BORDER_WIDTH, Color.White), shape = CHIP_SHAPE),
            border = Border(border = BorderStroke(CHIP_RESTING_BORDER_WIDTH, Color.White.copy(alpha = 0.18f)), shape = CHIP_SHAPE)
        )
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = Color.White,
            maxLines = 1
        )
    }
}

/**
 * The show's title art and, underneath it, whatever episode the carousel is on. Plex puts the show's
 * logo here and the episode's plot under the ratings; only the plot moves as the focus moves, so the
 * heading is a separate block from the episode details.
 */
@Composable
private fun ShowHero(
    show: PlexShow,
    season: PlexShowSeason,
    episode: () -> PlexShowEpisode?,
    showTitle: String?,
    titleArtSize: IntSize,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        ShowHeading(
            show = show,
            season = season,
            showTitle = showTitle,
            titleArtSize = titleArtSize
        )

        Spacer(modifier = Modifier.height(HERO_TITLE_TO_META_GAP))

        FocusedEpisodeDetails(episode = episode, contentRating = show.contentRating)
    }
}

/** The show's title art and the selected season's name, neither of which changes as focus moves. */
@Composable
private fun ShowHeading(
    show: PlexShow,
    season: PlexShowSeason,
    showTitle: String?,
    titleArtSize: IntSize
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        ShowTitleBlock(show = show, showTitle = showTitle, titleArtSize = titleArtSize)
        if (!season.displayTitle.isNullOrBlank() && season.displayTitle != season.title) {
            Text(
                text = season.displayTitle,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * The episode the carousel is on: its ratings line and its plot, the part that follows focus.
 *
 * The episode is read here rather than handed in as a value, because this is the only part of the
 * page a focus move changes: a read any higher up drags the backdrop, the chips and every still on
 * screen through a recomposition to redraw two lines of text.
 */
@Composable
private fun FocusedEpisodeDetails(
    episode: () -> PlexShowEpisode?,
    contentRating: String?
) {
    val current = episode()
    Column(modifier = Modifier.fillMaxWidth()) {
        EpisodeMetaLine(
            episode = current,
            contentRating = contentRating
        )

        Text(
            text = current?.summary.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.92f),
            minLines = EPISODE_SUMMARY_MAX_LINES,
            maxLines = EPISODE_SUMMARY_MAX_LINES,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * The show's title art where the server keeps one, and the plain text title where it does not.
 *
 * A logo is transparent art made to sit on the backdrop rather than fill a box, so it is fitted
 * into a slot of that box's shape and the hero does not move once it arrives. The text title is
 * kept underneath for as long as the logo has not drawn: a logo the server offers but cannot
 * deliver leaves the show with the title it always had.
 */
@Composable
private fun ShowTitleBlock(show: PlexShow, showTitle: String?, titleArtSize: IntSize) {
    val logoUrl = show.clearLogoUrl
    val fallbackText = show.title ?: showTitle

    val titleText: @Composable () -> Unit = {
        Text(
            text = fallbackText.orEmpty(),
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }

    if (logoUrl.isNullOrBlank()) {
        titleText()
        return
    }

    val density = LocalDensity.current
    val (widthDp, heightDp) = remember(titleArtSize, density) {
        with(density) { titleArtSize.width.toDp() to titleArtSize.height.toDp() }
    }
    var logoDrawn by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier.size(width = widthDp, height = heightDp),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = rememberPosterRequest(logoUrl, titleArtSize),
            contentDescription = fallbackText,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
            onSuccess = { logoDrawn = true }
        )
        if (!logoDrawn) {
            titleText()
        }
    }
}

/** "Aug 27, 2026   53m   TV-MA" */
@Composable
private fun EpisodeMetaLine(
    episode: PlexShowEpisode?,
    contentRating: String?
) {
    val parts = buildList {
        episode?.airDate?.let { add(formatAirDate(it)) }
        episode?.duration?.takeIf { it > 0 }?.let { add(formatRuntime(it)) }
        contentRating?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    if (parts.isEmpty()) return

    Row(
        modifier = Modifier.padding(vertical = META_LINE_VERTICAL_PADDING),
        horizontalArrangement = Arrangement.spacedBy(META_LINE_GAP),
        verticalAlignment = Alignment.CenterVertically
    ) {
        parts.forEach { part ->
            Text(
                text = part,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.85f)
            )
        }
    }
}

/**
 * The season's episodes as landscape stills. The focused card takes focus itself, so D-pad left and
 * right move along the row and [onFocused] keeps the hero block in step with it.
 *
 * [focusedIndex] is the episode to land on when this set of episodes appears. It is a read rather
 * than a value, and only taken inside the effect below: read in the body it recorded a composition
 * read of the hero's focus state in this scope, so every D-pad step recomposed the whole carousel —
 * every still on screen — even though the landing card had long since settled.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EpisodeCarousel(
    episodes: List<PlexShowEpisode>,
    focusedIndex: () -> Int,
    stillSize: IntSize,
    onFocused: (Int) -> Unit,
    onPlay: (PlexShowEpisode) -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val lazyListState = rememberLazyListState()

    // The card the row lands on, snapshotted per set of episodes and reset to none when the set
    // changes, so a new season starts on its own first card rather than the one before it.
    val episodesKey = episodes.firstOrNull()?.ratingKey
    var landingIndex by remember(episodesKey) { mutableIntStateOf(-1) }

    LaunchedEffect(episodesKey) {
        if (episodes.isNotEmpty()) {
            landingIndex = focusedIndex().coerceIn(0, episodes.lastIndex.coerceAtLeast(0))
        }
    }
    // A second effect, keyed on the landing itself, rather than part of the one above: the card
    // the requester sits on has to be composed before focus is asked of it, and the write above is
    // what arranges that — the recomposition it asks for attaches the requester first.
    LaunchedEffect(landingIndex) {
        if (landingIndex >= 0) {
            // Scroll the card that should hold focus into view first, since a requested episode
            // further down the row is not composed until it is scrolled near.
            lazyListState.scrollToItem(landingIndex)
            focusRequester.requestFocus()
        }
    }

    val leftEdgeSpec = rememberLeftEdgeSpec(leadingInset = FOCUSED_CARD_LEADING_INSET)
    // A focused still grows: the 1.06x scale adds half its overflow past each edge, and the focus
    // border adds 3dp on each side. The trailing still is the one that lands flush against the row's
    // right edge when the user scrolls to the end, so that growth needs somewhere to land or Plex clips
    // it off. The inset is sized to the still so it holds on any screen, from a phone up to a 4K TV.
    val density = LocalDensity.current
    val trailingFocusInset = remember(stillSize, density) {
        with(density) {
            val scaleOverflow = stillSize.width * (FOCUSED_POSTER_SCALE - 1f) / 2f
            (scaleOverflow + FOCUS_BORDER_WIDTH.toPx() + 4f).toDp()
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides leftEdgeSpec) {
        LazyRow(
            state = lazyListState,
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ROW_ITEM_SPACING),
            contentPadding = PaddingValues(
                start = SCREEN_HORIZONTAL_PADDING,
                end = trailingFocusInset,
                top = FOCUSED_POSTER_OVERHANG,
                bottom = POSTER_ROW_BOTTOM_PADDING
            )
        ) {
            itemsIndexed(
                episodes,
                key = { _, episode -> episode.ratingKey },
                // Every card is the same still layout, so the row reuses one composition.
                contentType = { _, _ -> EPISODE_STILL_TYPE }
            ) { index, episode ->
                EpisodeStillCard(
                    episode = episode,
                    size = stillSize,
                    // The requester sits on the card the row should land on, so it is usable the
                    // moment it appears. It is never asked for again: moving between seasons replaces
                    // the list, and re-claiming focus on every arrival would drag the user back
                    // mid-browse.
                    modifier = if (index == landingIndex) Modifier.focusRequester(focusRequester) else Modifier,
                    onFocused = { onFocused(index) },
                    onPlay = { onPlay(episode) }
                )
            }
        }
    }
}

/** The (seasonIndex, episodeIndex) of the episode with [ratingKey], or null if it is not present. */
internal fun findEpisodeIndex(show: PlexShow, ratingKey: String): Pair<Int, Int>? {
    show.seasons.forEachIndexed { seasonIndex, season ->
        val episodeIndex = season.episodes.indexOfFirst { it.ratingKey == ratingKey }
        if (episodeIndex >= 0) return seasonIndex to episodeIndex
    }
    return null
}

@Composable
private fun EpisodeStillCard(
    episode: PlexShowEpisode,
    size: IntSize,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onPlay: () -> Unit
) {
    val density = LocalDensity.current
    // The pixel sizes Plex served the card at, converted once per size rather than on every
    // recomposition of the card.
    val (widthDp, heightDp) = remember(size, density) {
        with(density) { size.width.toDp() to size.height.toDp() }
    }

    Card(
        onClick = onPlay,
        modifier = modifier
            .size(width = widthDp, height = heightDp)
            .onFocusChanged { if (it.isFocused) onFocused() },
        shape = CardDefaults.shape(shape = STILL_SHAPE),
        colors = CardDefaults.colors(containerColor = Color.Transparent),
        scale = CardDefaults.scale(
            focusedScale = FOCUSED_POSTER_SCALE,
            pressedScale = PRESSED_POSTER_SCALE
        ),
        border = CardDefaults.border(
            focusedBorder = Border(border = BorderStroke(FOCUS_BORDER_WIDTH, CARD_BORDER_COLOR), shape = STILL_SHAPE)
        )
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
            if (!episode.thumbUrl.isNullOrBlank()) {
                AsyncImage(
                    model = rememberPosterRequest(episode.thumbUrl, size),
                    contentDescription = episode.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                )
            }

            // The episode length sits in the top left corner (like the episode number on the right).
            val durationText = episode.duration?.takeIf { it > 0 }?.let { formatRuntime(it) }
            if (durationText != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(STILL_BADGE_PADDING)
                        .background(BADGE_COLOR, BADGE_SHAPE)
                        .padding(horizontal = BADGE_HORIZONTAL_PADDING, vertical = BADGE_VERTICAL_PADDING),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = durationText,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }

            // The episode number sits in the top corner; a watched episode ticks beside it, which
            // is the one mark on the card that says where the user got to.
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(STILL_BADGE_PADDING)
                    .background(BADGE_COLOR, BADGE_SHAPE)
                    .padding(horizontal = BADGE_HORIZONTAL_PADDING, vertical = BADGE_VERTICAL_PADDING),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(BADGE_INNER_GAP)
                ) {
                    if (episode.isWatched) {
                        Text(
                            text = "✓",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.size(BADGE_CHECK_SIZE),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                    Text(
                        text = episode.episodeNumber?.let { "E$it" } ?: episode.seasonNumber?.let { "S$it" } ?: "",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }

            if (episode.hasProgress) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = POSTER_BAR_INSET, vertical = POSTER_BAR_INSET)
                ) {
                    ProgressOverlay(episode.progressFraction)
                }
            }
        }
    }
}

/** `2026-01-05` reads as "Jan 5, 2026"; anything Plex sends in another shape is left alone. */
private fun formatAirDate(raw: String): String = runCatching {
    LocalDate.parse(raw).format(AIR_DATE_FORMAT)
}.getOrDefault(raw)

/** Plex reports runtime in milliseconds. */
private fun formatRuntime(durationMs: Long): String {
    val totalMinutes = (durationMs / 60_000L).toInt()
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
        hours > 0 -> "${hours}h"
        else -> "${totalMinutes}m"
    }
}

private val STILL_ASPECT_RATIO = 9f / 16f
private const val STILL_WIDTH_FRACTION = 0.28f

/** Built once: the hero redraws its date line on every D-pad step along the carousel. */
private val AIR_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy")
private const val SEASON_CHIP_TYPE = "season-chip"
private const val EPISODE_STILL_TYPE = "episode-still"

/** A wide logo's typical shape, so the fetched copy has room for the artwork without dead space. */
private val TITLE_ART_ASPECT_RATIO = 5f / 12f
private const val TITLE_ART_WIDTH_FRACTION = 0.21f

private val STILL_SHAPE = RoundedCornerShape(10.dp)
private val CHIP_SHAPE = RoundedCornerShape(50)
private val BADGE_SHAPE = RoundedCornerShape(6.dp)
private val CHIP_COLOR = Color(0x33FFFFFF)
private val CHIP_SELECTED_COLOR = Color.White.copy(alpha = 0.22f)
private val CHIP_SPACING = 10.dp
private val CHIP_VERTICAL_PADDING = 16.dp
private const val CHIP_FOCUSED_SCALE = 1.08f
private val PRESSED_CHIP_SCALE = 0.94f
private val CHIP_FOCUS_BORDER_WIDTH = 2.dp
private val CHIP_RESTING_BORDER_WIDTH = 1.dp

private val HERO_TOP_GAP = 12.dp
private val HERO_TO_CAROUSEL_GAP = 8.dp

/** Room between the show's title art and the episode's details underneath it. */
private val HERO_TITLE_TO_META_GAP = 16.dp
private const val EPISODE_SUMMARY_MAX_LINES = 3
private val META_LINE_VERTICAL_PADDING = 6.dp
private val META_LINE_GAP = 16.dp

private val STILL_BADGE_PADDING = 8.dp
private val BADGE_COLOR = Color.Black.copy(alpha = 0.6f)
private val BADGE_HORIZONTAL_PADDING = 8.dp
private val BADGE_VERTICAL_PADDING = 4.dp
private val BADGE_INNER_GAP = 4.dp
private val BADGE_CHECK_SIZE = 12.dp
