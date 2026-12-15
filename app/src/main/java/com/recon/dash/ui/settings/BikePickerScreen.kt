package com.recon.dash.ui.settings

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.data.BikeArtStore
import com.recon.dash.data.BikeLook
import com.recon.dash.data.WallpaperRepository
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class BikePickerViewModel @Inject constructor(
    private val store: BikeArtStore,
    private val wallpapers: WallpaperRepository,
) : ViewModel() {
    val models = store.models
    val look = store.chosen

    fun choose(look: BikeLook) {
        val shownOnDash = wallpapers.getSelected()?.startsWith(BikeLook.WALLPAPER_PREFIX) == true
        store.choose(look)
        // The dash was showing the old bike: show the new one instead.
        if (shownOnDash) wallpapers.setSelected(look.wallpaper)
    }

    suspend fun thumbnail(look: BikeLook): Bitmap? =
        withContext(Dispatchers.IO) { store.loadAsset(look.imageAsset, sampleSize = 4) }
}

/** Choose the model and colour shown on the home screen and offered as dash wallpaper. */
@Composable
fun BikePickerScreen(onBack: () -> Unit, viewModel: BikePickerViewModel = hiltViewModel()) {
    val selected by viewModel.look.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Back",
                color = GoldAccent,
                fontSize = 14.sp,
                modifier = Modifier
                    .clickable(onClick = onBack)
                    .padding(end = 16.dp, top = 8.dp, bottom = 8.dp),
            )
            Text("My bike", color = OnSurface, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Shown on the home screen and dash. Its tank turns the dash's fuel gauge into litres.",
            color = OnSurface.copy(alpha = 0.4f),
            fontSize = 13.sp,
        )

        for (model in viewModel.models) {
            Spacer(Modifier.height(24.dp))
            Text(model.name, color = OnSurface, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "%.1f L tank · %.0f km/l rated".format(model.tankLitres, model.ratedKmPerLitre),
                color = OnSurfaceDim,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(10.dp))
            for (pair in model.colors.chunked(2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (color in pair) {
                        val look = BikeLook(model, color)
                        ColorTile(
                            look = look,
                            isSelected = look == selected,
                            load = viewModel::thumbnail,
                            onClick = { viewModel.choose(look); onBack() },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ColorTile(
    look: BikeLook,
    isSelected: Boolean,
    load: suspend (BikeLook) -> Bitmap?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val thumb by produceState<Bitmap?>(null, look) { value = load(look) }
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .then(if (isSelected) Modifier.border(2.dp, GoldAccent, shape) else Modifier)
            .background(DarkSurface)
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1230f / 785f)) {
            thumb?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = look.color.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = DarkBackground,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .clip(RoundedCornerShape(50))
                        .background(GoldAccent)
                        .padding(3.dp)
                        .size(12.dp),
                )
            }
        }
        Text(
            look.color.name,
            color = if (isSelected) GoldAccent else OnSurfaceDim,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
