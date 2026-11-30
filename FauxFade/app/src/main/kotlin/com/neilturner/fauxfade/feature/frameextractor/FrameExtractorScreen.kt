package com.neilturner.fauxfade.feature.frameextractor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.neilturner.fauxfade.BuildConfig
import com.neilturner.fauxfade.core.player.ui.MemoryReadout
import com.neilturner.fauxfade.core.player.ui.PlayingQualityLabel
import com.neilturner.fauxfade.core.player.ui.SlotPlayerSurface
import com.neilturner.fauxfade.core.player.ui.StartupLoader
import com.neilturner.fauxfade.core.player.ui.StillOverlay
import com.neilturner.fauxfade.core.player.ui.TransitionCountdown

/**
 * The frame-extractor feature: one surface, and the next clip's blurred first frame dissolving in
 * over each change.
 *
 * No picker, unlike the older features: the quality comes from the shared menu and is handed to the
 * view model at construction, so there is exactly one thing this screen can be doing once playback
 * has started, and it is the loop. The three branches are the three states the view model can
 * actually be in while this screen is up.
 */
@OptIn(ExperimentalTvMaterial3Api::class, UnstableApi::class)
@Composable
fun FrameExtractorScreen(
	viewModel: FrameExtractorViewModel,
	modifier: Modifier = Modifier,
) {
	val phase by viewModel.phase.collectAsStateWithLifecycle()
	when (phase) {
		Phase.PLAYING -> FrameExtractorPlayer(viewModel = viewModel, modifier = modifier)
		Phase.STARTING -> StartupLoader(loading = true, modifier = modifier.fillMaxSize())
		Phase.FAILED -> NothingPlayable(viewModel = viewModel, modifier = modifier)
	}
}

/**
 * The playback half: one surface, the still that covers its re-open, and the readouts.
 *
 * One `SurfaceView`, like PixelCopy, because the still is decoded from the file rather than read
 * off the board - there is nothing to swap between and no second decoder to keep warm.
 */
@OptIn(UnstableApi::class, ExperimentalTvMaterial3Api::class)
@Composable
private fun FrameExtractorPlayer(
	viewModel: FrameExtractorViewModel,
	modifier: Modifier = Modifier,
) {
	val loading by viewModel.loading.collectAsStateWithLifecycle()

	DisposableEffect(viewModel) {
		viewModel.start()
		onDispose { viewModel.stop() }
	}

	Box(
		modifier =
			modifier
				.fillMaxSize()
				// True black rather than the app's off-black: this is the letterbox around the
				// picture, and anything lighter reads as a glowing edge on a dark television.
				.background(Color.Black),
	) {
		SlotPlayerSurface(
			player = viewModel.player(),
			visible = true,
			modifier = Modifier.fillMaxSize(),
		)

		val stillFrame by viewModel.stillFrame.collectAsStateWithLifecycle()
		val stillPhase by viewModel.stillPhase.collectAsStateWithLifecycle()
		StillOverlay(
			stillFrame = stillFrame,
			stillPhase = stillPhase,
			// Ramped, not snapped: the still arrives over video that is still playing, so
			// arriving from nothing is the effect. The view model waits this long before it
			// re-opens the player, so the two have to agree.
			dissolveMs = DISSOLVE_MS.toInt(),
			blurRadius = STILL_BLUR_DP,
			modifier = Modifier.fillMaxSize(),
		)

		if (BuildConfig.DEBUG) {
			val memoryMb by viewModel.memoryMb.collectAsStateWithLifecycle()
			MemoryReadout(memoryMb = memoryMb, modifier = Modifier.align(Alignment.TopStart))
		}

		val seconds by viewModel.remainingSeconds.collectAsStateWithLifecycle()
		TransitionCountdown(seconds = seconds, modifier = Modifier.align(Alignment.TopEnd))

		val quality by viewModel.playingQuality.collectAsStateWithLifecycle()
		PlayingQualityLabel(quality = quality, modifier = Modifier.align(Alignment.BottomEnd))

		// Last, so it covers the surface and the readouts until the opening clip has a frame.
		StartupLoader(loading = loading, modifier = Modifier.fillMaxSize())
	}
}

/**
 * What is left when the catalogue had no clips at the chosen quality: the reason, rather than the
 * spinner this feature used to leave up for good.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun NothingPlayable(
	viewModel: FrameExtractorViewModel,
	modifier: Modifier = Modifier,
) {
	val quality by viewModel.playingQuality.collectAsStateWithLifecycle()
	Box(
		modifier = modifier.fillMaxSize().background(Color.Black),
		contentAlignment = Alignment.Center,
	) {
		Text(
			text = "No clips playable at ${quality.label}.",
			style = MaterialTheme.typography.titleMedium,
			color = MaterialTheme.colorScheme.onSurface,
		)
	}
}

/** How hard the still is blurred. A render effect on the GPU, so the bitmap stays sharp. */
private val STILL_BLUR_DP = 8.dp

/** How long the still takes to fade in. The view model's delay and this tween must agree. */
private const val DISSOLVE_MS = 750L
