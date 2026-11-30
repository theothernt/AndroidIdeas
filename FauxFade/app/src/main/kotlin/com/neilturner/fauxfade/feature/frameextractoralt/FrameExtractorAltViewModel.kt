package com.neilturner.fauxfade.feature.frameextractoralt

import android.app.Application
import android.graphics.Bitmap
import android.os.Debug
import android.util.Log
import androidx.annotation.OptIn
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.neilturner.fauxfade.BuildConfig
import com.neilturner.fauxfade.TAG
import com.neilturner.fauxfade.core.media.AerialAsset
import com.neilturner.fauxfade.core.media.Quality
import com.neilturner.fauxfade.core.media.VideoCatalog
import com.neilturner.fauxfade.core.media.VideoItem
import com.neilturner.fauxfade.core.player.PlayerSlot
import com.neilturner.fauxfade.core.player.StillPhase
import com.neilturner.fauxfade.core.player.createPlayerSlots
import com.neilturner.fauxfade.core.stats.FrameStats
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.time.TimeSource

/**
 * The alt frame-extractor feature: one player, and the still is the next clip's first frame taken
 * by Media3's [androidx.media3.inspector.frame.FrameExtractor] with a downscale effect.
 *
 * The loop is the same shape as `FrameExtractor`'s: clip N plays, the still of clip N+1 fades in
 * over it while it is still playing, the player re-opens on clip N+1 under the opaque cover, and the
 * still fades off once that clip has drawn a frame. What differs is the capture, not the sequence.
 *
 * The reason to keep a second method for the same effect is the colour handling: Media3 decodes
 * into an 8-bit bitmap and tone-maps HDR on the way, which the hand-rolled demux-and-convert path
 * does not do. The cost is a heavier capture - it brings up a codec through the transformer - so it
 * is worth having both, measured side by side at each quality.
 */
@OptIn(UnstableApi::class)
class FrameExtractorAltViewModel(
	application: Application,
	private val startQuality: Quality,
) : AndroidViewModel(application) {
	private lateinit var player: ExoPlayer
	private val slot = PlayerSlot.PRIMARY
	private val extractor = Media3FrameExtractor(application)
	private val frameStats = FrameStats(slot.name)

	private val _phase = MutableStateFlow<Phase>(Phase.STARTING)
	val phase: StateFlow<Phase> = _phase.asStateFlow()

	private val _playingQuality = MutableStateFlow(startQuality)
	val playingQuality: StateFlow<Quality> = _playingQuality.asStateFlow()

	private val _stillFrame = MutableStateFlow<Bitmap?>(null)
	val stillFrame: StateFlow<Bitmap?> = _stillFrame.asStateFlow()

	private val _stillPhase = MutableStateFlow(StillPhase.HIDDEN)
	val stillPhase: StateFlow<StillPhase> = _stillPhase.asStateFlow()

	private val _remainingSeconds = MutableStateFlow(SECONDS_PER_SEGMENT)

	/** Seconds left in the current segment, published in whole seconds. */
	val remainingSeconds: StateFlow<Int> = _remainingSeconds.asStateFlow()

	/** True until the opening clip has a frame on screen; nothing worth showing before that. */
	private val _loading = MutableStateFlow(true)
	val loading: StateFlow<Boolean> = _loading.asStateFlow()

	private val _memoryMb = MutableStateFlow(0L)
	val memoryMb: StateFlow<Long> = _memoryMb.asStateFlow()

	private val assetsLoaded = CompletableDeferred<List<AerialAsset>>()

	/**
	 * The clips in the order this run plays them, held rather than re-rolled: the loop walks this
	 * list for the whole run, so asking again partway through would swap the clip out mid-handoff.
	 */
	private lateinit var order: List<VideoItem>

	private var loopJob: Job? = null
	private var memoryJob: Job? = null

	/** True while [beginPlayback] is building the player, so a second caller cannot join in. */
	private var starting = false

	/** True between [beginPlayback] building the player and [onCleared] releasing it. */
	private var live = false

	init {
		viewModelScope.launch {
			assetsLoaded.complete(VideoCatalog.load(application))
			beginPlayback()
		}
	}

	fun player(): ExoPlayer = player

	/** Draws the ten clips, builds the player sized for them, and moves to the playing phase. */
	private suspend fun beginPlayback() {
		if (starting || _phase.value == Phase.PLAYING) return
		starting = true
		try {
			order = VideoCatalog.pick(assetsLoaded.await(), startQuality)
			if (order.isEmpty()) {
				Log.e(TAG, "startup: no clips available for $startQuality")
				_phase.value = Phase.FAILED
				return
			}
			player = createPlayerSlots(getApplication(), startQuality, listOf(slot)).getValue(slot)
			live = true
			player.addAnalyticsListener(frameStats)
			Log.i(TAG, "startup: $startQuality, ${order.size} clips")
			_phase.value = Phase.PLAYING
		} finally {
			starting = false
		}
	}

	fun start() {
		if (loopJob != null || !live) return
		Log.i(TAG, "alt: mode=FRAME_EXTRACTOR_ALT, one player, media3 extractor")
		loopJob = viewModelScope.launch { runPlaylistLoop() }
		startMemoryWatch()
	}

	/** Polls the process's PSS. Every handoff allocates and drops a full frame, so it is watched. */
	private fun startMemoryWatch() {
		if (!BuildConfig.DEBUG || memoryJob != null) return
		memoryJob =
			viewModelScope.launch {
				while (isActive) {
					val kb =
						withContext(Dispatchers.IO) {
							val info = Debug.MemoryInfo()
							runCatching { Debug.getMemoryInfo(info) }.getOrDefault(Unit)
							info.totalPss.toLong()
						}
					_memoryMb.value = kb / 1024
					delay(MEMORY_POLL_MS)
				}
			}
	}

	/** Stops the loop and leaves the player holding its frame, without releasing it. */
	fun stop() {
		loopJob?.cancel()
		loopJob = null
		memoryJob?.cancel()
		memoryJob = null
		if (live) player.pause()
	}

	private suspend fun runPlaylistLoop() =
		coroutineScope {
			var currentIndex = 0
			_loading.value = true
			Log.i(TAG, "playlist: ${order.map { it.uri.substringAfterLast('/') }}")

			val opened = player.firstRenderSignal()
			val startedAt = TimeSource.Monotonic.markNow()
			player.playFromStart(order[currentIndex])
			if (withTimeoutOrNull(STARTUP_FRAME_TIMEOUT_MS) { opened.await() } == null) {
				Log.w(TAG, "startup: no first frame in ${STARTUP_FRAME_TIMEOUT_MS}ms")
			}
			Log.i(TAG, "startup: first frame after ${startedAt.elapsedNow().inWholeMilliseconds}ms")
			_loading.value = false

			while (coroutineContext.isActive) {
				val nextIndex = (currentIndex + 1) % order.size
				val next = order[nextIndex]

				// Started early, while the outgoing clip still plays. The capture runs on the main
				// thread because Media3's extractor is single-threaded; awaiting it does not block.
				var pending: Deferred<Bitmap?>? = null
				tickSegment { pending = async { extractor.firstFrame(next.toMediaItem()) } }

				val t0 = TimeSource.Monotonic.markNow()
				val extraction = pending ?: async { extractor.firstFrame(next.toMediaItem()) }
				val still = withTimeoutOrNull(EXTRACT_TIMEOUT_MS) { extraction.await() }
				val extractMs = t0.elapsedNow().inWholeMilliseconds

				if (still == null) {
					// Nothing to fade in: cut, and skip the dissolve rather than holding the loop.
					val name = next.uri.substringAfterLast('/')
					Log.w(TAG, "alt: no frame for $name after ${extractMs}ms, cutting instead")
					_stillFrame.value = null
					_stillPhase.value = StillPhase.HIDDEN
					player.playFromStart(next)
					Log.i(TAG, "frames: " + frameStats.segment(player, PLAY_DURATION_MS) { 0L })
					Log.i(TAG, "timing: extractMs=$extractMs still=false handoffMs=${t0.elapsedNow().inWholeMilliseconds}")
				} else {
					// Faded in over the clip that is ending: the picture being watched turns into
					// the next clip's own first frame.
					_stillFrame.value = still
					_stillPhase.value = StillPhase.DISSOLVING
					delay(DISSOLVE_MS + STILL_LEAD_IN_MS)
					Log.i(TAG, "frames: " + frameStats.segment(player, PLAY_DURATION_MS + DISSOLVE_MS) { 0L })

					// Fully opaque now, so the outgoing picture can be stopped and swapped out
					// underneath the cover.
					player.pause()

					// Re-open on the next clip, and only start fading once it has drawn a frame, so
					// the fade never runs over an empty surface.
					val firstFrame = player.firstRenderSignal()
					player.playFromStart(next)
					val rendered = withTimeoutOrNull(FIRST_FRAME_WAIT_MS) { firstFrame.await() }
					if (rendered == null) {
						Log.w(TAG, "alt: ${next.uri.substringAfterLast('/')} had no first frame")
					}
					_stillPhase.value = StillPhase.FADING
					Log.i(
						TAG,
						"timing: extractMs=$extractMs dissolveMs=$DISSOLVE_MS " +
							"handoffMs=${t0.elapsedNow().inWholeMilliseconds} firstFrame=${rendered == true}",
					)
				}

				currentIndex = nextIndex
			}
		}

	/**
	 * Runs the countdown for one segment and calls [onExtractPoint] at [EXTRACT_AFTER_MS], which is
	 * when the extraction of the next clip's first frame is handed off to run in the background.
	 */
	private suspend fun tickSegment(onExtractPoint: () -> Unit) {
		val start = TimeSource.Monotonic.markNow()
		var started = false
		while (true) {
			val elapsed = start.elapsedNow().inWholeMilliseconds
			if (elapsed >= PLAY_DURATION_MS) break
			if (!started && elapsed >= EXTRACT_AFTER_MS) {
				started = true
				onExtractPoint()
			}
			_remainingSeconds.value = secondsLeft(PLAY_DURATION_MS - elapsed)
			delay(COUNTDOWN_TICK_MS)
		}
		_remainingSeconds.value = 0
	}

	override fun onCleared() {
		loopJob?.cancel()
		memoryJob?.cancel()
		if (live) {
			live = false
			player.release()
		}
	}
}

/** Which part of this feature is up: a start in flight, the loop, or a catalogue with nothing in it. */
enum class Phase {
	/** The catalogue is being picked over and the player built. */
	STARTING,

	/** The video loop. */
	PLAYING,

	/** A start found nothing playable at the chosen quality. */
	FAILED,
}

/** Completes the first time this player renders a frame, detaching its listener when awaited. */
private fun ExoPlayer.firstRenderSignal(): CompletableDeferred<Boolean> {
	val signal = CompletableDeferred<Boolean>()
	val listener =
		object : Player.Listener {
			override fun onRenderedFirstFrame() {
				signal.complete(true)
			}
		}
	addListener(listener)
	signal.invokeOnCompletion { removeListener(listener) }
	return signal
}

@OptIn(UnstableApi::class)
private fun ExoPlayer.playFromStart(item: VideoItem) {
	playWhenReady = true
	setMediaItem(item.toMediaItem(), C.TIME_UNSET)
	prepare()
}

/** Rounds a countdown up, so the readout holds each number for its whole second. */
private fun secondsLeft(remainingMs: Long): Int = ceil(remainingMs / 1000.0).toInt().coerceAtLeast(0)

/** How long each video plays before the handoff to the next clip. */
private const val PLAY_DURATION_MS = 15_000L

/** Seconds in a segment: what the countdown reads from, and the resolution it is published at. */
private const val SECONDS_PER_SEGMENT = (PLAY_DURATION_MS / 1000).toInt()

/**
 * Point in the segment at which the next clip's first frame starts being decoded. The Media3
 * extractor is the slower of the two captures, so it gets the whole segment to work with; the
 * result does not depend on when it is asked for.
 */
private const val EXTRACT_AFTER_MS = 2_000L

/**
 * How long the loop waits for an extraction that was started at [EXTRACT_AFTER_MS]. Generous
 * because it has already had thirteen seconds, and only there so a capture that never returns
 * cannot hold the loop.
 */
private const val EXTRACT_TIMEOUT_MS = 8_000L

/**
 * How long the still takes to fade in over the outgoing clip. The loop's delay and this tween must
 * agree; it is also declared in the screen, which is what hands it to the overlay.
 */
private const val DISSOLVE_MS = 750L

/**
 * Pause between the still becoming fully opaque and re-opening the player, so the cover is up
 * before anything behind it changes. One or two frames is enough.
 */
private const val STILL_LEAD_IN_MS = 150L

/**
 * How long the fade-out waits for the new clip to draw a frame before starting anyway, so the still
 * never fades out over an empty surface.
 */
private const val FIRST_FRAME_WAIT_MS = 3_000L

/** How long to wait for the opening clip to render, before clearing the loader anyway. */
private const val STARTUP_FRAME_TIMEOUT_MS = 15_000L

/** One tick of the segment countdown. */
private const val COUNTDOWN_TICK_MS = 100L

/** How often the memory readout is refreshed. PSS is a binder call, so it is not free. */
private const val MEMORY_POLL_MS = 2_000L
