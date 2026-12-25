package com.dreamlens.finder.core

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * Correction de la distance annoncée par l'autofocus du téléphone, à partir de mesures faites au
 * mètre ruban. Chaque point est (disparité annoncée, disparité réelle).
 */
data class FocusCorrection(val points: List<Pair<Double, Double>> = emptyList()) {
    fun apply(reported: Double): Double {
        if (points.isEmpty()) return max(0.0, reported)
        val meanX = points.sumOf { it.first } / points.size
        val meanY = points.sumOf { it.second } / points.size
        val varX = points.sumOf { (it.first - meanX) * (it.first - meanX) }
        var slope = if (varX > 0.01) {
            points.sumOf { (it.first - meanX) * (it.second - meanY) } / varX
        } else {
            1.0
        }
        // Une pente aberrante trahit une saisie erronée : on retombe sur un simple décalage.
        if (slope !in 0.5..2.0) slope = 1.0
        return max(0.0, meanY + slope * (reported - meanX))
    }

    /** Ajoute une mesure ; une nouvelle mesure à une distance proche remplace l'ancienne. */
    fun with(reported: Double, actual: Double): FocusCorrection =
        FocusCorrection((points.filter { kotlin.math.abs(it.second - actual) > 0.1 } + (reported to actual)).takeLast(5))

    fun serialize(): String = points.joinToString(";") { "${it.first},${it.second}" }

    companion object {
        fun parse(text: String): FocusCorrection = FocusCorrection(
            text.split(";").mapNotNull { entry ->
                val parts = entry.split(",")
                val x = parts.getOrNull(0)?.toDoubleOrNull()
                val y = parts.getOrNull(1)?.toDoubleOrNull()
                if (x != null && y != null) x to y else null
            },
        )
    }
}

/**
 * Le réseau de neurones donne une disparité relative. On la met à l'échelle avec un point dont la
 * distance est connue (celui de l'autofocus), en lissant dans le temps.
 */
class DepthScale(private val smoothing: Double = 0.3) {
    var scale: Double? = null
        private set

    fun update(relativeAtAnchor: Double, anchorDisparity: Double) {
        if (relativeAtAnchor <= 1e-3) return
        // Au-delà de 20 m, la mesure ne vaut plus rien : on évite une échelle nulle.
        val measured = max(anchorDisparity, MIN_DISPARITY) / relativeAtAnchor
        val previous = scale
        scale = if (previous == null) measured else exp(ln(previous) + smoothing * (ln(measured) - ln(previous)))
    }

    fun reset() {
        scale = null
    }

    private companion object {
        const val MIN_DISPARITY = 0.05
    }
}

/** Filtre maximum séparable : étale les objets proches, dont le flou déborde sur leur entourage. */
fun dilateMax(source: FloatArray, size: Int, radius: Int): FloatArray {
    val horizontal = FloatArray(source.size)
    for (y in 0 until size) for (x in 0 until size) {
        var best = 0f
        for (i in max(0, x - radius)..minOf(size - 1, x + radius)) best = max(best, source[y * size + i])
        horizontal[y * size + x] = best
    }
    val result = FloatArray(source.size)
    for (y in 0 until size) for (x in 0 until size) {
        var best = 0f
        for (i in max(0, y - radius)..minOf(size - 1, y + radius)) best = max(best, horizontal[i * size + x])
        result[y * size + x] = best
    }
    return result
}
