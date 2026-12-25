package com.dreamlens.finder.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan

class OpticsTest {
    private fun degrees(halfTan: Double) = Math.toDegrees(2 * atan(halfTan))

    @Test
    fun `champs horizontaux des trois objectifs a l'infini`() {
        assertEquals(71.5, degrees(Optics.filmHalfTan(36.0, 25.0, 0.0)), 0.1)
        assertEquals(39.6, degrees(Optics.filmHalfTan(36.0, 50.0, 0.0)), 0.1)
        assertEquals(15.2, degrees(Optics.filmHalfTan(36.0, 135.0, 0.0)), 0.1)
    }

    @Test
    fun `le cadre se resserre a courte distance`() {
        val near = Optics.filmHalfTan(36.0, 50.0, 1.0)
        val infinity = Optics.filmHalfTan(36.0, 50.0, 0.0)
        assertEquals(0.95, near / infinity, 1e-9)
    }

    @Test
    fun `profondeur de champ du dream lens a 2 m`() {
        val dof = Optics.depthOfField(50.0, 0.95, 0.5)
        assertEquals(1.955, dof.nearM, 0.005)
        assertEquals(2.047, dof.farM, 0.005)
    }

    @Test
    fun `hyperfocale et infini`() {
        val h = Optics.hyperfocalM(25.0, 8.0)
        assertEquals(2.63, h, 0.01)
        val atH = Optics.depthOfField(25.0, 8.0, 1.0 / h)
        assertEquals(h / 2, atH.nearM, 0.02)
        assertTrue(atH.farM.isInfinite() || atH.farM > 1000)
        assertTrue(Optics.depthOfField(25.0, 8.0, 0.0).farM.isInfinite())
    }

    @Test
    fun `flou de l'infini a f 0,95 mise au point a 1 m`() {
        // f² / (N (s − f)) = 2500 / (0,95 × 950) = 2,77 mm sur 36 mm.
        assertEquals(2.770 / 36.0, Optics.blurFraction(50.0, 0.95, 1.0, 0.0), 1e-4)
    }

    @Test
    fun `les limites de profondeur de champ donnent le cercle de confusion`() {
        val focus = 1.0 / 3.0
        val dof = Optics.depthOfField(135.0, 3.5, focus)
        for (limit in listOf(dof.nearM, dof.farM)) {
            val blurMm = Optics.blurFraction(135.0, 3.5, focus, 1.0 / limit) * 36.0
            assertEquals(Optics.COC_MM, blurMm, 0.0005)
        }
    }

    @Test
    fun `vignetage maximal a pleine ouverture et nul une fois ferme`() {
        val dream = LENSES[1]
        assertEquals(0.55, Optics.vignette(dream, 0.95), 1e-9)
        assertEquals(0.0, Optics.vignette(dream, 4.0), 1e-9)
    }

    @Test
    fun `cadrage avec zoom`() {
        val phone = PhoneFov(0.72, 0.54)
        val framing = Framing.compute(phone, 0.36, 0.24, 0.6, 10.0)
        assertEquals(2.0, framing.zoom, 1e-9)
        assertEquals(1.0, framing.cropLong, 1e-9)
        assertEquals(0.24 * 2 / 0.54, framing.cropShort, 1e-9)
        assertFalse(framing.isTruncated)
    }

    @Test
    fun `champ trop large pour le telephone`() {
        assertTrue(Framing.compute(PhoneFov(0.6, 0.45), 0.72, 0.48, 1.0, 8.0).isTruncated)
    }

    @Test
    fun `recadrage du capteur au format de l'image`() {
        val wide = PhoneFov(0.72, 0.54).cropTo(16.0 / 9.0)
        assertEquals(0.72, wide.tanLong, 1e-9)
        assertEquals(0.405, wide.tanShort, 1e-9)
    }

    @Test
    fun `correction d'autofocus`() {
        val one = FocusCorrection().with(reported = 0.6, actual = 0.5)
        assertEquals(0.9, one.apply(1.0), 1e-9)
        val two = one.with(reported = 1.1, actual = 1.0)
        assertEquals(0.75, two.apply(0.85), 1e-9)
        assertEquals(two, FocusCorrection.parse(two.serialize()))
        assertEquals(FocusCorrection(), FocusCorrection.parse(""))
    }

    @Test
    fun `echelle de profondeur ancree sur la distance connue`() {
        val scale = DepthScale()
        scale.update(400.0, 0.5)
        assertEquals(0.5, scale.scale!! * 400.0, 1e-9)
        scale.update(0.0, 0.5)
        assertEquals(0.00125, scale.scale!!, 1e-12)
    }

    @Test
    fun `dilatation des objets proches`() {
        val source = FloatArray(25).also { it[12] = 5f }
        val result = dilateMax(source, 5, 1)
        assertEquals(9, result.count { it == 5f })
    }
}
