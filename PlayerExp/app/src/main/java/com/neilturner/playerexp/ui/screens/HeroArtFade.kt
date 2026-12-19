package com.neilturner.playerexp.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import coil3.size.Size
import coil3.size.pxOrElse
import coil3.transform.Transformation
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Fades the sharp hero artwork into the backdrop while Coil is decoding it.
 *
 * The mask is the one measured from the Plex app's backdrop: a horizontal ramp (clear at the left
 * edge, full from about four fifths across) times a vertical ramp (full at the top, clear at the
 * bottom). It is baked into the bitmap's alpha here, once per image, rather than drawn with DstIn
 * on every frame: a draw-time mask needs an offscreen layer and two blend passes over the artwork
 * each time the screen redraws, which made the row scroll and the hero transition choppy on the
 * TV. The result is the same soft edge, drawn as one plain bitmap.
 */
object HeroArtFade : Transformation() {

    override val cacheKey: String = HERO_ART_FADE_CACHE_KEY

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val width = size.width.pxOrElse { input.width }
        val height = size.height.pxOrElse { input.height }
        val pixels = readCoverPixels(input, width, height)
        val horizontal = IntArray(width) { x ->
            (heroArtFadeHorizontal((x + 0.5f) / width) * 255f).roundToInt().coerceIn(0, 255)
        }
        val vertical = IntArray(height) { y ->
            (heroArtFadeVertical((y + 0.5f) / height) * 255f).roundToInt().coerceIn(0, 255)
        }
        var index = 0
        for (y in 0 until height) {
            val v = vertical[y]
            for (x in 0 until width) {
                val colour = pixels[index]
                val alpha = heroArtFadeAlpha(colour ushr 24, horizontal[x], v)
                pixels[index] = (alpha shl 24) or (colour and 0x00FFFFFF)
                index++
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }
}

internal const val HERO_ART_FADE_CACHE_KEY = "hero-art-fade-v1"

/**
 * Bakes one pixel's fade: the image's own alpha scaled by the horizontal and vertical mask steps
 * (each 0..255). The 32512 rounds the integer division by 255 squared.
 */
internal fun heroArtFadeAlpha(alpha: Int, horizontal: Int, vertical: Int): Int =
    ((alpha * horizontal * vertical) + 32512) / 65025

/** The part of an image a centre-cropped cover fit reads, and the size it is drawn at. */
internal data class HeroArtCrop(val left: Int, val top: Int, val width: Int, val height: Int)

/** The source rectangle a centre-cropped cover fit reads for a [width] x [height] output. */
internal fun heroArtCrop(inputWidth: Int, inputHeight: Int, width: Int, height: Int): HeroArtCrop {
    if (inputWidth == width && inputHeight == height) return HeroArtCrop(0, 0, width, height)
    val scale = max(width.toFloat() / inputWidth, height.toFloat() / inputHeight)
    val srcWidth = (width / scale).roundToInt().coerceIn(1, inputWidth)
    val srcHeight = (height / scale).roundToInt().coerceIn(1, inputHeight)
    return HeroArtCrop(
        left = (inputWidth - srcWidth) / 2,
        top = (inputHeight - srcHeight) / 2,
        width = srcWidth,
        height = srcHeight
    )
}

/**
 * The input's pixels scaled and centre-cropped to fill [width] x [height], which is what
 * ContentScale.Crop does with the artwork in its slot.
 */
private fun readCoverPixels(input: Bitmap, width: Int, height: Int): IntArray {
    val pixels = IntArray(width * height)
    if (input.width == width && input.height == height) {
        input.getPixels(pixels, 0, width, 0, 0, width, height)
        return pixels
    }
    val crop = heroArtCrop(input.width, input.height, width, height)
    val covered = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(covered)
    canvas.drawBitmap(
        input,
        Rect(crop.left, crop.top, crop.left + crop.width, crop.top + crop.height),
        Rect(0, 0, width, height),
        Paint(Paint.FILTER_BITMAP_FLAG)
    )
    covered.getPixels(pixels, 0, width, 0, 0, width, height)
    covered.recycle()
    return pixels
}

/** Horizontal side of the fade mask, over the artwork's own width from 0 to 1. */
internal fun heroArtFadeHorizontal(u: Float): Float = fadeStops(HERO_ART_FADE_HORIZONTAL, u)

/** Vertical side of the fade mask, over the artwork's own height from 0 to 1. */
internal fun heroArtFadeVertical(v: Float): Float = fadeStops(HERO_ART_FADE_VERTICAL, v)

private fun fadeStops(stops: FloatArray, position: Float): Float {
    val p = position.coerceIn(0f, 1f)
    var i = 0
    while (i + 3 < stops.size && p > stops[i + 2]) i += 2
    val x0 = stops[i]
    val y0 = stops[i + 1]
    val x1 = stops[i + 2]
    val y1 = stops[i + 3]
    if (x1 <= x0) return y1
    val t = ((p - x0) / (x1 - x0)).coerceIn(0f, 1f)
    return y0 + (y1 - y0) * t
}

/** Pairs of (position, alpha): clear at the left edge, full from about four fifths across. */
private val HERO_ART_FADE_HORIZONTAL = floatArrayOf(
    0f, 0f,
    0.06f, 0f,
    0.19f, 0.11f,
    0.31f, 0.26f,
    0.44f, 0.49f,
    0.56f, 0.73f,
    0.69f, 0.92f,
    0.82f, 1f,
    1f, 1f
)

/** Pairs of (position, alpha): full at the top, clear at the bottom. */
private val HERO_ART_FADE_VERTICAL = floatArrayOf(
    0f, 1f,
    0.10f, 1f,
    0.25f, 0.97f,
    0.42f, 0.68f,
    0.58f, 0.37f,
    0.75f, 0.12f,
    0.92f, 0.02f,
    1f, 0f
)
