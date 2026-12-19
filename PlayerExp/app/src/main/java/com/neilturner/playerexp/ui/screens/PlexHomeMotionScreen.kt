package com.neilturner.playerexp.ui.screens

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.neilturner.playerexp.R
import com.neilturner.playerexp.data.plex.PlexHeroImageSizes
import com.neilturner.playerexp.data.plex.PlexHeroInfo
import com.neilturner.playerexp.data.plex.PlexUltraBlurColors
import com.neilturner.playerexp.data.plex.displayTitle
import com.neilturner.playerexp.ui.theme.PlexAmber
import com.neilturner.playerexp.ui.viewmodels.PlexOnDeckShelves
import com.neilturner.playerexp.ui.viewmodels.PlexOnDeckUiState
import com.neilturner.playerexp.ui.viewmodels.PlexOnDeckViewModel
import coil3.compose.AsyncImage
import coil3.imageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The Plex home screen's row transition, rebuilt on this app's own shelves.
 *
 * It exists to study the motion rather than to be a home screen: pressing a card does nothing.
 * The hero follows the Plex app: the focused item's backdrop is a full-screen UltraBlur gradient
 * from its four corner colours with the wide artwork laid over it at two thirds of the screen,
 * pinned top-right and fading into the gradient; over it sit the item's logo (or title), its
 * facts line, its summary and its cast. Backdrop and text crossfade to the newly focused item
 * with the rows. Everything that moves, and when, is the point — see [PlexHomeMotionSpec] for
 * what was measured and where the numbers came from.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PlexHomeMotionScreen(
    modifier: Modifier = Modifier,
    viewModel: PlexOnDeckViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val heroLogos by viewModel.heroLogos.collectAsStateWithLifecycle()
    val heroCasts by viewModel.heroCasts.collectAsStateWithLifecycle()
    val posterSize = rememberPosterSize()
    val heroImages = rememberHeroImageSizes()
    val spec = remember { PlexHomeMotionSpec() }

    // Keyed on the sizes so a resolution change re-asks Plex for artwork at the new size.
    LaunchedEffect(posterSize, heroImages) {
        viewModel.loadOnDeck(posterSize.pixels, heroImages)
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
                    MotionHome(
                        shelves = shelves,
                        posterSize = posterSize,
                        heroImages = heroImages,
                        spec = spec,
                        heroLogos = heroLogos,
                        heroCasts = heroCasts,
                        onHeroLogoNeeded = viewModel::requestHeroLogo,
                        onHeroCastNeeded = viewModel::requestHeroCast
                    )
                }
            }
        }
    }
}

/**
 * The pixel sizes the home hero draws at: the wide artwork in the sharp layer, two thirds of the
 * screen in each direction, and the logo in a box the shape of its slot, the widest a logo can be
 * by the tallest it can be. Plex resizes both to the box asked for, so neither is fetched larger
 * than the hero draws it.
 */
@Composable
fun rememberHeroImageSizes(): PlexHeroImageSizes {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    return remember(configuration.screenWidthDp, configuration.screenHeightDp, density) {
        fun pixels(dp: Dp): Int = with(density) { dp.roundToPx() }
        PlexHeroImageSizes(
            artWidthPx = (pixels(configuration.screenWidthDp.dp) * HERO_ART_SHARP_FRACTION).roundToInt(),
            artHeightPx = (pixels(configuration.screenHeightDp.dp) * HERO_ART_SHARP_FRACTION).roundToInt(),
            logoWidthPx = pixels(HERO_LOGO_MAX_WIDTH),
            logoHeightPx = pixels(HERO_TITLE_SLOT_HEIGHT)
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MotionHome(
    shelves: List<MotionShelf>,
    posterSize: PosterSize,
    heroImages: PlexHeroImageSizes,
    spec: PlexHomeMotionSpec,
    heroLogos: Map<String, String?>,
    heroCasts: Map<String, List<String>>,
    onHeroLogoNeeded: (String) -> Unit,
    onHeroCastNeeded: (String) -> Unit
) {
    // Keyed on the shelf count: a refetch that drops a row would otherwise leave the focus on a row
    // that is no longer there, and the offsets pointing at it.
    var activeIndex by remember(shelves.size) { mutableIntStateOf(0) }
    var focusedItem by remember { mutableStateOf<MotionItem?>(null) }
    var currentHero by remember { mutableStateOf<MotionItem?>(null) }
    var previousHero by remember { mutableStateOf<MotionItem?>(null) }
    var heroShelfIndex by remember(shelves.size) { mutableIntStateOf(-1) }
    // The sharp artwork decodes at the same two-thirds-screen box the hero image request asks
    // Plex for, so nothing is fetched larger than it is drawn.
    val heroArtSize = remember(heroImages) { IntSize(heroImages.artWidthPx, heroImages.artHeightPx) }
    val context = LocalContext.current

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

    // The hero's text and picture crossfade to the newly focused item together, the way Plex's do.
    // A press along the row that holds the hero waits 500ms first, so moving through the cards does
    // not flash every item's picture and logo on the way past; a press to another row changes the
    // hero at once, with the row transition. The departing hero is dropped once the crossfade ends
    // so only the one on screen is drawn and kept in memory.
    LaunchedEffect(focusedItem?.ratingKey, activeIndex) {
        val item = focusedItem ?: return@LaunchedEffect
        if (item.ratingKey == currentHero?.ratingKey) {
            // The same item can sit on two rows: the hero stays, but this row now holds it, so the
            // next press along this row must wait out the delay again.
            heroShelfIndex = activeIndex
            return@LaunchedEffect
        }
        if (currentHero != null && activeIndex == heroShelfIndex) {
            delay(HERO_FOCUS_DELAY_MILLIS)
        }
        motion.heroFade.snapTo(0f)
        previousHero = currentHero
        currentHero = item
        heroShelfIndex = activeIndex
        motion.heroFade.animateTo(1f, tween(spec.heroCrossfadeMillis))
        previousHero = null
    }

    // A logo that the shelf listing did not carry, and the fourth cast name of an episode whose
    // listing stopped at three, are asked for once the item takes focus; the view model keeps
    // them, so coming back to the item draws them straight away.
    LaunchedEffect(focusedItem?.ratingKey) {
        val item = focusedItem ?: return@LaunchedEffect
        val hero = item.hero ?: return@LaunchedEffect
        if (hero.logoUrl == null) hero.logoKey?.let(onHeroLogoNeeded)
        hero.castKey?.let(onHeroCastNeeded)
    }

    // Warm the focused item's artwork and logo while the row waits out its delay, so the switch
    // brings in pictures that are already loaded rather than a blank that fills in afterwards.
    // The requests come from the same builder the hero uses, so they hit the same Coil memory
    // cache entry. Each one is disposed when focus moves on: a card passed over on the way along
    // a row never shows its hero, and its decode must not run on this small device.
    val focusedHeroArtUrl = focusedItem?.hero?.artUrl
    val focusedHeroArtRequest = if (focusedHeroArtUrl != null) {
        rememberPosterRequest(
            url = focusedHeroArtUrl,
            posterSize = heroArtSize,
            transformation = HeroArtFade
        )
    } else {
        null
    }
    LaunchedEffect(focusedHeroArtRequest) {
        val request = focusedHeroArtRequest ?: return@LaunchedEffect
        val prefetch = context.imageLoader.enqueue(request)
        try {
            awaitCancellation()
        } finally {
            prefetch.dispose()
        }
    }
    // Build the focused item's gradient bitmap off the main thread: while a row waits out its
    // delay, and while the next frame is being scheduled on a row change, so the hero does not
    // compute it on the frame it is first composed on.
    val focusedBlurColors = focusedItem?.hero?.ultraBlurColors?.toHeroBlurColors()
    LaunchedEffect(focusedBlurColors) {
        val colors = focusedBlurColors ?: return@LaunchedEffect
        withContext(Dispatchers.Default) { heroUltraBlurBitmap(colors) }
    }
    val focusedLogoPixels = rememberHeroLogoPixels(
        heroImages = heroImages,
        isEpisode = focusedItem?.hero?.isEpisode == true
    )
    val focusedHeroLogoUrl = focusedItem?.let { item ->
        item.hero?.let { hero -> hero.logoUrl ?: hero.logoKey?.let { heroLogos[it] } }
    }
    val focusedHeroLogoRequest = if (focusedHeroLogoUrl != null) {
        rememberPosterRequest(url = focusedHeroLogoUrl, posterSize = focusedLogoPixels)
    } else {
        null
    }
    LaunchedEffect(focusedHeroLogoRequest) {
        val request = focusedHeroLogoRequest ?: return@LaunchedEffect
        val prefetch = context.imageLoader.enqueue(request)
        try {
            awaitCancellation()
        } finally {
            prefetch.dispose()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        HeroBackdrop(previousHero, currentHero, motion.heroFade, heroArtSize)
        HeroText(previousHero, currentHero, motion.heroFade, heroLogos, heroCasts, heroImages)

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
                // Fade the heading and the cards in place instead of through an offscreen buffer
                // the size of the whole row, which was the largest layer the transition drew.
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .drawWithContent {
                // Rows outside the transition are fully transparent. Skipping their content
                // keeps two hidden rows of posters out of every frame of a scroll or a move
                // between rows.
                val fromSlot = shelfIndex - placement.fromIndex
                val toSlot = shelfIndex - placement.toIndex
                val alpha = spec.shelfAlpha(fromSlot, toSlot, motion.travel.value, motion.depart.value)
                if (alpha > 0f) drawContent()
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
 * The focused item's backdrop, the way the Plex app draws it: a full-screen UltraBlur gradient
 * built from the item's four corner colours, with the wide artwork laid over it at two thirds of
 * the screen, pinned to the top-right corner and fading out toward its left and bottom edges.
 * An item with no wide artwork falls back to its poster, blurred, with the dark gradient over its
 * text side.
 *
 * Each layer is keyed on what it draws rather than on the item: two episodes of one show share
 * their artwork (and their gradient, when the colours match), so moving between them leaves the
 * backdrop on screen untouched. When it does change, the two gradients are blended into one
 * bitmap drawn over the whole screen, the old artwork fades out over the first half of the fade
 * and the new one fades in over the second half, so no frame draws more than one artwork.
 */
@Composable
private fun HeroBackdrop(
    previous: MotionItem?,
    current: MotionItem?,
    fade: Animatable<Float, AnimationVector1D>,
    artSize: IntSize
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            // The gradient or blurred artwork covers the whole screen, so the surface colour is
            // only painted until the first hero arrives: painting it under every frame was a
            // second full-screen fill for nothing.
            .then(
                if (previous == null && current == null) {
                    Modifier.background(MaterialTheme.colorScheme.surface)
                } else {
                    Modifier
                }
            )
    ) {
        val previousColors = previous?.heroGradientColors()
        val currentColors = current?.heroGradientColors()
        if (previous != null && previousColors != null && currentColors != null) {
            // Both heroes draw an UltraBlur gradient: the two are blended into one opaque
            // full-screen bitmap per frame, which is the largest GPU saving of the crossfade.
            key(previousColors, currentColors) {
                HeroGradientBackdrop(previousColors, currentColors, fade)
            }
        } else {
            val previousIdentity = previous?.heroBackdropIdentity()
            val currentIdentity = current?.heroBackdropIdentity()
            val sameBackdrop = previousIdentity != null && previousIdentity == currentIdentity
            val backdropLayers = buildList {
                if (previous != null && previousIdentity != null && !sameBackdrop) {
                    add(previous to previousIdentity)
                }
                if (current != null && currentIdentity != null) {
                    add(current to currentIdentity)
                }
            }
            backdropLayers.forEach { (item, identity) ->
                key(identity) {
                    HeroBackdropLayer(
                        item = item,
                        artSize = artSize,
                        alpha = {
                            when {
                                // Identical backdrop: it stays on screen as it is, with no fade.
                                sameBackdrop -> 1f
                                // The arriving backdrop is painted over the departing one at full
                                // strength, so the blend stays at the true mix of the two.
                                identity == currentIdentity -> fade.value
                                else -> 1f
                            }
                        }
                    )
                }
            }
        }

        // The sharp artwork is keyed on its URL, not on the item: moving between two episodes
        // of one show keeps the composed, loaded picture and its full opacity with no fade at
        // all. When the artwork differs, the old picture fades out over the first half of the
        // fade and the new one fades in over the second half, so only one of them is ever drawn
        // at a time and the crossfade pays for one artwork blit per frame, not two.
        val previousArtUrl = previous?.heroArtUrl()
        val currentArtUrl = current?.heroArtUrl()
        val sameArt = previousArtUrl != null && previousArtUrl == currentArtUrl
        val artLayers = buildList {
            if (!sameArt) {
                previousArtUrl?.let { add(it to HeroArtRole.Departing) }
            }
            currentArtUrl?.let { url ->
                add(
                    url to when {
                        sameArt -> HeroArtRole.Same
                        previousArtUrl != null -> HeroArtRole.Arriving
                        else -> HeroArtRole.Entering
                    }
                )
            }
        }
        artLayers.forEach { (url, role) ->
            key(url) {
                HeroSharpArt(
                    url = url,
                    size = artSize,
                    alpha = { heroArtAlpha(role, fade.value) }
                )
            }
        }
    }
}

/**
 * One item's backdrop base: its UltraBlur gradient, or the blurred artwork that stands in for the
 * gradient when the server sends no corner colours, or the blurred poster when the item has no
 * wide artwork. Its opacity is applied to each draw rather than to a layer around the whole box,
 * so a crossfade between two backdrops does not need two full-screen offscreen buffers on every
 * frame.
 */
@Composable
private fun HeroBackdropLayer(
    item: MotionItem,
    artSize: IntSize,
    alpha: () -> Float
) {
    val hero = item.hero
    val artUrl = heroArtUrl(hero)
    Box(modifier = Modifier.fillMaxSize()) {
        if (hero == null || artUrl == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        this.alpha = alpha()
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
            ) {
                HeroBlurredArt(url = item.thumb, size = artSize)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(HERO_ART_SCRIM)
                )
            }
        } else {
            val blurColors = item.heroGradientColors()
            if (blurColors != null) {
                val blurBitmap = remember(blurColors) { heroUltraBlurBitmap(blurColors) }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind { drawBackdrop(blurBitmap, size, alpha()) }
                )
            } else {
                // Older servers send no corner colours: blurred artwork stands in for the gradient.
                HeroBlurredArt(url = artUrl, size = artSize, alpha = alpha)
            }
        }
    }
}

/**
 * The backdrop gradient for the hero, crossfading two UltraBlur gradients as one opaque bitmap.
 *
 * The two small gradients are mixed into one bitmap on the CPU each frame and drawn once, so the
 * GPU does one plain full-screen blit rather than two layered alpha-blended ones. Where the
 * colours are the same, as for two episodes of one show, the one bitmap is drawn unchanged.
 */
@Composable
private fun HeroGradientBackdrop(
    previousColors: HeroBlurColors,
    currentColors: HeroBlurColors,
    fade: Animatable<Float, AnimationVector1D>
) {
    if (previousColors == currentColors) {
        // Two episodes of one show: the gradient stays on screen as it is.
        val image = remember(currentColors) { heroUltraBlurBitmap(currentColors) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind { drawBackdrop(image, size) }
        )
    } else {
        val blend = remember(previousColors, currentColors) {
            HeroGradientBlend(
                from = heroBlurImage(previousColors).pixels,
                to = heroBlurImage(currentColors).pixels
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind { drawBackdrop(blend.imageAt(fade.value), size) }
        )
    }
}

/** Draws a backdrop bitmap over the whole screen; an opaque one replaces what is under it. */
private fun DrawScope.drawBackdrop(image: ImageBitmap, size: Size, alpha: Float = 1f) {
    drawImage(
        image = image,
        dstOffset = IntOffset.Zero,
        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
        alpha = alpha,
        filterQuality = FilterQuality.Low,
        blendMode = if (alpha >= 1f) BlendMode.Src else BlendMode.SrcOver
    )
}

/**
 * Mixes two cached UltraBlur gradients into one opaque bitmap for the hero crossfade. A step is a
 * few tens of thousands of integer operations, small next to the full-screen layer the GPU no
 * longer has to draw and blend; each step gets a new bitmap, so the frame being drawn can never
 * share pixels with the next one.
 */
private class HeroGradientBlend(private val from: IntArray, private val to: IntArray) {
    private val pixels = IntArray(from.size)
    private var lastWeight = -1
    private var lastImage: ImageBitmap? = null

    fun imageAt(fraction: Float): ImageBitmap {
        val weight = heroGradientWeight(fraction)
        lastImage?.let { if (weight == lastWeight) return it }
        blendHeroGradient(from, to, weight, pixels)
        val image = Bitmap.createBitmap(
            pixels,
            HERO_BLUR_BITMAP_WIDTH,
            HERO_BLUR_BITMAP_HEIGHT,
            Bitmap.Config.ARGB_8888
        ).asImageBitmap()
        lastWeight = weight
        lastImage = image
        return image
    }
}

/** How far a fade fraction has moved from the old gradient to the new one, on a 0..256 scale. */
internal fun heroGradientWeight(fraction: Float): Int =
    (fraction.coerceIn(0f, 1f) * 256f).roundToInt()

/** Mixes [from] toward [to] by [weight] (0..256) into [out], keeping every pixel opaque. */
internal fun blendHeroGradient(from: IntArray, to: IntArray, weight: Int, out: IntArray) {
    val inverse = 256 - weight
    for (i in from.indices) {
        val a = from[i]
        val b = to[i]
        out[i] = (0xFF shl 24) or
            ((((a ushr 16 and 0xFF) * inverse + (b ushr 16 and 0xFF) * weight) ushr 8) shl 16) or
            ((((a ushr 8 and 0xFF) * inverse + (b ushr 8 and 0xFF) * weight) ushr 8) shl 8) or
            (((a and 0xFF) * inverse + (b and 0xFF) * weight) ushr 8)
    }
}

/** The part one picture plays in the hero artwork fade. */
internal enum class HeroArtRole {
    /** Both items share the picture: it stays on screen as it is. */
    Same,
    /** The picture of the item losing focus: it fades out over the first half of the fade. */
    Departing,
    /** The new picture beside a departing one: it fades in over the second half of the fade. */
    Arriving,
    /** The only picture on screen: it fades in across the whole fade. */
    Entering
}

/**
 * How opaque the artwork is part-way through the hero fade. Departing and arriving pictures never
 * show together: the departing one is gone by halfway and the arriving one starts there, so a
 * frame draws one picture, not two.
 */
internal fun heroArtAlpha(role: HeroArtRole, fade: Float): Float {
    val f = fade.coerceIn(0f, 1f)
    return when (role) {
        HeroArtRole.Same -> 1f
        HeroArtRole.Departing -> (1f - 2f * f).coerceAtLeast(0f)
        HeroArtRole.Arriving -> (2f * f - 1f).coerceAtLeast(0f)
        HeroArtRole.Entering -> f
    }
}

/** The item's wide artwork, when it has one. */
private fun MotionItem.heroArtUrl(): String? = heroArtUrl(hero)

private fun heroArtUrl(hero: PlexHeroInfo?): String? =
    hero?.artUrl?.takeIf { it.isNotBlank() }

/** The item's UltraBlur gradient colours, when it draws artwork with a gradient behind it. */
private fun MotionItem.heroGradientColors(): HeroBlurColors? {
    val hero = hero ?: return null
    if (heroArtUrl(hero) == null) return null
    return hero.ultraBlurColors?.toHeroBlurColors()
}

/**
 * What an item's gradient layer draws: the wide artwork and its UltraBlur colours, or the blurred
 * poster when the item has no wide artwork. Episodes of one show share it, which is how the
 * backdrop tells an episode change within a show from a change of show.
 */
private data class HeroBackdropIdentity(
    val artUrl: String?,
    val blurColors: PlexUltraBlurColors?,
    val posterThumb: String?
)

private fun MotionItem.heroBackdropIdentity(): HeroBackdropIdentity {
    val artUrl = heroArtUrl()
    return if (artUrl != null) {
        HeroBackdropIdentity(artUrl = artUrl, blurColors = hero?.ultraBlurColors, posterThumb = null)
    } else {
        HeroBackdropIdentity(artUrl = null, blurColors = null, posterThumb = thumb)
    }
}

/** The blurred full-screen picture used when there is no UltraBlur gradient to draw. */
@Composable
private fun HeroBlurredArt(url: String, size: IntSize, alpha: () -> Float = { 1f }) {
    if (url.isBlank()) return
    var loaded by remember(url) { mutableStateOf(false) }
    val loadAlpha by animateFloatAsState(
        targetValue = if (loaded) 1f else 0f,
        animationSpec = tween(HERO_ART_LOAD_FADE_MILLIS),
        label = "heroArtLoad"
    )
    // The picture is blurred, so a half-size decode reads the same stretched over the screen
    // and has a quarter of the pixels to blur and hold.
    val requestSize = remember(size) {
        IntSize(max(1, size.width / 2), max(1, size.height / 2))
    }
    AsyncImage(
        model = rememberPosterRequest(
            url = url,
            posterSize = requestSize,
            transformation = HeroArtBlur
        ),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                this.alpha = alpha() * loadAlpha
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
        onSuccess = { loaded = true }
    )
}

/**
 * The sharp wide artwork: two thirds of the screen in each direction, pinned to the top-right
 * corner, with the soft mask Plex fades it into the gradient baked into the bitmap's alpha by
 * [HeroArtFade] as Coil decodes it. Drawing the masked bitmap is one image blit per frame.
 */
@Composable
private fun HeroSharpArt(url: String, size: IntSize, alpha: () -> Float) {
    var loaded by remember(url) { mutableStateOf(false) }
    val loadAlpha by animateFloatAsState(
        targetValue = if (loaded) 1f else 0f,
        animationSpec = tween(HERO_ART_LOAD_FADE_MILLIS),
        label = "heroArtLoad"
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawWithContent {
                // The half of the fade this picture is not part of draws nothing at all.
                if (alpha() * loadAlpha > 0f) drawContent()
            }
    ) {
        AsyncImage(
            model = rememberPosterRequest(
                url = url,
                posterSize = size,
                transformation = HeroArtFade
            ),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxWidth(HERO_ART_SHARP_FRACTION)
                .fillMaxHeight(HERO_ART_SHARP_FRACTION)
                .graphicsLayer {
                    this.alpha = alpha() * loadAlpha
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
            onSuccess = { loaded = true }
        )
    }
}

/**
 * Builds the UltraBlur gradient Plex draws behind the hero: each corner colour radiates inward as
 * an elliptical falloff and the four are added together over black. The falloff is (1 - d)^2.2
 * out to 1.25 screen widths and heights, which is what the Plex app's backdrop measures as on a
 * 1920x1080 screen. The gradient is smooth, so it is baked into a small bitmap once per item and
 * stretched over the screen rather than shaded per pixel on every frame.
 *
 * The falloff is read from a lookup table rather than computed with pow for every pixel, and the
 * bitmaps are kept in a small cache, so a new hero adds only a few milliseconds to the frame it
 * arrives on and returning to an item costs no work at all. Each entry also keeps its pixels, so
 * two gradients can be mixed into one for the crossfade without reading the bitmap back.
 */
private fun heroUltraBlurBitmap(colors: HeroBlurColors): ImageBitmap = heroBlurImage(colors).image

private fun heroBlurImage(colors: HeroBlurColors): HeroBlurImage {
    heroBlurBitmapCache.get(colors)?.let { return it }
    val widthPx = HERO_BLUR_BITMAP_WIDTH
    val heightPx = HERO_BLUR_BITMAP_HEIGHT
    val corners = listOf(
        floatArrayOf(0f, 0f, colors.topLeft.red, colors.topLeft.green, colors.topLeft.blue),
        floatArrayOf(1f, 0f, colors.topRight.red, colors.topRight.green, colors.topRight.blue),
        floatArrayOf(1f, 1f, colors.bottomRight.red, colors.bottomRight.green, colors.bottomRight.blue),
        floatArrayOf(0f, 1f, colors.bottomLeft.red, colors.bottomLeft.green, colors.bottomLeft.blue)
    )
    val weightLut = FloatArray(HERO_BLUR_WEIGHT_LUT_SIZE + 1) { i ->
        (1f - i.toFloat() / HERO_BLUR_WEIGHT_LUT_SIZE).pow(HERO_BLUR_EXPONENT)
    }
    val invRadius = 1f / HERO_BLUR_RADIUS_FRACTION
    val xTerms = Array(corners.size) { FloatArray(widthPx) }
    val yTerms = Array(corners.size) { FloatArray(heightPx) }
    corners.forEachIndexed { k, corner ->
        for (x in 0 until widthPx) {
            val dx = ((x + 0.5f) / widthPx - corner[0]) * invRadius
            xTerms[k][x] = dx * dx
        }
        for (y in 0 until heightPx) {
            val dy = ((y + 0.5f) / heightPx - corner[1]) * invRadius
            yTerms[k][y] = dy * dy
        }
    }
    val pixels = IntArray(widthPx * heightPx)
    var index = 0
    for (y in 0 until heightPx) {
        for (x in 0 until widthPx) {
            var red = 0f
            var green = 0f
            var blue = 0f
            for (k in corners.indices) {
                val d2 = xTerms[k][x] + yTerms[k][y]
                if (d2 < 1f) {
                    val weightIndex = (sqrt(d2) * HERO_BLUR_WEIGHT_LUT_SIZE).roundToInt()
                        .coerceIn(0, HERO_BLUR_WEIGHT_LUT_SIZE)
                    val weight = weightLut[weightIndex]
                    val corner = corners[k]
                    red += weight * corner[2]
                    green += weight * corner[3]
                    blue += weight * corner[4]
                }
            }
            pixels[index++] = (0xFF shl 24) or
                ((red.coerceIn(0f, 1f) * 255f).roundToInt() shl 16) or
                ((green.coerceIn(0f, 1f) * 255f).roundToInt() shl 8) or
                (blue.coerceIn(0f, 1f) * 255f).roundToInt()
        }
    }
    val image = Bitmap.createBitmap(pixels, widthPx, heightPx, Bitmap.Config.ARGB_8888).asImageBitmap()
    val blurred = HeroBlurImage(image, pixels)
    heroBlurBitmapCache.put(colors, blurred)
    return blurred
}

/** One baked gradient: the bitmap the GPU draws, and the pixels a crossfade mixes. */
private class HeroBlurImage(val image: ImageBitmap, val pixels: IntArray)

@Immutable
private data class HeroBlurColors(
    val topLeft: Color,
    val topRight: Color,
    val bottomRight: Color,
    val bottomLeft: Color
)

/** Reads the four RRGGBB strings Plex sends, or null when any of them is missing or malformed. */
private fun PlexUltraBlurColors.toHeroBlurColors(): HeroBlurColors? {
    fun parse(hex: String?): Color? {
        val clean = hex?.trim()?.removePrefix("#") ?: return null
        if (clean.length != 6) return null
        val value = clean.toLongOrNull(16) ?: return null
        return Color(0xFF000000L or value)
    }
    return HeroBlurColors(
        topLeft = parse(topLeft) ?: return null,
        topRight = parse(topRight) ?: return null,
        bottomRight = parse(bottomRight) ?: return null,
        bottomLeft = parse(bottomLeft) ?: return null
    )
}

/**
 * The hero's logo and text, crossfading from the item that was focused to the one that is.
 *
 * The text blocks are stacked and their alpha is read only while drawing, so the fade moves the
 * text without recomposing it on every frame. The logo is keyed on what it draws instead: episodes
 * of one show share the show's logo, so moving between them leaves it on screen untouched while
 * only the episode title, facts and summary crossfade.
 */
@Composable
private fun HeroText(
    previous: MotionItem?,
    current: MotionItem?,
    fade: Animatable<Float, AnimationVector1D>,
    heroLogos: Map<String, String?>,
    heroCasts: Map<String, List<String>>,
    heroImages: PlexHeroImageSizes
) {
    Box(modifier = Modifier.fillMaxSize()) {
        // Keyed like the backdrop so the departing text block keeps its composition and layout
        // through the fade and only the new item's block is built.
        val items = listOfNotNull(previous, current)
        items.forEach { item ->
            key(item.ratingKey) {
                HeroBlock(
                    item = item,
                    heroCasts = heroCasts,
                    alpha = { if (item.ratingKey == current?.ratingKey) fade.value else 1f - fade.value }
                )
            }
        }

        val movieLogoPixels = rememberHeroLogoPixels(heroImages, isEpisode = false)
        val episodeLogoPixels = rememberHeroLogoPixels(heroImages, isEpisode = true)
        val previousLogo = previous?.let {
            heroLogoContent(it, heroLogos, movieLogoPixels, episodeLogoPixels)
        }
        val currentLogo = current?.let {
            heroLogoContent(it, heroLogos, movieLogoPixels, episodeLogoPixels)
        }
        val sameLogo = previousLogo != null && previousLogo == currentLogo
        val logoLayers = buildList {
            if (previousLogo != null && !sameLogo) add(previousLogo)
            if (currentLogo != null) add(currentLogo)
        }
        logoLayers.forEach { logo ->
            key(logo) {
                HeroLogoLayer(
                    logo = logo,
                    alpha = {
                        when {
                            sameLogo -> 1f
                            logo == currentLogo -> fade.value
                            else -> 1f - fade.value
                        }
                    }
                )
            }
        }
    }
}

/**
 * One item's hero text, in the places the Plex app puts them (measured on a 1920x1080 capture at
 * density 2, where 1 dp is two pixels):
 *
 *  - the logo or title block sits in an 80 dp slot starting 64 dp from the top and 64 dp from the
 *    left, its bottom edge at 144 dp; an episode puts the show's logo in the top half of that slot
 *    and the episode title under it;
 *  - the facts line's row starts at 149 dp from the top (its glyphs at 153 dp), with the age
 *    rating in an outlined badge;
 *  - the summary starts at 177 dp, two lines at most, with the cast line right under it.
 *
 * The facts line and the summary keep their places even when the item has nothing to put in them,
 * so a one-line summary or an episode without a date does not move the rest of the block. The
 * logo is drawn by [HeroText] in its own layer, above this block.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HeroBlock(
    item: MotionItem,
    heroCasts: Map<String, List<String>>,
    alpha: () -> Float,
    modifier: Modifier = Modifier
) {
    val hero = item.hero
    if (hero == null) {
        // Shelves cached before the hero carried its own text: show the title until the refresh
        // that is already on its way replaces them.
        Box(modifier = modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .offset(x = HERO_START_PADDING, y = HERO_TITLE_TOP)
                    .height(HERO_TITLE_SLOT_HEIGHT)
                    .widthIn(max = HERO_LOGO_MAX_WIDTH)
                    .graphicsLayer {
                        this.alpha = alpha()
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    },
                contentAlignment = Alignment.BottomStart
            ) {
                Text(
                    text = item.title,
                    style = HeroTitleStyle,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        return
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (hero.isEpisode) {
            EpisodeTitleBlock(hero, alpha)
        }
        HeroMetaRow(hero, alpha)
        HeroSummaryAndCast(hero, castOverride = heroCasts[item.ratingKey], alpha = alpha)
    }
}

/**
 * The episode title under the show's logo. The logo takes the top 50 dp of the title slot,
 * followed by a 9 dp gap, so the episode title starts 123 dp from the top.
 */
@Composable
private fun EpisodeTitleBlock(hero: PlexHeroInfo, alpha: () -> Float) {
    Box(
        modifier = Modifier
            .offset(
                x = HERO_START_PADDING,
                y = HERO_TITLE_TOP + HERO_EPISODE_LOGO_SLOT_HEIGHT + HERO_LOGO_TO_EPISODE_GAP
            )
            .widthIn(max = HERO_LOGO_MAX_WIDTH)
            .graphicsLayer {
                this.alpha = alpha()
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
    ) {
        EpisodeTitleText(hero.episodeTitle.orEmpty())
    }
}

/**
 * The logo where the server keeps one, and the plain text title where it does not, in the title
 * slot: 80 dp tall, starting 64 dp from the top and 64 dp from the left.
 *
 * A movie's logo is bottom-aligned in the slot and can use its full 80 dp. An episode shows the
 * show's logo in the top 50 dp of the slot, with the episode's own title under it (drawn by
 * [EpisodeTitleBlock]), so a logo that is smaller than its slot keeps the episode title on the
 * same line as every other episode. While an episode's logo is still being fetched the top of the
 * slot stays empty; a show with no selected logo draws its title there on one line, which fits
 * the 50 dp slot without running into the episode title.
 *
 * The layer carries its own fade, so the hero crossfade gives a layer only to the area the logo
 * draws in rather than to the whole screen.
 */
@Composable
private fun HeroLogoLayer(logo: HeroLogo, alpha: () -> Float) {
    val slotHeight = if (logo.isEpisode) HERO_EPISODE_LOGO_SLOT_HEIGHT else HERO_TITLE_SLOT_HEIGHT
    Box(
        modifier = Modifier
            .offset(x = HERO_START_PADDING, y = HERO_TITLE_TOP)
            .height(slotHeight)
            .widthIn(max = HERO_LOGO_MAX_WIDTH)
            .graphicsLayer {
                this.alpha = alpha()
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
        contentAlignment = if (logo.isEpisode) Alignment.TopStart else Alignment.BottomStart
    ) {
        when (logo) {
            is HeroLogo.Image -> HeroLogo(
                url = logo.url,
                pixels = logo.pixels,
                maxHeight = slotHeight
            )
            is HeroLogo.Text -> HeroFallbackText(title = logo.title, maxLines = logo.maxLines)
        }
    }
}

/**
 * What the hero's title slot draws for an item: its logo at the size the slot draws it, the plain
 * title when the server has no selected logo, or nothing while a logo asked for on focus is still
 * on its way. Keyed by content in [HeroText], so items sharing a logo keep one layer on screen.
 */
private sealed interface HeroLogo {
    val isEpisode: Boolean

    data class Image(
        val url: String,
        val pixels: IntSize,
        override val isEpisode: Boolean
    ) : HeroLogo

    data class Text(
        val title: String,
        val maxLines: Int,
        override val isEpisode: Boolean
    ) : HeroLogo
}

private fun heroLogoContent(
    item: MotionItem,
    heroLogos: Map<String, String?>,
    movieLogoPixels: IntSize,
    episodeLogoPixels: IntSize
): HeroLogo? {
    val hero = item.hero ?: return null
    val logoKey = hero.logoKey
    val logoUrl = hero.logoUrl ?: logoKey?.let { heroLogos[it] }
    return when {
        logoUrl != null -> HeroLogo.Image(
            url = logoUrl,
            pixels = if (hero.isEpisode) episodeLogoPixels else movieLogoPixels,
            isEpisode = hero.isEpisode
        )
        // A logo asked for on focus stays unresolved until the view model holds the answer, and
        // the slot stays empty so the large title style never flashes above the episode title.
        logoKey != null && logoKey !in heroLogos -> null
        // A null answer from the view model means the server has no selected logo for the item.
        else -> HeroLogo.Text(
            title = hero.title ?: item.title,
            maxLines = if (hero.isEpisode) 1 else 2,
            isEpisode = hero.isEpisode
        )
    }
}

/**
 * The pixel box the logo is decoded at: as wide as a logo can draw by the tallest this item's
 * logo slot draws it. Plex serves the logo at 720x160 px; an episode's 50 dp slot draws it no
 * taller than 100 px, so decoding the same logo at that height keeps a smaller bitmap in memory.
 */
@Composable
private fun rememberHeroLogoPixels(heroImages: PlexHeroImageSizes, isEpisode: Boolean): IntSize {
    val density = LocalDensity.current
    val episodeHeightPx = with(density) { HERO_EPISODE_LOGO_SLOT_HEIGHT.roundToPx() }
    return remember(heroImages, isEpisode, episodeHeightPx) {
        IntSize(
            width = heroImages.logoWidthPx,
            height = if (isEpisode) episodeHeightPx else heroImages.logoHeightPx
        )
    }
}

/** The title in text, for an item with no logo art. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HeroFallbackText(title: String, maxLines: Int = 2) {
    Text(
        text = title,
        style = HeroTitleStyle,
        color = Color.White,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = HERO_TITLE_TEXT_MAX_WIDTH)
    )
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun EpisodeTitleText(title: String) {
    Text(
        text = title,
        style = HeroEpisodeTitleStyle,
        color = Color.White,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/**
 * The clear logo drawn at its own aspect ratio, fitted into the logo slot. It fades in when the
 * image arrives so a logo fetched on focus does not snap onto the hero.
 */
@Composable
private fun HeroLogo(
    url: String,
    pixels: IntSize,
    maxHeight: Dp
) {
    var loaded by remember(url) { mutableStateOf(false) }
    val alpha by animateFloatAsState(
        targetValue = if (loaded) 1f else 0f,
        animationSpec = tween(HERO_LOGO_FADE_MILLIS),
        label = "heroLogo"
    )
    AsyncImage(
        model = rememberPosterRequest(url, pixels),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .heightIn(max = maxHeight)
            .widthIn(max = HERO_LOGO_MAX_WIDTH)
            .graphicsLayer {
                this.alpha = alpha
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
        onSuccess = { loaded = true }
    )
}

/**
 * The facts line: year, runtime and genres for a film; release date or season and episode,
 * runtime and rating for an episode, with a not-yet-released episode's date in amber and led by
 * "Releasing". The age rating, when Plex gives one, ends the line as an outlined badge.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HeroMetaRow(hero: PlexHeroInfo, alpha: () -> Float) {
    val today = remember { LocalDate.now() }
    val parts = remember(hero, today) { heroMetaParts(hero, today) }
    val rating = hero.contentRating?.takeIf { it.isNotBlank() }
    if (parts.isEmpty() && rating == null) return

    Row(
        modifier = Modifier
            .offset(x = HERO_START_PADDING, y = HERO_META_TOP)
            .height(HERO_META_ROW_HEIGHT)
            .graphicsLayer {
                this.alpha = alpha()
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
        horizontalArrangement = Arrangement.spacedBy(HERO_META_GAP),
        verticalAlignment = Alignment.CenterVertically
    ) {
        parts.forEach { part ->
            Text(
                text = part.text,
                style = HeroMetaStyle,
                color = if (part.amber) PlexAmber else Color.White.copy(alpha = 0.8f),
                maxLines = 1
            )
        }
        if (rating != null) {
            RatingBadge(rating)
        }
    }
}

@Immutable
internal data class HeroMetaPart(val text: String, val amber: Boolean = false)

/**
 * The pieces of the facts line, in the Plex app's order. An episode that has not aired yet leads
 * with "Releasing <day>, <date>" in amber and leaves the date out of its usual place; an episode
 * that has aired leads with its season and episode and then its air date.
 */
internal fun heroMetaParts(hero: PlexHeroInfo, today: LocalDate = LocalDate.now()): List<HeroMetaPart> {
    val parts = mutableListOf<HeroMetaPart>()
    if (hero.isEpisode) {
        val airedOn = hero.airDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val upcoming = airedOn != null && airedOn.isAfter(today)
        if (upcoming) {
            parts += HeroMetaPart("Releasing " + airedOn.format(HERO_RELEASING_DATE_FORMAT), amber = true)
        }
        seasonEpisodeLabel(hero.seasonNumber, hero.episodeNumber)?.let { parts += HeroMetaPart(it) }
        if (airedOn != null && !upcoming) {
            parts += HeroMetaPart(airedOn.format(HERO_AIR_DATE_FORMAT))
        } else if (airedOn == null && !hero.airDate.isNullOrBlank()) {
            parts += HeroMetaPart(hero.airDate)
        }
        formatHeroRuntime(hero.duration, isEpisode = true)?.let { parts += HeroMetaPart(it) }
    } else {
        hero.year?.takeIf { it > 0 }?.let { parts += HeroMetaPart(it.toString()) }
        formatHeroRuntime(hero.duration, isEpisode = false)?.let { parts += HeroMetaPart(it) }
        hero.genres.takeIf { it.isNotEmpty() }?.let { parts += HeroMetaPart(it.joinToString(", ")) }
    }
    return parts
}

/** "S4 • E5", or whichever half Plex gave, or null when it gave neither. */
private fun seasonEpisodeLabel(seasonNumber: Int?, episodeNumber: Int?): String? {
    val parts = listOfNotNull(
        seasonNumber?.let { "S$it" },
        episodeNumber?.let { "E$it" }
    )
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" • ")
}

/**
 * Runtime the way the Plex home hero writes it: "2h 35m" for films, and minutes only for
 * episodes ("60m"), which Plex never folds into an hour on this line.
 */
internal fun formatHeroRuntime(durationMs: Long?, isEpisode: Boolean): String? {
    if (durationMs == null || durationMs <= 0L) return null
    val totalMinutes = (durationMs / 60_000L).toInt()
    if (totalMinutes <= 0) return null
    if (isEpisode) return "${totalMinutes}m"
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
        hours > 0 -> "${hours}h"
        else -> "${minutes}m"
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RatingBadge(rating: String) {
    Box(
        modifier = Modifier
            .height(HERO_BADGE_HEIGHT)
            .background(Color.Black.copy(alpha = HERO_BADGE_BACKGROUND_ALPHA), HERO_BADGE_SHAPE)
            .border(1.dp, Color.White.copy(alpha = HERO_BADGE_BORDER_ALPHA), HERO_BADGE_SHAPE)
            .padding(horizontal = HERO_BADGE_HORIZONTAL_PADDING),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = rating,
            style = HeroMetaStyle,
            color = Color.White,
            maxLines = 1
        )
    }
}

/**
 * The summary, two lines at most, with the first four cast names under it. [castOverride] is the
 * full cast list fetched for an episode whose shelf listing stopped at three names.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HeroSummaryAndCast(
    hero: PlexHeroInfo,
    castOverride: List<String>? = null,
    alpha: () -> Float
) {
    val summary = hero.summary
    val cast = (castOverride ?: hero.cast).joinToString(", ")
    if (summary.isNullOrBlank() && cast.isBlank()) return

    Column(
        modifier = Modifier
            .offset(x = HERO_START_PADDING, y = HERO_SUMMARY_TOP)
            .widthIn(max = HERO_TEXT_MAX_WIDTH)
            .graphicsLayer {
                this.alpha = alpha()
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
    ) {
        if (!summary.isNullOrBlank()) {
            Text(
                text = summary,
                style = HeroSummaryStyle,
                color = Color.White.copy(alpha = 0.8f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (cast.isNotBlank()) {
            if (!summary.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(HERO_SUMMARY_TO_CAST_GAP))
            }
            Text(
                text = cast,
                style = HeroCastStyle,
                color = Color.White.copy(alpha = 0.6f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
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
 * The three animations of the transition: the rows' travel, the departing row's fade and the hero
 * crossfade. Each snaps to zero and runs again rather than retargeting, so two quick presses play
 * the transition twice instead of blending one into the next.
 */
@Stable
private class MotionAnimation {
    val travel = Animatable(1f)
    val depart = Animatable(1f)
    val heroFade = Animatable(1f)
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
    val thumb: String,
    /** Null for a shelf with nothing to resume, which draws no bar. */
    val progressFraction: Float?,
    /** Hero text and artwork, carried in from the shelf listing. */
    val hero: PlexHeroInfo? = null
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
                        thumb = it.thumb,
                        progressFraction = it.progressFraction,
                        hero = it.hero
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
                        thumb = it.thumb,
                        progressFraction = null,
                        hero = it.hero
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
                        thumb = it.thumb,
                        progressFraction = null,
                        hero = it.hero
                    )
                }
            )
        )
    }
}

/** The Plex app's own text family, bundled so the hero matches its weight and letter shapes. */
private val HeroFontFamily = FontFamily(
    Font(R.font.inter_display_medium, FontWeight.Medium),
    Font(R.font.inter_display_semibold, FontWeight.SemiBold),
    Font(R.font.inter_display_bold, FontWeight.Bold)
)

/** Plex lays every hero line out tight against the font's ascent, with no extra top padding. */
private val HeroNoFontPadding = PlatformTextStyle(includeFontPadding = false)

private val HeroTitleStyle = TextStyle(
    fontFamily = HeroFontFamily,
    fontWeight = FontWeight.Bold,
    fontSize = 24.sp,
    lineHeight = 28.sp,
    platformStyle = HeroNoFontPadding
)

private val HeroEpisodeTitleStyle = TextStyle(
    fontFamily = HeroFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 16.5.sp,
    lineHeight = 22.sp,
    platformStyle = HeroNoFontPadding
)

private val HeroSummaryStyle = TextStyle(
    fontFamily = HeroFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 12.sp,
    lineHeight = 16.sp,
    platformStyle = HeroNoFontPadding
)

private val HeroMetaStyle = TextStyle(
    fontFamily = HeroFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 10.sp,
    lineHeight = 16.sp,
    platformStyle = HeroNoFontPadding
)

private val HeroCastStyle = TextStyle(
    fontFamily = HeroFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 11.sp,
    lineHeight = 16.sp,
    platformStyle = HeroNoFontPadding
)

/**
 * Where the hero text sits, in dp from the top-left of the screen. Every number comes from the
 * Plex app's own layout on a 1920x1080 TV at density 2.
 */
private val HERO_START_PADDING = SCREEN_HORIZONTAL_PADDING
private val HERO_TITLE_TOP = 64.dp
private val HERO_TITLE_SLOT_HEIGHT = 80.dp
private val HERO_EPISODE_LOGO_SLOT_HEIGHT = 50.dp
private val HERO_LOGO_TO_EPISODE_GAP = 9.dp
private val HERO_META_TOP = 149.dp
private val HERO_META_ROW_HEIGHT = 16.dp
private val HERO_META_GAP = 13.dp
private val HERO_SUMMARY_TOP = 177.dp
private val HERO_SUMMARY_TO_CAST_GAP = 7.5.dp

/** A logo is never wider than this, nor taller than the title slot it sits in. */
private val HERO_LOGO_MAX_WIDTH = 360.dp

/** Text titles wrap sooner than logos: "Demon Slayer: Kimetsu no Yaiba" breaks after "no". */
private val HERO_TITLE_TEXT_MAX_WIDTH = 340.dp

/** Summary and cast line: Plex wraps the summary at about 416 dp. */
private val HERO_TEXT_MAX_WIDTH = 416.dp

private val HERO_BADGE_HEIGHT = 16.dp
private val HERO_BADGE_SHAPE = RoundedCornerShape(4.dp)
private val HERO_BADGE_HORIZONTAL_PADDING = 4.dp
private const val HERO_BADGE_BACKGROUND_ALPHA = 0.3f
private const val HERO_BADGE_BORDER_ALPHA = 0.4f

/** A day before the item's date Plex calls it "Releasing"; this is how it writes that date. */
private val HERO_RELEASING_DATE_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
private val HERO_AIR_DATE_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

/**
 * The dark gradient laid over a blurred poster when an item has no wide artwork. It is strongest
 * at the left edge and clears before the middle of the screen.
 */
private val HERO_ART_SCRIM = Brush.horizontalGradient(
    0f to Color.Black.copy(alpha = 0.45f),
    0.35f to Color.Black.copy(alpha = 0.25f),
    0.6f to Color.Black.copy(alpha = 0f)
)

/** The sharp artwork covers two thirds of the screen in each direction, pinned top-right. */
private const val HERO_ART_SHARP_FRACTION = 2f / 3f

/** Each UltraBlur corner colour reaches 1.25 screen widths and heights before it fades out. */
private const val HERO_BLUR_RADIUS_FRACTION = 1.25f

/** Falloff of one corner colour with distance, measured from the Plex app's backdrop. */
private const val HERO_BLUR_EXPONENT = 2.2f

/** The small bitmap the UltraBlur gradient is baked into; stretched to fill the screen. */
private const val HERO_BLUR_BITMAP_WIDTH = 240
private const val HERO_BLUR_BITMAP_HEIGHT = 135

/** How long focus must rest on a card in the same row before the hero changes to it. */
private const val HERO_FOCUS_DELAY_MILLIS = 500L

/** Resolution of the UltraBlur falloff lookup table, and how many gradients are cached. */
private const val HERO_BLUR_WEIGHT_LUT_SIZE = 1024
private const val HERO_BLUR_BITMAP_CACHE_ENTRIES = 24

/** Baked UltraBlur gradients, keyed by corner colours, so revisiting an item costs no work. */
private val heroBlurBitmapCache = LruCache<HeroBlurColors, HeroBlurImage>(HERO_BLUR_BITMAP_CACHE_ENTRIES)

private const val HERO_ART_LOAD_FADE_MILLIS = 200
private const val HERO_LOGO_FADE_MILLIS = 150

private val SHELF_TITLE_GAP = 6.dp
