package com.neilturner.playerexp.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

/** The soft edge the sharp hero artwork fades into the UltraBlur backdrop through. */
class HeroArtFadeTest {

    @Test
    fun `horizontal mask is clear at the left edge and full from four fifths across`() {
        assertEquals(0f, heroArtFadeHorizontal(0f), TOLERANCE)
        assertEquals(0f, heroArtFadeHorizontal(0.06f), TOLERANCE)
        assertEquals(0.11f, heroArtFadeHorizontal(0.19f), TOLERANCE)
        assertEquals(1f, heroArtFadeHorizontal(0.82f), TOLERANCE)
        assertEquals(1f, heroArtFadeHorizontal(1f), TOLERANCE)
    }

    @Test
    fun `vertical mask is full at the top and clear at the bottom`() {
        assertEquals(1f, heroArtFadeVertical(0f), TOLERANCE)
        assertEquals(1f, heroArtFadeVertical(0.10f), TOLERANCE)
        assertEquals(0.68f, heroArtFadeVertical(0.42f), TOLERANCE)
        assertEquals(0.02f, heroArtFadeVertical(0.92f), TOLERANCE)
        assertEquals(0f, heroArtFadeVertical(1f), TOLERANCE)
    }

    @Test
    fun `mask blends linearly between stops and clamps outside them`() {
        assertEquals(0.525f, heroArtFadeVertical(0.5f), TOLERANCE)
        assertEquals(0.61f, heroArtFadeHorizontal(0.5f), TOLERANCE)
        assertEquals(0f, heroArtFadeHorizontal(-1f), TOLERANCE)
        assertEquals(0f, heroArtFadeVertical(2f), TOLERANCE)
    }

    @Test
    fun `baked alpha keeps full alpha opaque and scales partial alpha by the mask`() {
        assertEquals(255, heroArtFadeAlpha(255, 255, 255))
        assertEquals(0, heroArtFadeAlpha(255, 0, 255))
        assertEquals(0, heroArtFadeAlpha(255, 255, 0))
        assertEquals(128, heroArtFadeAlpha(128, 255, 255))
        assertEquals(100, heroArtFadeAlpha(200, 128, 255))
    }

    @Test
    fun `cover crop reads the whole image when it already matches the hero box`() {
        assertEquals(HeroArtCrop(0, 0, 1280, 720), heroArtCrop(1280, 720, 1280, 720))
    }

    @Test
    fun `cover crop centre-crops a portrait poster to the wide hero box`() {
        assertEquals(HeroArtCrop(0, 468, 1000, 563), heroArtCrop(1000, 1500, 1280, 720))
    }

    @Test
    fun `cover crop centre-crops a very wide image to the hero box`() {
        assertEquals(HeroArtCrop(111, 0, 1778, 1000), heroArtCrop(2000, 1000, 1280, 720))
    }

    @Test
    fun `cover crop keeps a small image whole and lets it scale up to the hero box`() {
        assertEquals(HeroArtCrop(0, 0, 640, 360), heroArtCrop(640, 360, 1280, 720))
    }

    @Test
    fun `cache key stays fixed so prefetch and hero share one memory cache entry`() {
        assertEquals("hero-art-fade-v1", HeroArtFade.cacheKey)
    }

    private companion object {
        const val TOLERANCE = 0.001f
    }
}
