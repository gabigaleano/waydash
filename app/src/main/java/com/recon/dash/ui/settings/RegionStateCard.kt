package com.recon.dash.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.recon.dash.R
import com.recon.dash.data.DownloadState
import com.recon.dash.data.RegionAsset
import com.recon.dash.data.RegionManifest
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.DarkSurfaceElevated
import com.recon.dash.ui.theme.Error
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim
import com.recon.dash.ui.theme.Radius
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Success
import com.recon.dash.ui.theme.TextSize

/** How the region's offline data stands, in one card. Nothing when none of it is on the phone. */
@Composable
internal fun RegionStateCard(
    manifest: RegionManifest,
    status: Map<RegionAsset, AssetStatus>,
    download: DownloadState,
    installedMb: Int,
    allowMobileData: Boolean,
    onDownload: () -> Unit,
) {
    val region = manifest.name
    val parts = status.filterKeys { manifest.asset(it) != null }
    val missing = parts.filterValues { !it.installed }.keys
    val outdated = parts.filterValues { it.installed && it.updateAvailable }.keys
    val onDevice = stringResource(R.string.settings_maps_on_device, fmtSize(installedMb))
    when {
        download is DownloadState.Downloading -> StateCard(
            Icons.Rounded.Download, GoldAccent, stringResource(R.string.settings_maps_downloading, region),
            listOfNotNull(download.kind?.let { stringResource(partName(it)) }), progress = download.progress,
        )
        download is DownloadState.Waiting -> StateCard(
            Icons.Rounded.Schedule, GoldAccent, stringResource(R.string.settings_maps_waiting),
            listOf(stringResource(if (allowMobileData) R.string.map_update_waiting_any else R.string.map_update_waiting)),
        )
        download is DownloadState.Failed -> StateCard(
            Icons.Rounded.ErrorOutline, Error, stringResource(R.string.settings_maps_failed), listOf(download.message),
            onDownload = onDownload.takeIf { missing.size < parts.size },
        )
        missing.size == parts.size -> Unit
        missing.isNotEmpty() -> StateCard(
            Icons.Rounded.Map, GoldAccent,
            stringResource(
                when (missing.singleOrNull()) {
                    RegionAsset.MAP -> R.string.settings_maps_missing_map
                    RegionAsset.ROUTING -> R.string.settings_maps_missing_routing
                    RegionAsset.SEARCH -> R.string.settings_maps_missing_search
                    null -> R.string.settings_maps_missing_some
                },
            ),
            listOf(stringResource(R.string.settings_maps_missing_detail), onDevice), onDownload = onDownload,
        )
        outdated.isNotEmpty() -> StateCard(
            Icons.Rounded.Map, GoldAccent, stringResource(R.string.settings_maps_outdated, region),
            listOf(stringResource(R.string.settings_maps_outdated_detail), onDevice),
            onDownload = onDownload, button = R.string.settings_maps_update,
        )
        else -> StateCard(
            Icons.Rounded.Map, Success, stringResource(R.string.settings_maps_ready, region),
            listOf(stringResource(R.string.settings_maps_ready_detail), onDevice), done = true,
        )
    }
}

private fun partName(kind: RegionAsset) = when (kind) {
    RegionAsset.MAP -> R.string.settings_maps_part_map
    RegionAsset.ROUTING -> R.string.settings_maps_part_routing
    RegionAsset.SEARCH -> R.string.settings_maps_part_search
}

@Composable
internal fun StateCard(
    icon: ImageVector,
    color: Color,
    title: String,
    details: List<String> = emptyList(),
    progress: Float? = null,
    done: Boolean = false,
    button: Int = R.string.settings_maps_download,
    onDownload: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.sm)).background(DarkSurface)) {
        Row(
            modifier = Modifier.padding(horizontal = Space.l, vertical = Space.ml),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(Radius.m)).background(DarkSurfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, color = OnSurface, fontSize = TextSize.bodyLarge, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                details.forEach { Text(it, color = OnSurfaceDim, fontSize = TextSize.small, lineHeight = 18.sp) }
            }
            if (progress != null) {
                Text("${(progress * 100).toInt()}%", color = GoldAccent, fontSize = TextSize.title, fontWeight = FontWeight.SemiBold)
            }
            if (done) Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Success, modifier = Modifier.size(22.dp))
            if (onDownload != null) {
                TextButton(onClick = onDownload) { Text(stringResource(button), color = GoldAccent, fontSize = TextSize.body, fontWeight = FontWeight.SemiBold) }
            }
        }
        if (progress != null) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(4.dp),
                color = GoldAccent, trackColor = DarkSurfaceElevated,
                strokeCap = StrokeCap.Butt, gapSize = 0.dp, drawStopIndicator = {},
            )
        }
    }
}
