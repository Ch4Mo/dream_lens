package com.dreamlens.finder.ui

import android.content.Context
import com.dreamlens.finder.core.FocusCorrection
import com.dreamlens.finder.core.LENSES

/** État conservé entre deux lancements (et lors d'une rotation de l'écran). */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("finder", Context.MODE_PRIVATE)

    var lensIndex: Int
        get() = prefs.getInt("lens", 1).coerceIn(LENSES.indices)
        set(value) = prefs.edit().putInt("lens", value).apply()

    var photo: Boolean
        get() = prefs.getBoolean("photo", false)
        set(value) = prefs.edit().putBoolean("photo", value).apply()

    var monochrome: Boolean
        get() = prefs.getBoolean("monochrome", false)
        set(value) = prefs.edit().putBoolean("monochrome", value).apply()

    /** Mise au point de la bague, en dioptries. */
    var focus: Double
        get() = prefs.getFloat("focus", 0.5f).toDouble()
        set(value) = prefs.edit().putFloat("focus", value.toFloat()).apply()

    fun aperture(lens: Int): Int = prefs.getInt("aperture$lens", 0).coerceIn(LENSES[lens].apertures.indices)

    fun setAperture(lens: Int, index: Int) = prefs.edit().putInt("aperture$lens", index).apply()

    var correction: FocusCorrection
        get() = FocusCorrection.parse(prefs.getString("correction", "") ?: "")
        set(value) = prefs.edit().putString("correction", value.serialize()).apply()
}
