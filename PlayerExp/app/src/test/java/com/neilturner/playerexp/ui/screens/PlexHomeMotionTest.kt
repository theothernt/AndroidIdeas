package com.neilturner.playerexp.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The row transition's geometry, which is a pure function of the two animations' progress.
 *
 * The slots are counted from the row that holds focus, so a press of the D-pad down moves every row
 * up by one: the focused row goes from 0 to -1, the one under it from 1 to 0, and so on.
 */
class PlexHomeMotionTest {

    private val spec = PlexHomeMotionSpec()

    @Test
    fun `a row under the focused one travels exactly one pitch`() {
        val settled = spec.shelfOffsetDp(fromSlot = 1, toSlot = 0, travel = 1f, depart = 1f)
        assertEquals(spec.rowAnchor.value, settled, TOLERANCE)

        val before = spec.shelfOffsetDp(fromSlot = 1, toSlot = 0, travel = 0f, depart = 0f)
        assertEquals(spec.rowAnchor.value + spec.rowPitch.value, before, TOLERANCE)
    }

    @Test
    fun `the row coming up lands where the departing row's heading was`() {
        val departingBefore = spec.shelfOffsetDp(fromSlot = 0, toSlot = -1, travel = 0f, depart = 0f)
        val arrivingAfter = spec.shelfOffsetDp(fromSlot = 1, toSlot = 0, travel = 1f, depart = 1f)
        assertEquals(departingBefore, arrivingAfter, TOLERANCE)
    }

    @Test
    fun `the departing row goes further than one pitch`() {
        val settled = spec.shelfOffsetDp(fromSlot = 0, toSlot = -1, travel = 1f, depart = 1f)
        val onePitchUp = spec.rowAnchor.value - spec.rowPitch.value
        assertEquals(onePitchUp - spec.departingExtraTravel.value, settled, TOLERANCE)
    }

    @Test
    fun `the departing row leaves downwards when the D-pad goes up`() {
        val settled = spec.shelfOffsetDp(fromSlot = 0, toSlot = 1, travel = 1f, depart = 1f)
        val onePitchDown = spec.rowAnchor.value + spec.rowPitch.value
        assertEquals(onePitchDown + spec.departingExtraTravel.value, settled, TOLERANCE)
    }

    @Test
    fun `rows keep their spacing while they travel`() {
        val lower = spec.shelfOffsetDp(fromSlot = 2, toSlot = 1, travel = 0.4f, depart = 0.4f)
        val upper = spec.shelfOffsetDp(fromSlot = 1, toSlot = 0, travel = 0.4f, depart = 0.4f)
        assertEquals(spec.rowPitch.value, lower - upper, TOLERANCE)
    }

    @Test
    fun `only the departing row fades`() {
        assertEquals(0f, spec.shelfAlpha(0, -1, travel = 1f, depart = 1f), TOLERANCE)
        assertEquals(0.5f, spec.shelfAlpha(0, -1, travel = 1f, depart = 0.5f), TOLERANCE)
        assertEquals(0.5f, spec.shelfAlpha(0, 1, travel = 1f, depart = 0.5f), TOLERANCE)
    }

    @Test
    fun `only the focused row is on screen at rest`() {
        assertEquals(1f, spec.shelfAlpha(0, 0, travel = 1f, depart = 1f), TOLERANCE)
        assertEquals(0f, spec.shelfAlpha(1, 1, travel = 1f, depart = 1f), TOLERANCE)
        assertEquals(0f, spec.shelfAlpha(-1, -1, travel = 1f, depart = 1f), TOLERANCE)
    }

    @Test
    fun `a row that never holds focus is not drawn`() {
        assertEquals(0f, spec.shelfAlpha(-1, -2, travel = 1f, depart = 1f), TOLERANCE)
        assertEquals(0f, spec.shelfAlpha(2, 1, travel = 0.5f, depart = 0.5f), TOLERANCE)
        assertEquals(0f, spec.shelfAlpha(1, 2, travel = 0.5f, depart = 0.5f), TOLERANCE)
    }

    @Test
    fun `a row arriving from above fades in as it comes down`() {
        assertEquals(0f, spec.shelfAlpha(-1, 0, travel = 0f, depart = 0f), TOLERANCE)
        assertEquals(1f, spec.shelfAlpha(-1, 0, travel = 1f, depart = 1f), TOLERANCE)
        assertTrue(spec.shelfAlpha(-1, 0, travel = 0.5f, depart = 0.5f) in 0f..1f)
    }

    @Test
    fun `a row arriving from below fades in as it rises`() {
        assertEquals(0f, spec.shelfAlpha(1, 0, travel = 0f, depart = 0f), TOLERANCE)
        assertEquals(1f, spec.shelfAlpha(1, 0, travel = 1f, depart = 1f), TOLERANCE)
        assertTrue(spec.shelfAlpha(1, 0, travel = 0.5f, depart = 0.5f) in 0f..1f)
    }

    @Test
    fun `the default duration scale runs the transition 30 percent faster`() {
        val scaled = PlexHomeMotionSpec()
        assertEquals(213, scaled.rowTravelMillis)
        assertEquals(112, scaled.departingMillis)
        assertEquals(213, scaled.heroCrossfadeMillis)
        assertEquals(523L, scaled.watermarkDelayMillis)
        assertEquals(643, scaled.watermarkFadeMillis)
    }

    @Test
    fun `a duration scale of one keeps the measured timing`() {
        val measured = PlexHomeMotionSpec(durationScale = 1f)
        assertEquals(304, measured.rowTravelMillis)
        assertEquals(160, measured.departingMillis)
        assertEquals(304, measured.heroCrossfadeMillis)
        assertEquals(747L, measured.watermarkDelayMillis)
        assertEquals(919, measured.watermarkFadeMillis)
    }

    @Test
    fun `the duration scale keeps every part in proportion`() {
        val scaled = PlexHomeMotionSpec(durationScale = 0.5f)
        assertEquals(152, scaled.rowTravelMillis)
        assertEquals(80, scaled.departingMillis)
        assertEquals(152, scaled.heroCrossfadeMillis)
        assertEquals(374L, scaled.watermarkDelayMillis)
        assertEquals(460, scaled.watermarkFadeMillis)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a zero duration scale is rejected`() {
        PlexHomeMotionSpec(durationScale = 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `an infinite duration scale is rejected`() {
        PlexHomeMotionSpec(durationScale = Float.POSITIVE_INFINITY)
    }

    private companion object {
        const val TOLERANCE = 0.001f
    }
}
