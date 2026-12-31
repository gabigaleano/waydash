package com.recon.dash.ui.settings

import com.recon.dash.R
import androidx.compose.ui.res.stringResource
import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Radius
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
) : ViewModel() {
    val models = store.models
    val look = store.chosen
    val showOnHome = store.showOnHome

    fun choose(look: BikeLook) = store.choose(look)
    fun toggleOnHome() = store.setShowOnHome(!store.showOnHome.value)

    suspend fun thumbnail(look: BikeLook): Bitmap? =
        withContext(Dispatchers.IO) { store.loadAsset(look.imageAsset, sampleSize = 4) }
}

/** The rider's bike, model and colour, and whether the home screen shows it. */
@Composable
fun BikePickerScreen(onBack: () -> Unit, viewModel: BikePickerViewModel = hiltViewModel()) {
    val selected by viewModel.look.collectAsStateWithLifecycle()
    val onHome by viewModel.showOnHome.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = Space.xl)
            .verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(Space.l))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.settings_back),
                color = GoldAccent,
                fontSize = TextSize.body,
                modifier = Modifier
                    .clickable(onClick = onBack)
                    .padding(end = Space.l, top = Space.s, bottom = Space.s),
            )
            Text(stringResource(R.string.settings_my_bike), color = OnSurface, fontSize = TextSize.title, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(Space.s))
        Text(
            text = stringResource(R.string.settings_bike_picker_hint),
            color = OnSurface.copy(alpha = 0.4f),
            fontSize = TextSize.small,
        )
        Spacer(Modifier.height(Space.l))
        val missing = onHome && selected == null
        SettingsCard {
            SettingsToggleRow(
                title = stringResource(R.string.settings_bike_on_home),
                subtitle = stringResource(if (missing) R.string.settings_bike_on_home_missing else R.string.settings_bike_on_home_subtitle),
                checked = onHome,
                onToggle = viewModel::toggleOnHome,
                subtitleColor = if (missing) GoldAccent else OnSurface.copy(alpha = 0.45f),
            )
        }

        for (model in viewModel.models) {
            Spacer(Modifier.height(Space.xxl))
            Text(model.name, color = OnSurface, fontSize = TextSize.button, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.settings_bike_specs, model.tankLitres, model.ratedKmPerLitre),
                color = OnSurfaceDim,
                fontSize = TextSize.small,
            )
            Spacer(Modifier.height(Space.sm))
            for (pair in model.colors.chunked(2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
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
                Spacer(Modifier.height(Space.sm))
            }
        }
        Spacer(Modifier.height(Space.xxl))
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
    val shape = RoundedCornerShape(Radius.m)
    Column(
        modifier = modifier
            .clip(shape)
            .then(if (isSelected) Modifier.border(2.dp, GoldAccent, shape) else Modifier)
            .background(DarkSurface)
            .clickable(onClick = onClick)
            .padding(Space.sm),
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
                        .padding(Space.xxs)
                        .size(12.dp),
                )
            }
        }
        Text(
            look.color.name,
            color = if (isSelected) GoldAccent else OnSurfaceDim,
            fontSize = TextSize.caption,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
