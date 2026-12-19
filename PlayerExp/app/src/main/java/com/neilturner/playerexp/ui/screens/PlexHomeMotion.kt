package com.neilturner.playerexp.ui.screens

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * The row transition the Plex Android TV home screen runs when the D-pad moves down a row.
 *
 * Pressing down does four things at once, and they are not one page scroll:
 *
 *  - the row that is coming up travels one pitch so its heading lands exactly where the departing
 *    row's heading sat;
 *  - the departing row travels further and faster than that, and fades, rather than sitting over the
 *    hero or along the bottom edge for the length of the transition;
 *  - the hero's text crossfades to the newly focused item;
 *  - a beat after the row has settled, a large translucent title fades in on the hero.
 *
 * The numbers come from a screen recording of the Plex app on a 1920x1080 Chromecast (density 320,
 * so 2 px per dp): the row pitch measured 472 px, the travel 304 ms, the gap between the two
 * headings widened from 472 px to 698 px while the departing row was still on screen, and the
 * watermark fade took 919 ms after a 747 ms pause.
 *
 * Those measured values are the base timings below. [durationScale] shortens all of them together,
 * so the whole transition keeps its proportions when it is tuned; by default they are kept as
 * measured.
 */
const val DEFAULT_DURATION_SCALE = 1.0f

@Immutable
data class PlexHomeMotionSpec(
    /** Where the heading of the row holding focus sits, measured from the top of the screen. */
    val rowAnchor: Dp = ROW_ANCHOR,
    /** The distance between one row's heading and the next, and so how far a row travels. */
    val rowPitch: Dp = ROW_PITCH,
    /** How much further than one pitch the departing row goes before it has faded out. */
    val departingExtraTravel: Dp = DEPARTING_EXTRA_TRAVEL,
    /**
     * How much of the measured timing the transition keeps. 1.0 is the measured Plex timing and
     * the default; lower values make the up/down move faster.
     */
    val durationScale: Float = DEFAULT_DURATION_SCALE
) {
    init {
        require(durationScale.isFinite() && durationScale > 0f) {
            "The duration scale must be finite and greater than zero."
        }
    }

    /** The measured 304ms row travel, shortened by [durationScale]. */
    val rowTravelMillis: Int = scaled(ROW_TRAVEL_MILLIS)

    /** Shorter than [rowTravelMillis]: the departing row is gone about half way through. */
    val departingMillis: Int = scaled(DEPARTING_MILLIS)

    val heroCrossfadeMillis: Int = scaled(HERO_CROSSFADE_MILLIS)

    val watermarkDelayMillis: Long = (WATERMARK_DELAY_MILLIS * durationScale).roundToLong()

    val watermarkFadeMillis: Int = scaled(WATERMARK_FADE_MILLIS)

    private fun scaled(baseMillis: Int): Int = (baseMillis * durationScale).roundToInt()
}

/**
 * Where a shelf's heading sits, in dp below the top of the screen, part-way through a row change.
 *
 * [fromSlot] and [toSlot] are the shelf's row numbers either side of the change, counted from the
 * row that holds focus: 0 is the focused row, 1 the one under it, -1 the one above it. [travel] and
 * [depart] are the two animations' progress, each already eased, so this stays a pure function that
 * a test can drive without a clock.
 */
fun PlexHomeMotionSpec.shelfOffsetDp(
    fromSlot: Int,
    toSlot: Int,
    travel: Float,
    depart: Float
): Float {
    val slot = fromSlot + (toSlot - fromSlot) * travel
    // How far past one pitch the row losing focus goes, and which way: up past the hero on a press
    // of down, down past the bottom edge on a press of up. It has to clear the screen either way.
    val past = if (isDeparting(fromSlot, toSlot)) {
        departingExtraTravel.value * depart * (toSlot - fromSlot)
    } else {
        0f
    }
    return rowAnchor.value + slot * rowPitch.value + past
}

/**
 * How opaque a shelf is part-way through a row change.
 *
 * Only the row holding focus is on screen. A heading with no cards under it, left sitting at the
 * bottom edge while the row above holds focus, reads as a stray title rather than a row that is
 * waiting its turn. So a shelf is drawn only if it holds focus before or after the change: it fades
 * in as it arrives and out as it leaves, and the rows either side of it are never drawn at all.
 *
 * [fromSlot] equals [toSlot] only while nothing is moving, which is how rest is told apart from a
 * change that happens to pass a row through focus.
 */
fun PlexHomeMotionSpec.shelfAlpha(
    fromSlot: Int,
    toSlot: Int,
    travel: Float,
    depart: Float
): Float = when {
    fromSlot == toSlot -> if (fromSlot == 0) 1f else 0f
    isDeparting(fromSlot, toSlot) -> 1f - depart
    toSlot == 0 -> travel
    else -> 0f
}

/** The row that holds focus now and will not after the change, which leaves the screen and fades. */
private fun isDeparting(fromSlot: Int, toSlot: Int) = fromSlot == 0 && toSlot != 0

/**
 * The curve the rows travel on: a slow start, a steep middle and a short tail.
 *
 * Fitted to the recorded trajectory rather than picked from the standard set — the twelve frames
 * that carry the row's heading were matched against every control point on a 0.05 grid, and this
 * pair is the best fit at 0.027 rms error. Material's standard easing is more than eight times
 * worse on the same frames, because it is far more front-loaded than Plex's is.
 */
val PLEX_HOME_ROW_EASING: Easing = CubicBezierEasing(0.70f, 0.00f, 0.25f, 0.65f)

private val ROW_ANCHOR = 258.dp
private val ROW_PITCH = 236.dp
private const val ROW_TRAVEL_MILLIS = 304
private val DEPARTING_EXTRA_TRAVEL = 113.dp
private const val DEPARTING_MILLIS = 160
private const val HERO_CROSSFADE_MILLIS = 304
private const val WATERMARK_DELAY_MILLIS = 747L
private const val WATERMARK_FADE_MILLIS = 919
