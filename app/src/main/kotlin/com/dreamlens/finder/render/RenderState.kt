package com.dreamlens.finder.render

/** Tout ce que le rendu doit savoir, recalculé par l'interface à chaque changement. */
data class RenderState(
    val photo: Boolean = false,
    /** Portion de l'image caméra couverte par la vue, horizontalement et verticalement. */
    val cropX: Float = 1f,
    val cropY: Float = 1f,
    /** Format de la vue (largeur / hauteur). */
    val aspect: Float = 1.5f,
    val focusDisparity: Float = 0f,
    /** Diamètre du flou, en fraction du grand côté, par dioptrie d'écart. */
    val blurCoefficient: Float = 0f,
    val vignette: Float = 0f,
    val catEye: Float = 0f,
    val monochrome: Boolean = false,
    val rangefinderK: Float = 0f,
    val patchHalfWidth: Float = 0.08f,
    val patchHalfHeight: Float = 0.08f,
)
