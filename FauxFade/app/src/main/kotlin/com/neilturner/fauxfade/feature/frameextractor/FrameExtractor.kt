package com.neilturner.fauxfade.feature.frameextractor

import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.Image
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import com.neilturner.fauxfade.TAG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/**
 * Takes a still by decoding the file directly: [MediaExtractor] for the samples, [MediaCodec] for
 * the pixels.
 *
 * This is the third way into a frame, and the point of it is what the other two cannot do. The
 * retriever (`MediaMetadataRetriever`) hands back null for every 4K source on this device, and the
 * GL tap and PixelCopy paths only ever give a frame that the player is currently showing. An
 * extractor plus a decoder reaches into a clip that is not on screen at all, so a handoff can be
 * covered with a frame out of the clip that has not started yet.
 *
 * **The head, not the tail.** The frame wanted is the *next* clip's first, which is the cheapest
 * frame in a file: the first sample is a keyframe, so nothing has to be decoded and thrown away to
 * reach it, and the pass stops at the first buffer that carries a picture. That is a very different
 * price from the last frame, which can only be recognised by decoding to the end of the stream -
 * about 6s at 1080p, and the reason this feature used to have to start ten seconds ahead.
 *
 * **Sharp.** This returns the frame as decoded; the softening the overlay needs is a Compose blur
 * applied where it is drawn (`Modifier.blur`), which costs a render effect rather than a pass over
 * six million pixels on the decode thread.
 *
 * **Colour.** The output image is YUV 4:2:0 and is converted as BT.709 limited range, which is what
 * the catalogue is encoded with. Unlike the GL path this does not tone-map, so a 10-bit HDR source
 * is expected to look wrong rather than subtly wrong, the same way the retriever does.
 */
internal class FrameExtractor {
	/**
	 * The first frame of [url], or null if the file could not be read or nothing decoded in time.
	 *
	 * Returns a bitmap at most [MAX_STILL_WIDTH] wide: a still only ever has to cover the screen.
	 */
	suspend fun firstFrame(url: String): Bitmap? =
		withContext(Dispatchers.IO) {
			val started = TimeSource.Monotonic.markNow()
			val frame =
				runCatching { decode(url) }
					.onFailure { Log.w(TAG, "extractor: could not read $url", it) }
					.getOrNull()
			Log.i(
				TAG,
				"extractor: ${started.elapsedNow().inWholeMilliseconds}ms ok=${frame != null} " +
					"size=${frame?.let { "${it.width}x${it.height}" }} $url",
			)
			frame
		}

	/** Opens the file, decodes the head, and returns the first frame it reaches. */
	private fun decode(url: String): Bitmap? {
		val extractor = MediaExtractor()
		var codec: MediaCodec? = null
		try {
			extractor.setDataSource(url)
			val track =
				(0 until extractor.trackCount).firstOrNull { index ->
					extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
				} ?: return null
			extractor.selectTrack(track)
			val format = extractor.getTrackFormat(track)
			val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
			val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
			Log.i(
				TAG,
				"extractor: track=$mime ${format.getInteger(MediaFormat.KEY_WIDTH)}x${format.getInteger(MediaFormat.KEY_HEIGHT)} " +
					"rotation=$rotation",
			)

			// The first sample is the keyframe the decoder has to start from anyway, so the head
			// is read from the beginning of the track with nothing discarded.
			extractor.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

			val decoder = MediaCodec.createDecoderByType(mime)
			codec = decoder
			decoder.configure(format, null, null, 0)
			decoder.start()

			val decodedAt = SystemClock.elapsedRealtime()
			val frame = decodeHead(decoder, extractor) ?: return null
			Log.i(TAG, "extractor: head in ${SystemClock.elapsedRealtime() - decodedAt}ms")

			val oriented = if (rotation != 0) rotate(frame, rotation) else frame
			return fitToDisplay(oriented)
		} finally {
			runCatching { codec?.stop() }
			runCatching { codec?.release() }
			extractor.release()
		}
	}

	/**
	 * Pumps samples from [extractor] through [decoder] until the first picture comes out, and
	 * converts that one.
	 *
	 * Each turn queues everything the codec will take and takes everything it has ready, rather
	 * than one sample and one output per turn: a turn-per-sample loop spends most of a pass asleep
	 * in the dequeue timeout.
	 */
	private fun decodeHead(
		decoder: MediaCodec,
		extractor: MediaExtractor,
	): Bitmap? {
		val info = MediaCodec.BufferInfo()
		val deadline = SystemClock.elapsedRealtime() + DECODE_BUDGET_MS
		var inputDone = false
		var idle = 0
		while (SystemClock.elapsedRealtime() < deadline) {
			if (!inputDone) {
				while (true) {
					val inIndex = decoder.dequeueInputBuffer(0L)
					if (inIndex < 0) break
					val buffer = decoder.getInputBuffer(inIndex) ?: break
					val size = extractor.readSampleData(buffer, 0)
					if (size < 0) {
						decoder.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
						inputDone = true
						break
					}
					decoder.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
					extractor.advance()
				}
			}

			// Only the first dequeue of a turn blocks; the rest poll, so a burst of ready frames
			// costs no waiting.
			var waitUs = DEQUEUE_TIMEOUT_US
			while (true) {
				val outIndex = decoder.dequeueOutputBuffer(info, waitUs)
				waitUs = 0L
				if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
					// The stream ended without ever producing a picture.
					if (inputDone && ++idle > IDLE_LIMIT) return null
					break
				}
				if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
					idle = 0
					val out = decoder.outputFormat
					Log.i(TAG, "extractor: output format ${runCatching { out.getInteger(MediaFormat.KEY_COLOR_FORMAT) }.getOrNull()}")
					continue
				}
				if (outIndex < 0) continue
				idle = 0
				val endOfStream = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
				if (info.size > 0) {
					val image = decoder.getOutputImage(outIndex)
					val converted =
						if (image == null) {
							Log.w(TAG, "extractor: no image on the first buffer")
							null
						} else {
							runCatching { image.toBitmap() }
								.onFailure { Log.w(TAG, "extractor: conversion failed", it) }
								.getOrNull()
						}
					decoder.releaseOutputBuffer(outIndex, false)
					Log.i(TAG, "extractor: first frame ptsMs=${info.presentationTimeUs / 1000}")
					return converted
				}
				// A buffer with no picture on it; nothing to convert.
				decoder.releaseOutputBuffer(outIndex, false)
				if (endOfStream) return null
			}
		}
		return null
	}

	/**
	 * YUV 4:2:0 to RGB, BT.709 limited range.
	 *
	 * Written out rather than handed to `YuvImage`, which wants an interleaved NV21 layout that a
	 * decoder's planes do not have: the chroma planes here come with their own row and pixel
	 * strides, and assuming contiguity is how a conversion ends up sheared.
	 *
	 * Each plane is copied out of its buffer first. Reading through `ByteBuffer.get` per component
	 * means three such calls per pixel - six million for a 1080p frame - and measured about two
	 * seconds on this device.
	 */
	private fun Image.toBitmap(): Bitmap {
		val width = width
		val height = height
		val yPlane = planes[0]
		val uPlane = planes[1]
		val vPlane = planes[2]
		val y = yPlane.buffer.bytes()
		val u = uPlane.buffer.bytes()
		val v = vPlane.buffer.bytes()
		val yRowStride = yPlane.rowStride
		val yPixelStride = yPlane.pixelStride
		val uRowStride = uPlane.rowStride
		val uPixelStride = uPlane.pixelStride
		val vRowStride = vPlane.rowStride
		val vPixelStride = vPlane.pixelStride
		val pixels = IntArray(width * height)
		var index = 0
		for (row in 0 until height) {
			val yBase = row * yRowStride
			val chromaRow = row / 2
			val uBase = chromaRow * uRowStride
			val vBase = chromaRow * vRowStride
			for (column in 0 until width) {
				val luma = (y[yBase + column * yPixelStride].toInt() and 0xFF) - 16
				val uValue = (u[uBase + (column / 2) * uPixelStride].toInt() and 0xFF) - 128
				val vValue = (v[vBase + (column / 2) * vPixelStride].toInt() and 0xFF) - 128
				val scaled = luma.coerceAtLeast(0) * 1.164f
				val r = (scaled + 1.793f * vValue).roundToInt().coerceIn(0, 255)
				val g = (scaled - 0.213f * uValue - 0.533f * vValue).roundToInt().coerceIn(0, 255)
				val b = (scaled + 2.112f * uValue).roundToInt().coerceIn(0, 255)
				pixels[index++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
			}
		}
		return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
	}

	/** The whole buffer as an array, leaving the buffer's own position alone. */
	private fun ByteBuffer.bytes(): ByteArray {
		val copy = duplicate()
		val out = ByteArray(copy.remaining())
		copy.get(out)
		return out
	}

	/** Rotates if the track carries a rotation hint, recycling the source when it does. */
	private fun rotate(
		source: Bitmap,
		degrees: Int,
	): Bitmap {
		val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
		val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
		if (rotated !== source) source.recycle()
		return rotated
	}

	/**
	 * Shrinks a frame to at most [MAX_STILL_WIDTH] wide, which is the display's own limit.
	 *
	 * The pixel copy gets this for free because it copies the surface; this path reads the file, so
	 * a 4K clip hands back four times the pixels that are about to be drawn at 1920 and thrown
	 * away. Recycled rather than left to the collector, because this runs every segment on a loop
	 * that can run for hours.
	 */
	private fun fitToDisplay(frame: Bitmap): Bitmap {
		if (frame.width <= MAX_STILL_WIDTH) return frame
		val height = (frame.height * (MAX_STILL_WIDTH.toFloat() / frame.width)).roundToInt().coerceAtLeast(1)
		val scaled = Bitmap.createScaledBitmap(frame, MAX_STILL_WIDTH, height, true)
		frame.recycle()
		return scaled
	}
}

/**
 * Longest the head decode may take. One frame out of the front of a file is fast, so this only has
 * to cover opening the file and the decoder's own start-up; what it must not do is hold the loop.
 */
private const val DECODE_BUDGET_MS = 9_000L

/** How long a dequeue may block. Short, because both queues are pumped in the same loop. */
private const val DEQUEUE_TIMEOUT_US = 10_000L

/** Consecutive empty dequeues after end of stream before the decode is given up on. */
private const val IDLE_LIMIT = 50

/**
 * Widest still worth keeping, in pixels - the same 1920 the other two capture paths use. **The
 * three copies have to stay equal**: a still only ever has to cover the screen, and paths that
 * disagree about how wide that is would produce stills of different sizes depending only on which
 * one was picked.
 */
private const val MAX_STILL_WIDTH = 1920
