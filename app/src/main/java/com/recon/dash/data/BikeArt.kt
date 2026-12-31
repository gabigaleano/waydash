package com.recon.dash.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.recon.dash.fuel.FuelLevel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import javax.inject.Inject
import javax.inject.Singleton

data class BikeColor(val id: String, val name: String)
/** A Royal Enfield with the Tripper TFT dash. Tank and rated use are Royal Enfield's figures. */
data class BikeModel(
    val id: String,
    val name: String,
    val tankLitres: Double,
    /** The claimed figure, which real riding rarely matches: only until there is a measured one. */
    val ratedLitresPer100Km: Double,
    val colors: List<BikeColor>,
) {
    val ratedKmPerLitre: Double get() = 100.0 / ratedLitresPer100Km
}

/** A model in one of its colours, with the art made for it by tools/bike-art/render.py. */
data class BikeLook(val model: BikeModel, val color: BikeColor) {
    val imageAsset get() = "bikes/${model.id}_${color.id}.webp"
    /** Headlight glow, the same for every colour of a model. */
    val lightAsset get() = "bikes/${model.id}_light.webp"
}

/**
 * The rider's bike: its tank turns the dash's fuel percentages into litres, and the home screen
 * shows it if the rider asks for it. [look] falls back to the first bike; [chosen] stays null until
 * the rider picks one, so fuel is never measured against a guessed tank.
 */
@Singleton
class BikeArtStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("bike_art", Context.MODE_PRIVATE)

    val models: List<BikeModel> = runCatching {
        val arr = JSONArray(context.assets.open("bikes/bikes.json").bufferedReader().use { it.readText() })
        (0 until arr.length()).map { i ->
            val m = arr.getJSONObject(i)
            val colors = m.getJSONArray("colors")
            BikeModel(
                m.getString("id"),
                m.getString("name"),
                m.getDouble("tankLitres"),
                m.getDouble("ratedLitresPer100Km"),
                (0 until colors.length()).map { j ->
                    colors.getJSONObject(j).let { BikeColor(it.getString("id"), it.getString("name")) }
                },
            )
        }
    }.getOrDefault(emptyList())

    private val _look = MutableStateFlow(find(prefs.getString(KEY_MODEL, null), prefs.getString(KEY_COLOR, null)))
    val look = _look.asStateFlow()

    private val _chosen = MutableStateFlow(_look.value.takeIf { prefs.contains(KEY_MODEL) })
    val chosen = _chosen.asStateFlow()

    private val _showOnHome = MutableStateFlow(prefs.getBoolean(KEY_ON_HOME, false))
    /** Off until the rider turns it on. */
    val showOnHome = _showOnHome.asStateFlow()

    private val _onHome = MutableStateFlow(_chosen.value.takeIf { _showOnHome.value })
    /** The bike for the home screen; null when it goes without one. Never a bike the rider didn't pick. */
    val onHome = _onHome.asStateFlow()

    private val _kmPerPercent = MutableStateFlow(readKmPerPercent(_chosen.value))
    /** Km of range per percent of the chosen bike's tank, for its fuel gauge; null until adjusted. See [FuelLevel]. */
    val kmPerPercent = _kmPerPercent.asStateFlow()

    fun setKmPerPercent(value: Double) {
        val model = _chosen.value?.model ?: return
        prefs.edit().putFloat(KEY_KM_PER_PERCENT + model.id, value.toFloat()).apply()
        _kmPerPercent.value = value
    }

    private fun readKmPerPercent(look: BikeLook?): Double? {
        val id = look?.model?.id ?: return null
        return prefs.getFloat(KEY_KM_PER_PERCENT + id, 0f).takeIf { it > 0f }?.toDouble() ?: FuelLevel.defaultFor(id)
    }

    fun setShowOnHome(show: Boolean) {
        prefs.edit().putBoolean(KEY_ON_HOME, show).apply()
        _showOnHome.value = show
        _onHome.value = _chosen.value.takeIf { show }
    }

    fun choose(look: BikeLook) {
        prefs.edit().putString(KEY_MODEL, look.model.id).putString(KEY_COLOR, look.color.id).apply()
        _look.value = look
        _chosen.value = look
        _onHome.value = look.takeIf { _showOnHome.value }
        _kmPerPercent.value = readKmPerPercent(look)
    }

    /**
     * Decodes an asset at the height it is shown, [heightDp] tall on this screen, instead of full
     * size (the 1230x785 art was ~3.9 MB per picture for a 158 dp slot). Call off the main thread.
     */
    fun loadAssetFor(path: String, heightDp: Int): Bitmap? = runCatching {
        val target = (heightDp * context.resources.displayMetrics.density).toInt()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.assets.open(path).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outHeight <= 0 || bounds.outHeight <= target) return@runCatching loadAsset(path)
        context.assets.open(path).use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                inScaled = true
                inDensity = bounds.outHeight
                inTargetDensity = target
            })
        }
    }.getOrNull()

    /** Decodes an asset, shrunk by [sampleSize] (1 = full size). Call off the main thread. */
    fun loadAsset(path: String, sampleSize: Int = 1): Bitmap? = runCatching {
        context.assets.open(path).use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sampleSize })
        }
    }.getOrNull()

    private fun find(modelId: String?, colorId: String?): BikeLook? {
        val model = models.firstOrNull { it.id == modelId } ?: models.firstOrNull() ?: return null
        val color = model.colors.firstOrNull { it.id == colorId } ?: model.colors.firstOrNull() ?: return null
        return BikeLook(model, color)
    }

    private companion object {
        const val KEY_MODEL = "model"
        const val KEY_COLOR = "color"
        const val KEY_ON_HOME = "on_home"
        const val KEY_KM_PER_PERCENT = "km_per_percent_"
    }
}
