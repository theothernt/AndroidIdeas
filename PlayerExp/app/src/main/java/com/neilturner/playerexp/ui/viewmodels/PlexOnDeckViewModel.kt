package com.neilturner.playerexp.ui.viewmodels

import android.app.Application
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.neilturner.playerexp.R
import com.neilturner.playerexp.data.plex.OnDeckItem
import com.neilturner.playerexp.data.plex.PlexAccountStore
import com.neilturner.playerexp.data.plex.PlexApi
import com.neilturner.playerexp.data.plex.PlexHeroImageSizes
import com.neilturner.playerexp.data.plex.PLEX_ITEM_TYPE_EPISODE
import com.neilturner.playerexp.data.plex.PLEX_ITEM_TYPE_MOVIE
import com.neilturner.playerexp.data.plex.PlexLibraryChanges
import com.neilturner.playerexp.data.plex.PlexLibraryItem
import com.neilturner.playerexp.data.plex.PlexLibrarySections
import com.neilturner.playerexp.data.plex.PlexLibraryEvent
import com.neilturner.playerexp.data.plex.PlexWebSocketObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val LOG_TAG = "PlexOnDeck"

/**
 * Plex pushes a firehose of activity, several frames a second while something is playing, so events
 * are collected for [EVENT_QUIET_PERIOD_MILLIS] before anything is fetched. A refetch costs a
 * request and a parse, and the row looks the same a second later either way.
 */
private const val EVENT_QUIET_PERIOD_MILLIS = 2_000L

/**
 * Socket events redraw the row, but Plex does not announce On Deck membership: starting an episode
 * that was not already in the queue produces progress frames and nothing else, so the only way to
 * notice it joined is to ask. One request a minute is cheap and bounds how long a new or finished
 * item can be missing.
 */
private const val REVALIDATE_INTERVAL_MILLIS = 60_000L

/** How long a burst of play positions for an item we do not hold waits before asking again. */
private const val MEMBERSHIP_HINT_QUIET_MILLIS = 3_000L

/**
 * How many cards the Continue Watching shelf holds, the same handful Plex's own clients show there.
 * The server is asked for just these rather than trimming the answer, so the response is the size the
 * shelf is drawn at.
 */
private const val CONTINUE_WATCHING_ITEM_LIMIT = 4

/** How many items each of the added-later shelves holds. A shelf is a starting point, not a library. */
    private const val SHELF_ITEM_LIMIT = 30

    /**
     * Frames quieter than this are worth applying. A play position moves a few hundred milliseconds
     * at a time, so anything faster only nudges a bar a little; settling them cuts the row's
     * recompositions from several a second to a couple a minute without the bar lagging noticeably.
     */
    private const val PROGRESS_DEBOUNCE_MILLIS = 250L


/**
 * The three shelves on the screen: what is being watched, and the newest additions on the server.
 */
@Immutable
data class PlexOnDeckShelves(
    val continueWatching: List<OnDeckItem>,
    val latestEpisodes: List<PlexLibraryItem>,
    val latestMovies: List<PlexLibraryItem>
) {
    val isEmpty: Boolean
        get() = continueWatching.isEmpty() && latestEpisodes.isEmpty() && latestMovies.isEmpty()
}

@Immutable
sealed interface PlexOnDeckUiState {
    data object NotAuthorised : PlexOnDeckUiState
    data object Loading : PlexOnDeckUiState
    data class Success(val shelves: PlexOnDeckShelves) : PlexOnDeckUiState
    data class Error(val message: String) : PlexOnDeckUiState
}

@OptIn(FlowPreview::class)
class PlexOnDeckViewModel(application: Application) : AndroidViewModel(application) {
    private val store = PlexAccountStore(application.applicationContext)
    private val api = PlexApi(store.clientIdentifier())

    private val _uiState = MutableStateFlow<PlexOnDeckUiState>(PlexOnDeckUiState.Loading)
    val uiState: StateFlow<PlexOnDeckUiState> = _uiState.asStateFlow()

    private var requestedPosterSize: IntSize? = null
    private var requestedHeroImages: PlexHeroImageSizes? = null

    /**
     * Clear logos fetched on demand for the home hero, keyed by the item that carries each one.
     * Plex list responses rarely include them, so the hero asks when an item first takes focus;
     * the result stays here so focus returning to it is instant. A null value is the server's
     * answer that the item has no selected logo, kept so the item is not asked for again.
     */
    private val _heroLogos = MutableStateFlow<Map<String, String?>>(emptyMap())
    val heroLogos: StateFlow<Map<String, String?>> = _heroLogos.asStateFlow()
    private val requestedHeroLogoKeys = mutableSetOf<String>()

    /**
     * Full cast lists fetched on demand for episodes whose shelf listing stopped at three names,
     * keyed by the episode's rating key. Plex's own home hubs give an episode its whole cast and
     * the hero shows the first four names, so the fourth comes from here.
     */
    private val _heroCasts = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val heroCasts: StateFlow<Map<String, List<String>>> = _heroCasts.asStateFlow()
    private val requestedHeroCastKeys = mutableSetOf<String>()

    /**
     * Where the focus was when the screen was last on, per shelf, so coming back from a show page
     * lands on the card the user left rather than at the top of the page.
     *
     * Keyed on the item's rating key rather than its position: a shelf that refetches while the user
     * is away can reorder or lengthen, and an index would then point at a different episode. This
     * lives on the ViewModel, which navigation keeps for as long as the screen is on the back stack,
     * so it outlives the composition without needing to be saved.
     */
    private val shelfFocus = mutableStateMapOf<String, String>()
    private var activeShelfId by mutableStateOf<String?>(null)

    /** The rating key the focus was on in [shelfId], or null if the shelf has never held it. */
    fun focusedRatingKey(shelfId: String): String? = shelfFocus[shelfId]

    /**
     * The shelf that should take focus when the screen opens: the one the user was last on, or
     * null on a first visit, which leaves the screen to fall back to its own default.
     */
    fun lastFocusedShelfId(): String? = activeShelfId

    fun rememberShelfFocus(shelfId: String, ratingKey: String) {
        shelfFocus[shelfId] = ratingKey
        activeShelfId = shelfId
    }

    /**
     * Refetches are requested through a conflated channel and run on a single consumer, so a burst
     * of events, or arriving while a fetch is already running, collapses into one extra fetch
     * instead of a queue of them.
     */
    private val refreshRequests = Channel<Unit>(Channel.CONFLATED)

    /** Play positions seen for items the row does not hold, which is how a new item announces itself. */
    private val membershipHints = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    init {
        viewModelScope.launch {
            for (request in refreshRequests) {
                performRefresh()
            }
        }
        // Progress frames arrive several a second while something is playing, and each one only
        // moves a bar on a card that is already on screen. Applying them as they arrive meant
        // recomposing the whole row per frame, so they are settled first: a burst collapses into
        // one apply, which is all a bar needs. The membership hint below still fires on its own
        // quiet period, and the gaps between bursts are long enough that this never delays a
        // refresh.
        viewModelScope.launch {
            PlexWebSocketObserver.events
                .filterIsInstance<PlexLibraryEvent.ProgressChanged>()
                .debounce(PROGRESS_DEBOUNCE_MILLIS)
                .collect { event ->
                    if (!applyProgress(event)) {
                        // A position for something the row does not hold is the only hint that it
                        // has just joined, since Plex announces no membership change of its own.
                        membershipHints.tryEmit(Unit)
                    }
                }
        }
        // Those hints are settled like a library change: starting an episode sends a burst of them.
        viewModelScope.launch {
            membershipHints
                .debounce(MEMBERSHIP_HINT_QUIET_MILLIS)
                .collect {
                    Log.d(LOG_TAG, "Progress for an item not in the row, refreshing On Deck")
                    requestRefresh()
                }
        }
        // Library changes are the ones worth settling: a scan or a queue change arrives in bursts.
        viewModelScope.launch {
            PlexWebSocketObserver.events
                .filterIsInstance<PlexLibraryEvent.LibraryChanged>()
                .debounce(EVENT_QUIET_PERIOD_MILLIS)
                .collect { event ->
                    Log.d(LOG_TAG, "Library changed (${event.source}), refreshing On Deck")
                    requestRefresh()
                }
        }
        viewModelScope.launch {
            while (isActive) {
                delay(REVALIDATE_INTERVAL_MILLIS)
                Log.d(LOG_TAG, "Periodic revalidation")
                requestRefresh()
            }
        }
    }

    /**
     * Paints whatever is cached straight away, then refreshes. [posterSize] is the pixel size the
     * cards draw at, which is also the size asked of Plex.
     *
     * Every visit revalidates. Coming back to the screen is the natural moment to ask the server what
     * changed while the user was away, and a cached copy is only worth a minute: the row would
     * otherwise keep showing whatever it had, and a new episode started elsewhere would not appear
     * until the copy happened to age out. The cache decides how fast something appears, not whether
     * the server is asked.
     */
    fun loadOnDeck(posterSize: IntSize, heroImages: PlexHeroImageSizes? = null) {
        val heroSizeChanged = requestedHeroImages != heroImages
        val sizeChanged = requestedPosterSize != posterSize || heroSizeChanged
        if (heroSizeChanged) {
            // The cached logo URLs were built for the old pixel size, so they are asked for again
            // at the new one.
            _heroLogos.value = emptyMap()
            requestedHeroLogoKeys.clear()
            _heroCasts.value = emptyMap()
            requestedHeroCastKeys.clear()
        }
        requestedPosterSize = posterSize
        requestedHeroImages = heroImages

        if (sizeChanged) {
            _uiState.value = PlexOnDeckCache.read(posterSize)
                ?.let { PlexOnDeckUiState.Success(it) }
                ?: PlexOnDeckCache.readStale(posterSize)
                    ?.let { PlexOnDeckUiState.Success(it) }
                ?: PlexOnDeckUiState.Loading
        }
        requestRefresh()
    }

    private fun requestRefresh() {
        refreshRequests.trySend(Unit)
    }

    /**
     * Asks Plex for the clear logo of one item (the show, for an episode) and keeps it for the
     * hero. Each key is asked for once, including when the server has no logo for it, so moving
     * across a row does not repeat requests that already came back empty.
     */
    fun requestHeroLogo(logoKey: String) {
        val sizes = requestedHeroImages ?: return
        if (logoKey.isBlank() || !requestedHeroLogoKeys.add(logoKey)) return
        viewModelScope.launch {
            // The account store decrypts on every read, so it is opened off the main thread: a
            // focus move starts these requests next to the animation and must not stall it.
            val outcome: Result<String?>? = withContext(Dispatchers.IO) {
                val token = store.accountToken()
                val serverUrl = store.serverUrl()
                if (token == null || serverUrl == null) {
                    null
                } else {
                    try {
                        Result.success(
                            api.showTitleArt(
                                serverUrl = serverUrl,
                                accountToken = token,
                                showRatingKey = logoKey,
                                widthPx = sizes.logoWidthPx,
                                heightPx = sizes.logoHeightPx,
                                // The Plex hero shows only the logo the server marks selected;
                                // an unselected alternative leaves the plain title in its place.
                                selectedOnly = true
                            )
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
            }
            when {
                outcome == null -> {
                    // Not linked yet: let a later focus ask again rather than pinning the fallback.
                    requestedHeroLogoKeys.remove(logoKey)
                }
                outcome.isSuccess -> {
                    // A null url is the server's answer that it has no selected logo: record it so
                    // the hero draws the text title and the item is not asked for again.
                    _heroLogos.value = _heroLogos.value + (logoKey to outcome.getOrNull())
                }
                else -> {
                    requestedHeroLogoKeys.remove(logoKey)
                    Log.w(LOG_TAG, "Hero logo failed for $logoKey: ${outcome.exceptionOrNull()?.message}")
                }
            }
        }
    }

    /**
     * Asks Plex for one episode's full cast list and keeps it for the hero. Each episode is asked
     * for once, including when the request comes back empty, so moving across a row does not
     * repeat it.
     */
    fun requestHeroCast(itemRatingKey: String) {
        if (itemRatingKey.isBlank() || !requestedHeroCastKeys.add(itemRatingKey)) return
        viewModelScope.launch {
            // Off the main thread for the same reason as the logo request: the account store
            // decrypts on read and the focus animation is already running.
            val cast: List<String>? = try {
                withContext(Dispatchers.IO) {
                    val token = store.accountToken()
                    val serverUrl = store.serverUrl()
                    if (token == null || serverUrl == null) {
                        null
                    } else {
                        api.episodeCast(
                            serverUrl = serverUrl,
                            accountToken = token,
                            ratingKey = itemRatingKey
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Hero cast failed for $itemRatingKey: ${e.message}")
                requestedHeroCastKeys.remove(itemRatingKey)
                return@launch
            }
            if (cast != null) {
                _heroCasts.value = _heroCasts.value + (itemRatingKey to cast)
            } else {
                // The request did not answer with a cast: allow a later focus to retry.
                requestedHeroCastKeys.remove(itemRatingKey)
            }
        }
    }

    private suspend fun performRefresh() {
        val posterSize = requestedPosterSize ?: return
        val heroImages = requestedHeroImages
        when (val result = withContext(Dispatchers.IO) { fetchOnDeck(posterSize, heroImages) }) {
            is LoadResult.Authorised -> {
                PlexOnDeckCache.write(result.shelves, posterSize)
                // The copy on screen now matches the server, so the socket's stale mark is spent.
                PlexLibraryChanges.clear()
                _uiState.value = PlexOnDeckUiState.Success(result.shelves)
                Log.d(
                    LOG_TAG,
                    "Refreshed shelves: continueWatching=${result.shelves.continueWatching.size}, " +
                        "latestEpisodes=${result.shelves.latestEpisodes.size}, " +
                        "latestMovies=${result.shelves.latestMovies.size}"
                )
            }

            LoadResult.NotAuthorised -> _uiState.value = PlexOnDeckUiState.NotAuthorised
            is LoadResult.Failed -> {
                // A background refresh that fails must not wipe a row the user is looking at.
                if (_uiState.value is PlexOnDeckUiState.Success) {
                    Log.w(LOG_TAG, "Background refresh failed, keeping the row on screen: ${result.message}")
                } else {
                    _uiState.value = PlexOnDeckUiState.Error(result.message)
                }
            }
        }
    }

    /**
     * Redraws one card's bar from a play position rather than refetching the row, so the bar keeps up
     * with playback in another client. Returns false when the row does not hold that item, which is
     * the caller's cue that the row membership itself may have moved.
     *
     * The bar only, and never the order: reordering here against what the server would say makes the
     * item jump to the front on the way back from playback and snap back on the refresh that follows.
     */
    private fun applyProgress(event: PlexLibraryEvent.ProgressChanged): Boolean {
        val current = _uiState.value as? PlexOnDeckUiState.Success ?: return false
        val index = current.shelves.continueWatching.indexOfFirst { it.ratingKey == event.ratingKey }
        if (index < 0) return false

        val items = current.shelves.continueWatching.toMutableList()
        val item = items[index]
        val patched = item.copy(
            viewOffset = event.viewOffset,
            duration = event.duration?.takeIf { it > 0L } ?: item.duration
        )
        if (patched == item) return true
        items[index] = patched
        Log.d(LOG_TAG, "Progress for ${event.ratingKey}: ${patched.viewOffset}/${patched.duration}")

        val updated = current.shelves.copy(continueWatching = items)
        _uiState.value = PlexOnDeckUiState.Success(updated)
        requestedPosterSize?.let { PlexOnDeckCache.write(updated, it) }
        return true
    }

    /** Runs on [Dispatchers.IO]: the Ktor body parse, the URL building and the logging all happen here. */
    private suspend fun fetchOnDeck(
        posterSize: IntSize,
        heroImages: PlexHeroImageSizes?
    ): LoadResult {
        val token = store.accountToken() ?: return LoadResult.NotAuthorised
        return try {
            var serverUrl = store.serverUrl()
            if (serverUrl == null) {
                val info = api.serverInfo(token)
                serverUrl = info?.uri
                if (serverUrl != null) {
                    store.saveLinkedAccount(token, info.name, serverUrl)
                }
            }
            if (serverUrl == null) {
                return LoadResult.Failed(
                    getApplication<Application>().getString(R.string.plex_on_deck_no_server)
                )
            }

            val items = api.onDeck(
                serverUrl = serverUrl,
                accountToken = token,
                posterWidthPx = posterSize.width,
                posterHeightPx = posterSize.height,
                limit = CONTINUE_WATCHING_ITEM_LIMIT,
                heroImages = heroImages
            )
            Log.d(LOG_TAG, "Loaded ${items.size} Continue Watching items")

            val sections = api.librarySections(serverUrl, token)
            val tvSection = PlexLibrarySections.pickTvShows(sections)?.key
            val movieSection = PlexLibrarySections.pickMovies(sections)?.key
            coroutineScope {
                // The two shelves do not depend on each other, so they are asked for at once.
                val episodes = async {
                    tvSection?.let { key ->
                        api.recentlyAddedInSection(
                            serverUrl = serverUrl,
                            accountToken = token,
                            sectionKey = key,
                            type = PLEX_ITEM_TYPE_EPISODE,
                            limit = SHELF_ITEM_LIMIT,
                            posterWidthPx = posterSize.width,
                            posterHeightPx = posterSize.height,
                            heroImages = heroImages
                        )
                    }.orEmpty()
                }
                val movies = async {
                    movieSection?.let { key ->
                        api.recentlyAddedInSection(
                            serverUrl = serverUrl,
                            accountToken = token,
                            sectionKey = key,
                            type = PLEX_ITEM_TYPE_MOVIE,
                            limit = SHELF_ITEM_LIMIT,
                            posterWidthPx = posterSize.width,
                            posterHeightPx = posterSize.height,
                            heroImages = heroImages
                        )
                    }.orEmpty()
                }
                LoadResult.Authorised(
                    PlexOnDeckShelves(
                        continueWatching = items,
                        latestEpisodes = episodes.await(),
                        latestMovies = movies.await()
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Failed to load On Deck: ${e.message}", e)
            LoadResult.Failed(
                getApplication<Application>().getString(R.string.plex_on_deck_error, e.message.orEmpty())
            )
        }
    }

    override fun onCleared() {
        refreshRequests.close()
        api.close()
        super.onCleared()
    }

    private sealed interface LoadResult {
        data object NotAuthorised : LoadResult
        data class Authorised(val shelves: PlexOnDeckShelves) : LoadResult
        data class Failed(val message: String) : LoadResult
    }
}
