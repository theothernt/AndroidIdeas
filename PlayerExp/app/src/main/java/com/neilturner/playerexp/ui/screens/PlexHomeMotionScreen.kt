package com.neilturner.playerexp.ui.screens

import android.graphics.Bitmap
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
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
 * The pixel sizes the home hero draws at: the wide artwork in a full-screen box (the sharp layer
 * draws it at two thirds of that, and the blurred fallback at full size), and the logo is fetched
 * in a box the shape of its slot, the widest a logo can be by the tallest it can be.
 */
@Composable
fun rememberHeroImageSizes(): PlexHeroImageSizes {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    return remember(configuration.screenWidthDp, configuration.screenHeightDp, density) {
        fun pixels(dp: Dp): Int = with(density) { dp.roundToPx() }
        PlexHeroImageSizes(
            artWidthPx = pixels(configuration.screenWidthDp.dp),
            artHeightPx = pixels(configuration.screenHeightDp.dp),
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

    // The hero's text and picture crossfade to the newly focused item together, the way Plex's do.
    LaunchedEffect(focusedItem?.ratingKey) {
        val item = focusedItem ?: return@LaunchedEffect
        if (item.ratingKey == currentHero?.ratingKey) return@LaunchedEffect
        motion.heroFade.snapTo(0f)
        previousHero = currentHero
        currentHero = item
        motion.heroFade.animateTo(1f, tween(spec.heroCrossfadeMillis))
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
 * The departing item stays underneath and fades out as the new one fades in. An item with no wide
 * artwork falls back to its poster, blurred, with the dark gradient over its text side.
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
            .background(MaterialTheme.colorScheme.surface)
    ) {
        previous?.let { item -> HeroBackdropLayer(item, artSize) { 1f - fade.value } }
        current?.let { item -> HeroBackdropLayer(item, artSize) { fade.value } }
    }
}

@Composable
private fun HeroBackdropLayer(
    item: MotionItem,
    artSize: IntSize,
    alpha: () -> Float
) {
    val hero = item.hero
    val artUrl = hero?.artUrl
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha() }
    ) {
        if (artUrl.isNullOrBlank()) {
            HeroBlurredArt(url = item.thumb, size = artSize)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(HERO_ART_SCRIM)
            )
        } else {
            val blurColors = hero.ultraBlurColors?.toHeroBlurColors()
            if (blurColors != null) {
                val blurBitmap = remember(blurColors) { heroUltraBlurBitmap(blurColors) }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            drawImage(
                                image = blurBitmap,
                                dstOffset = IntOffset.Zero,
                                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                                filterQuality = FilterQuality.Low
                            )
                        }
                )
            } else {
                // Older servers send no corner colours: blurred artwork stands in for the gradient.
                HeroBlurredArt(url = artUrl, size = artSize)
            }
            HeroSharpArt(url = artUrl, size = artSize)
        }
    }
}

/** The blurred full-screen picture used when there is no UltraBlur gradient to draw. */
@Composable
private fun HeroBlurredArt(url: String, size: IntSize) {
    if (url.isBlank()) return
    var loaded by remember(url) { mutableStateOf(false) }
    val loadAlpha by animateFloatAsState(
        targetValue = if (loaded) 1f else 0f,
        animationSpec = tween(HERO_ART_LOAD_FADE_MILLIS),
        label = "heroArtLoad"
    )
    AsyncImage(
        model = rememberPosterRequest(
            url = url,
            posterSize = size,
            transformation = HeroArtBlur
        ),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = loadAlpha },
        onSuccess = { loaded = true }
    )
}

/**
 * The sharp wide artwork: two thirds of the screen in each direction, pinned to the top-right
 * corner, with the soft mask Plex fades it into the gradient with. The mask is the product of a
 * horizontal ramp (clear at the left edge, full from four fifths across) and a vertical ramp
 * (full at the top, clear at the bottom), applied with DstIn inside an offscreen layer.
 */
@Composable
private fun HeroSharpArt(url: String, size: IntSize) {
    var loaded by remember(url) { mutableStateOf(false) }
    val loadAlpha by animateFloatAsState(
        targetValue = if (loaded) 1f else 0f,
        animationSpec = tween(HERO_ART_LOAD_FADE_MILLIS),
        label = "heroArtLoad"
    )
    Box(modifier = Modifier.fillMaxSize()) {
        AsyncImage(
            model = rememberPosterRequest(url = url, posterSize = size),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxWidth(HERO_ART_SHARP_FRACTION)
                .fillMaxHeight(HERO_ART_SHARP_FRACTION)
                .graphicsLayer {
                    alpha = loadAlpha
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .drawWithContent {
                    drawContent()
                    drawRect(brush = HERO_ART_HORIZONTAL_MASK, blendMode = BlendMode.DstIn)
                    drawRect(brush = HERO_ART_VERTICAL_MASK, blendMode = BlendMode.DstIn)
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
 */
private fun heroUltraBlurBitmap(
    colors: HeroBlurColors,
    widthPx: Int = HERO_BLUR_BITMAP_WIDTH,
    heightPx: Int = HERO_BLUR_BITMAP_HEIGHT
): ImageBitmap {
    val corners = listOf(
        Triple(0f, 0f, colors.topLeft),
        Triple(1f, 0f, colors.topRight),
        Triple(1f, 1f, colors.bottomRight),
        Triple(0f, 1f, colors.bottomLeft)
    )
    val pixels = IntArray(widthPx * heightPx)
    for (y in 0 until heightPx) {
        val fy = (y + 0.5f) / heightPx
        for (x in 0 until widthPx) {
            val fx = (x + 0.5f) / widthPx
            var red = 0f
            var green = 0f
            var blue = 0f
            for ((cx, cy, colour) in corners) {
                val dx = (fx - cx) / HERO_BLUR_RADIUS_FRACTION
                val dy = (fy - cy) / HERO_BLUR_RADIUS_FRACTION
                val d = sqrt(dx * dx + dy * dy)
                if (d < 1f) {
                    val weight = (1f - d).pow(HERO_BLUR_EXPONENT)
                    red += weight * colour.red
                    green += weight * colour.green
                    blue += weight * colour.blue
                }
            }
            pixels[y * widthPx + x] = (0xFF shl 24) or
                ((red.coerceIn(0f, 1f) * 255f).roundToInt() shl 16) or
                ((green.coerceIn(0f, 1f) * 255f).roundToInt() shl 8) or
                (blue.coerceIn(0f, 1f) * 255f).roundToInt()
        }
    }
    return Bitmap.createBitmap(pixels, widthPx, heightPx, Bitmap.Config.ARGB_8888).asImageBitmap()
}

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
 * The hero's text block, crossfading from the item that was focused to the one that is.
 *
 * The two blocks are stacked and their alpha is read only while drawing, so the fade moves the
 * text without recomposing it on every frame.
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
        previous?.let { item ->
            HeroBlock(
                item = item,
                heroLogos = heroLogos,
                heroCasts = heroCasts,
                heroImages = heroImages,
                modifier = Modifier.graphicsLayer { alpha = 1f - fade.value }
            )
        }
        current?.let { item ->
            HeroBlock(
                item = item,
                heroLogos = heroLogos,
                heroCasts = heroCasts,
                heroImages = heroImages,
                modifier = Modifier.graphicsLayer { alpha = fade.value }
            )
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
 * so a one-line summary or an episode without a date does not move the rest of the block.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HeroBlock(
    item: MotionItem,
    heroLogos: Map<String, String?>,
    heroCasts: Map<String, List<String>>,
    heroImages: PlexHeroImageSizes,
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
                    .widthIn(max = HERO_LOGO_MAX_WIDTH),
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
        HeroTitleBlock(hero, item, heroLogos, heroImages)
        HeroMetaRow(hero)
        HeroSummaryAndCast(hero, castOverride = heroCasts[item.ratingKey])
    }
}

/**
 * The logo where the server keeps one, and the plain text title where it does not.
 *
 * A movie's logo is bottom-aligned in the title slot and can use its full 80 dp. An episode shows
 * the show's logo in the top 50 dp of the slot, with the episode's own title under it, so a logo
 * that is smaller than its slot keeps the episode title on the same line as every other episode.
 * While an episode's logo is still being fetched the top of the slot stays empty; a show with no
 * selected logo draws its title there on one line, which fits the 50 dp slot without running
 * into the episode title.
 */
@Composable
private fun HeroTitleBlock(
    hero: PlexHeroInfo,
    item: MotionItem,
    heroLogos: Map<String, String?>,
    heroImages: PlexHeroImageSizes
) {
    val logoUrl = hero.logoUrl ?: hero.logoKey?.let { heroLogos[it] }
    // A logo asked for on focus stays unresolved until the view model holds the answer; a null
    // answer means the server has no selected logo for the item.
    val logoResolved = hero.logoKey == null || hero.logoKey in heroLogos
    val logoPixels = remember(heroImages) {
        IntSize(heroImages.logoWidthPx, heroImages.logoHeightPx)
    }

    if (hero.isEpisode) {
        Column(
            modifier = Modifier
                .offset(x = HERO_START_PADDING, y = HERO_TITLE_TOP)
                .height(HERO_TITLE_SLOT_HEIGHT)
                .widthIn(max = HERO_LOGO_MAX_WIDTH)
        ) {
            Box(
                modifier = Modifier.height(HERO_EPISODE_LOGO_SLOT_HEIGHT),
                contentAlignment = Alignment.TopStart
            ) {
                when {
                    logoUrl != null -> HeroLogo(
                        url = logoUrl,
                        pixels = logoPixels,
                        maxHeight = HERO_EPISODE_LOGO_SLOT_HEIGHT
                    )
                    // The logo is on its way: keep the slot empty so the large title style
                    // never flashes above the episode title.
                    !logoResolved -> Unit
                    // No selected logo: a single line in the title style fits the slot.
                    else -> HeroFallbackText(
                        title = hero.title ?: item.title,
                        maxLines = 1
                    )
                }
            }
            Spacer(modifier = Modifier.height(HERO_LOGO_TO_EPISODE_GAP))
            EpisodeTitleText(hero.episodeTitle.orEmpty())
        }
    } else {
        Box(
            modifier = Modifier
                .offset(x = HERO_START_PADDING, y = HERO_TITLE_TOP)
                .height(HERO_TITLE_SLOT_HEIGHT)
                .widthIn(max = HERO_LOGO_MAX_WIDTH),
            contentAlignment = Alignment.BottomStart
        ) {
            if (logoUrl != null) {
                HeroLogo(
                    url = logoUrl,
                    pixels = logoPixels,
                    maxHeight = HERO_TITLE_SLOT_HEIGHT
                )
            } else {
                HeroFallbackText(hero.title ?: item.title)
            }
        }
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
            .graphicsLayer { this.alpha = alpha },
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
private fun HeroMetaRow(hero: PlexHeroInfo) {
    val today = remember { LocalDate.now() }
    val parts = remember(hero, today) { heroMetaParts(hero, today) }
    val rating = hero.contentRating?.takeIf { it.isNotBlank() }
    if (parts.isEmpty() && rating == null) return

    Row(
        modifier = Modifier
            .offset(x = HERO_START_PADDING, y = HERO_META_TOP)
            .height(HERO_META_ROW_HEIGHT),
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
private fun HeroSummaryAndCast(hero: PlexHeroInfo, castOverride: List<String>? = null) {
    val summary = hero.summary
    val cast = (castOverride ?: hero.cast).joinToString(", ")
    if (summary.isNullOrBlank() && cast.isBlank()) return

    Column(
        modifier = Modifier
            .offset(x = HERO_START_PADDING, y = HERO_SUMMARY_TOP)
            .widthIn(max = HERO_TEXT_MAX_WIDTH)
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
private val HERO_START_PADDING = 64.dp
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

/**
 * The mask the sharp artwork fades in through, measured from the Plex app's own backdrop: clear
 * at the left edge, full from about four fifths across, and full at the top, clear at the bottom.
 */
private val HERO_ART_HORIZONTAL_MASK = Brush.horizontalGradient(
    0f to Color.Black.copy(alpha = 0f),
    0.06f to Color.Black.copy(alpha = 0f),
    0.19f to Color.Black.copy(alpha = 0.11f),
    0.31f to Color.Black.copy(alpha = 0.26f),
    0.44f to Color.Black.copy(alpha = 0.49f),
    0.56f to Color.Black.copy(alpha = 0.73f),
    0.69f to Color.Black.copy(alpha = 0.92f),
    0.82f to Color.Black.copy(alpha = 1f),
    1f to Color.Black.copy(alpha = 1f)
)

private val HERO_ART_VERTICAL_MASK = Brush.verticalGradient(
    0f to Color.Black,
    0.10f to Color.Black,
    0.25f to Color.Black.copy(alpha = 0.97f),
    0.42f to Color.Black.copy(alpha = 0.68f),
    0.58f to Color.Black.copy(alpha = 0.37f),
    0.75f to Color.Black.copy(alpha = 0.12f),
    0.92f to Color.Black.copy(alpha = 0.02f),
    1f to Color.Black.copy(alpha = 0f)
)

private const val HERO_ART_LOAD_FADE_MILLIS = 200
private const val HERO_LOGO_FADE_MILLIS = 150

private val SHELF_TITLE_GAP = 6.dp
