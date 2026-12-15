package com.recon.dash.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import javax.inject.Inject
import javax.inject.Singleton

data class BikeColor(val id: String, val name: String)
data class BikeModel(val id: String, val name: String, val colors: List<BikeColor>)

/** A model in one of its colours, with the art made for it by tools/bike-art/render.py. */
data class BikeLook(val model: BikeModel, val color: BikeColor) {
    val imageAsset get() = "bikes/${model.id}_${color.id}.webp"
    /** Headlight glow, the same for every colour of a model. */
    val lightAsset get() = "bikes/${model.id}_light.webp"
    /** File name in assets/wallpapers, listed by [WallpaperRepository]. */
    val wallpaper get() = "$WALLPAPER_PREFIX${model.id}_${color.id}.jpg"

    companion object { const val WALLPAPER_PREFIX = "bike_" }
}

/** The bike shown on the home screen and offered as dash wallpaper. Defaults to the first in the catalogue. */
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
                (0 until colors.length()).map { j ->
                    colors.getJSONObject(j).let { BikeColor(it.getString("id"), it.getString("name")) }
                },
            )
        }
    }.getOrDefault(emptyList())

    private val _look = MutableStateFlow(find(prefs.getString(KEY_MODEL, null), prefs.getString(KEY_COLOR, null)))
    val look = _look.asStateFlow()

    fun choose(look: BikeLook) {
        prefs.edit().putString(KEY_MODEL, look.model.id).putString(KEY_COLOR, look.color.id).apply()
        _look.value = look
    }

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
    }
}
