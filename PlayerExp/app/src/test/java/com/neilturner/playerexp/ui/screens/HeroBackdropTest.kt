package com.neilturner.playerexp.ui.screens

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeroBackdropTest {

    @Test
    fun departingArtworkFadesOutOverTheFirstHalf() {
        assertEquals(1f, heroArtAlpha(HeroArtRole.Departing, 0f), 0f)
        assertEquals(0.5f, heroArtAlpha(HeroArtRole.Departing, 0.25f), 0f)
        assertEquals(0f, heroArtAlpha(HeroArtRole.Departing, 0.5f), 0f)
        assertEquals(0f, heroArtAlpha(HeroArtRole.Departing, 0.75f), 0f)
        assertEquals(0f, heroArtAlpha(HeroArtRole.Departing, 1f), 0f)
    }

    @Test
    fun arrivingArtworkFadesInOverTheSecondHalf() {
        assertEquals(0f, heroArtAlpha(HeroArtRole.Arriving, 0f), 0f)
        assertEquals(0f, heroArtAlpha(HeroArtRole.Arriving, 0.25f), 0f)
        assertEquals(0f, heroArtAlpha(HeroArtRole.Arriving, 0.5f), 0f)
        assertEquals(0.5f, heroArtAlpha(HeroArtRole.Arriving, 0.75f), 0f)
        assertEquals(1f, heroArtAlpha(HeroArtRole.Arriving, 1f), 0f)
    }

    @Test
    fun departingAndArrivingArtworkNeverBothShow() {
        var step = 0
        while (step <= 100) {
            val fade = step / 100f
            val departing = heroArtAlpha(HeroArtRole.Departing, fade)
            val arriving = heroArtAlpha(HeroArtRole.Arriving, fade)
            assertTrue("fade=$fade", departing == 0f || arriving == 0f)
            step++
        }
    }

    @Test
    fun sameArtworkStaysAtFullOpacity() {
        assertEquals(1f, heroArtAlpha(HeroArtRole.Same, 0f), 0f)
        assertEquals(1f, heroArtAlpha(HeroArtRole.Same, 0.5f), 0f)
        assertEquals(1f, heroArtAlpha(HeroArtRole.Same, 1f), 0f)
    }

    @Test
    fun loneArtworkFadesInAcrossTheWholeFade() {
        assertEquals(0f, heroArtAlpha(HeroArtRole.Entering, 0f), 0f)
        assertEquals(0.5f, heroArtAlpha(HeroArtRole.Entering, 0.5f), 0f)
        assertEquals(1f, heroArtAlpha(HeroArtRole.Entering, 1f), 0f)
    }

    @Test
    fun artAlphaStaysInsideTheFadeRange() {
        for (role in HeroArtRole.entries) {
            assertEquals(heroArtAlpha(role, 0f), heroArtAlpha(role, -0.5f), 0f)
            assertEquals(heroArtAlpha(role, 1f), heroArtAlpha(role, 2f), 0f)
            for (step in 0..100) {
                val alpha = heroArtAlpha(role, step / 100f)
                assertTrue("$role at $step: $alpha", alpha in 0f..1f)
            }
        }
    }

    @Test
    fun gradientWeightCoversZeroThrough256AndClamps() {
        assertEquals(0, heroGradientWeight(-1f))
        assertEquals(0, heroGradientWeight(0f))
        assertEquals(128, heroGradientWeight(0.5f))
        assertEquals(256, heroGradientWeight(1f))
        assertEquals(256, heroGradientWeight(2f))
    }

    @Test
    fun gradientBlendEndsAreTheInputsMadeOpaque() {
        val from = intArrayOf(0x00102030, 0x80FFFFFF.toInt(), 0xFF000000.toInt())
        val to = intArrayOf(0xFF405060.toInt(), 0xFF102030.toInt(), 0xFFFFFFFF.toInt())
        val out = IntArray(from.size)
        blendHeroGradient(from, to, 0, out)
        assertArrayEquals(intArrayOf(0xFF102030.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt()), out)
        blendHeroGradient(from, to, 256, out)
        assertArrayEquals(intArrayOf(0xFF405060.toInt(), 0xFF102030.toInt(), 0xFFFFFFFF.toInt()), out)
    }

    @Test
    fun gradientBlendMidpointMixesEachChannelAndStaysOpaque() {
        val from = intArrayOf(0xFF000000.toInt(), 0xFF4080FF.toInt())
        val to = intArrayOf(0xFFFFFFFF.toInt(), 0xFF800000.toInt())
        val out = IntArray(from.size)
        blendHeroGradient(from, to, 128, out)
        assertEquals(0xFF7F7F7F.toInt(), out[0])
        assertEquals(0xFF60407F.toInt(), out[1])
        assertEquals(0xFF, out[0] ushr 24)
        assertEquals(0xFF, out[1] ushr 24)
    }
}
