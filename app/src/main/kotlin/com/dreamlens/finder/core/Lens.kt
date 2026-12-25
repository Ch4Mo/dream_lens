package com.dreamlens.finder.core

/** Un objectif du sac. Distances en mètres, focale en millimètres. */
data class Lens(
    val name: String,
    val focalMm: Double,
    val apertures: List<Double>,
    /** Distance minimale de mise au point. À vérifier sur la bague de l'objectif. */
    val minFocusM: Double,
    /** Perte de lumière dans les coins à pleine ouverture (estimation visuelle, non mesurée). */
    val vignetteWideOpen: Double,
) {
    val maxAperture: Double get() = apertures.first()
}

val LENSES = listOf(
    Lens("25 mm", 25.0, listOf(3.5, 4.0, 5.6, 8.0, 11.0, 16.0, 22.0), 1.0, 0.35),
    Lens("50 mm", 50.0, listOf(0.95, 1.4, 2.0, 2.8, 4.0, 5.6, 8.0, 11.0, 16.0), 1.0, 0.55),
    Lens("135 mm", 135.0, listOf(3.5, 4.0, 5.6, 8.0, 11.0, 16.0, 22.0), 1.5, 0.15),
)
