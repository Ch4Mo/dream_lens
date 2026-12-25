package com.dreamlens.finder.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Optique du 24×36. Les « disparités » sont des inverses de distance (1/m, ou dioptries) :
 * 0 = infini.
 */
object Optics {
    const val FRAME_LONG_MM = 36.0
    const val FRAME_SHORT_MM = 24.0

    /** Cercle de confusion usuel pour le 24×36. */
    const val COC_MM = 0.030

    /** Base du télémètre du Canon 7, en mètres. */
    const val RANGEFINDER_BASE_M = 0.059

    /**
     * Demi-champ (tangente) enregistré sur le film. Le tirage de l'objectif augmente quand on fait
     * la mise au point de près, ce qui resserre légèrement le cadre.
     */
    fun filmHalfTan(sideMm: Double, focalMm: Double, focusDisparity: Double): Double {
        val imageDistanceMm = focalMm / (1.0 - focalMm / 1000.0 * focusDisparity)
        return sideMm / 2.0 / imageDistanceMm
    }

    fun hyperfocalM(focalMm: Double, aperture: Double): Double =
        (focalMm * focalMm / (aperture * COC_MM) + focalMm) / 1000.0

    data class DepthOfField(val nearM: Double, val farM: Double)

    /** [focusDisparity] = 0 pour l'infini ; farM peut être infini. */
    fun depthOfField(focalMm: Double, aperture: Double, focusDisparity: Double): DepthOfField {
        val h = hyperfocalM(focalMm, aperture)
        val f = focalMm / 1000.0
        if (focusDisparity <= 0.0) return DepthOfField(h, Double.POSITIVE_INFINITY)
        val s = 1.0 / focusDisparity
        val near = s * (h - f) / (h + s - 2 * f)
        val far = if (s < h) s * (h - f) / (h - s) else Double.POSITIVE_INFINITY
        return DepthOfField(near, far)
    }

    /**
     * Diamètre de la tache de flou sur le film = coefficient × |disparité sujet − disparité de mise
     * au point|, exprimé en fraction du grand côté (36 mm).
     */
    fun blurCoefficient(focalMm: Double, aperture: Double, focusDisparity: Double): Double {
        val f = focalMm / 1000.0
        // s / (s − f), écrit avec la disparité pour rester valable à l'infini.
        val magnification = 1.0 / (1.0 - f * focusDisparity)
        return f * f / aperture * magnification / (FRAME_LONG_MM / 1000.0)
    }

    fun blurFraction(focalMm: Double, aperture: Double, focusDisparity: Double, disparity: Double): Double =
        blurCoefficient(focalMm, aperture, focusDisparity) * abs(disparity - focusDisparity)

    /** Vignetage : fort à pleine ouverture, disparaît en fermant d'environ trois diaphragmes. */
    fun vignette(lens: Lens, aperture: Double): Double {
        val stops = 2.0 * kotlin.math.ln(aperture / lens.maxAperture) / kotlin.math.ln(2.0)
        return lens.vignetteWideOpen * max(0.0, 1.0 - stops / 3.0).pow(1.5)
    }
}

/** Champ (demi-tangentes) d'une image du téléphone au zoom 1, grand côté / petit côté. */
data class PhoneFov(val tanLong: Double, val tanShort: Double) {
    /** Recadrage centré du capteur au format d'image demandé (grand côté / petit côté). */
    fun cropTo(aspect: Double): PhoneFov =
        if (aspect > tanLong / tanShort) PhoneFov(tanLong, tanLong / aspect)
        else PhoneFov(tanShort * aspect, tanShort)
}

/**
 * Zoom à demander au téléphone et portion de son image à afficher pour obtenir un champ donné.
 * Une portion supérieure à 1 signifie que le téléphone ne voit pas assez large.
 */
data class Framing(val zoom: Double, val cropLong: Double, val cropShort: Double) {
    val isTruncated: Boolean get() = cropLong > 1.005 || cropShort > 1.005

    companion object {
        fun compute(
            phone: PhoneFov,
            viewTanLong: Double,
            viewTanShort: Double,
            minZoom: Double,
            maxZoom: Double,
        ): Framing {
            val ideal = min(phone.tanLong / viewTanLong, phone.tanShort / viewTanShort)
            val zoom = ideal.coerceIn(minZoom, maxZoom)
            return Framing(zoom, viewTanLong * zoom / phone.tanLong, viewTanShort * zoom / phone.tanShort)
        }
    }
}
