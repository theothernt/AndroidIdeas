package com.neilturner.fauxfade.feature.frameextractoralt

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.MediaItem
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.inspector.frame.FrameExtractor
import com.neilturner.fauxfade.TAG
import kotlinx.coroutines.guava.await
import kotlin.time.TimeSource

/**
 * Takes the still with Media3's own extractor instead of the hand-rolled one.
 *
 * [FrameExtractor] is the framework's answer to the same problem: it decodes a frame out of a
 * [MediaItem] without a player, applies a list of [androidx.media3.common.Effect]s to it, and hands
 * back a bitmap. The effect list is what makes it worth having here - a [Presentation] effect
 * downscales the decode to 1920x1080 on the way out, and because the output is an 8-bit bitmap the
 * transformer tone-maps HDR sources to SDR BT.709 for free. That is the part the hand-rolled path
 * cannot do: it reads YUV planes and assumes BT.709 limited range, so an HDR clip comes out wrong.
 *
 * **Threading.** The extractor is documented as single-threaded, so it is built, used and closed on
 * the one thread the loop's coroutines run on - the main thread. `await()` suspends rather than
 * blocking, and the decoding happens on the extractor's own thread, so the main thread is free the
 * whole time.
 *
 * Cost is not comparable with the demux-and-decode path: this brings up a MediaCodec through the
 * transformer, so it is expected to be slower to return, but it is asked for early in the segment
 * like every other still in this app.
 */
internal class Media3FrameExtractor(
	private val context: Context,
) {
	/**
	 * The first frame of [item], scaled to [STILL_WIDTH] x [STILL_HEIGHT], or null if extraction
	 * failed.
	 *
	 * Scaled with [Presentation.LAYOUT_SCALE_TO_FIT], so a non-16:9 source is letterboxed into the
	 * still rather than cropped.
	 */
	@SuppressLint("UnsafeOptInUsageError")
	// @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
	@OptIn(UnstableApi::class)
	suspend fun firstFrame(item: MediaItem): Bitmap? {
		val started = TimeSource.Monotonic.markNow()
		val frame =
			runCatching {
				FrameExtractor
					.Builder(context, item)
					//.setEnableUltraHdr(false)
					//.setExtractHdrFrames(false)
					.setEffects(
						listOf(
							Presentation.createForWidthAndHeight(
								STILL_WIDTH,
								STILL_HEIGHT,
								Presentation.LAYOUT_SCALE_TO_FIT,
							),
						),
					).build()
					// FrameExtractor is AutoCloseable and holds a decoder and a surface; the loop runs
					// for hours, so every segment has to hand them back.
					.use { it.getFrame(0L).await().bitmap }
			}.onFailure { Log.w(TAG, "alt: could not read ${item.mediaId}", it) }
				.getOrNull()
		Log.i(
			TAG,
			"alt: ${started.elapsedNow().inWholeMilliseconds}ms ok=${frame != null} " +
				"size=${frame?.let { "${it.width}x${it.height}" }} ${item.mediaId}",
		)
		return frame
	}
}

/** The size the still is scaled to before it is drawn over the screen. */
private const val STILL_WIDTH = 1920
private const val STILL_HEIGHT = 1080
