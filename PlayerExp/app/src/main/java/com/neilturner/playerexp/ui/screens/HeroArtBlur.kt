package com.neilturner.playerexp.ui.screens

import android.graphics.Bitmap
import coil3.size.Size
import coil3.transform.Transformation
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Blurs the hero's poster while Coil is decoding it, so the screen never draws a sharp copy of a
 * picture that is far smaller than the screen it fills.
 *
 * The blur is baked into the bitmap rather than applied while drawing: a draw-time blur runs again
 * on every frame of the fade, and a full-screen one costs more than the rest of the frame put
 * together. Coil keeps the result, so it is paid once per poster.
 *
 * The radius is a fraction of the picture's shorter side, so the backdrop looks the same whatever
 * size Plex serves the poster at.
 */
object HeroArtBlur : Transformation() {

    override val cacheKey: String = "hero-art-blur-$HERO_ART_BLUR_FRACTION"

    override suspend fun transform(bitmap: Bitmap, size: Size): Bitmap {
        val radius = (min(bitmap.width, bitmap.height) * HERO_ART_BLUR_FRACTION).roundToInt()
        if (radius < 1) return bitmap
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val scratch = IntArray(pixels.size)
        repeat(BOX_BLUR_PASSES) {
            boxBlur(pixels, scratch, bitmap.width, bitmap.height, radius, horizontal = true)
            boxBlur(scratch, pixels, bitmap.width, bitmap.height, radius, horizontal = false)
        }
        return Bitmap.createBitmap(pixels, bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
    }
}

/**
 * One box-blur pass along one axis, reading [src] and writing [dst].
 *
 * Three passes, alternating axes, are as close to a Gaussian as a backdrop needs: each pass keeps a
 * running sum over the window rather than adding the window up again, so the cost is the picture's
 * size and not its size times the radius.
 */
private fun boxBlur(
    src: IntArray,
    dst: IntArray,
    width: Int,
    height: Int,
    radius: Int,
    horizontal: Boolean
) {
    val outer = if (horizontal) height else width
    val inner = if (horizontal) width else height
    val step = if (horizontal) 1 else width
    val window = radius * 2 + 1
    for (line in 0 until outer) {
        val base = if (horizontal) line * width else line
        var a = 0
        var r = 0
        var g = 0
        var b = 0
        for (i in -radius..radius) {
            val c = src[base + i.coerceIn(0, inner - 1) * step]
            a += c ushr 24 and 0xff
            r += c ushr 16 and 0xff
            g += c ushr 8 and 0xff
            b += c and 0xff
        }
        for (i in 0 until inner) {
            dst[base + i * step] =
                (a / window shl 24) or (r / window shl 16) or (g / window shl 8) or (b / window)
            val leaving = src[base + (i - radius).coerceIn(0, inner - 1) * step]
            val arriving = src[base + (i + radius + 1).coerceIn(0, inner - 1) * step]
            a += (arriving ushr 24 and 0xff) - (leaving ushr 24 and 0xff)
            r += (arriving ushr 16 and 0xff) - (leaving ushr 16 and 0xff)
            g += (arriving ushr 8 and 0xff) - (leaving ushr 8 and 0xff)
            b += (arriving and 0xff) - (leaving and 0xff)
        }
    }
}

/** How far the blur reaches, as a fraction of the poster's shorter side. */
private const val HERO_ART_BLUR_FRACTION = 0.05f
private const val BOX_BLUR_PASSES = 3
