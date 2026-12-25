package com.dreamlens.finder.ui

import java.util.Locale

fun formatDistance(meters: Double): String = when {
    meters.isInfinite() || meters > 100 -> "∞"
    meters < 10 -> String.format(Locale.FRANCE, "%.2f m", meters)
    else -> String.format(Locale.FRANCE, "%.0f m", meters)
}

fun formatDisparity(disparity: Double): String =
    if (disparity < 0.01) "∞" else formatDistance(1.0 / disparity)

fun formatAperture(aperture: Double): String =
    "f/" + String.format(Locale.FRANCE, "%.2f", aperture).trimEnd('0').trimEnd(',')
