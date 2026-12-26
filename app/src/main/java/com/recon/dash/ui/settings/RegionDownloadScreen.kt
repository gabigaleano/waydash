package com.recon.dash.ui.settings

import com.recon.dash.R
import androidx.compose.ui.res.stringResource
import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Radius
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.data.DownloadState
import com.recon.dash.data.RegionAsset
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.Success
import com.recon.dash.ui.theme.Error
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim

@Composable
fun RegionDownloadScreen(
    onBack: () -> Unit,
    viewModel: RegionDownloadViewModel = hiltViewModel(),
) {
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val installedSizeMb by viewModel.installedSizeMb.collectAsStateWithLifecycle()
    val manifest by viewModel.manifest.collectAsStateWithLifecycle()
    val manifestError by viewModel.manifestError.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val metered by viewModel.metered.collectAsStateWithLifecycle()

    val allowMobileData by viewModel.allowMobileData.collectAsStateWithLifecycle()

    val waiting = downloadState is DownloadState.Waiting
    val busy = waiting || downloadState is DownloadState.Downloading
    val region = manifest?.name ?: stringResource(R.string.settings_maps_region_default)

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
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(stringResource(R.string.settings_maps_title), color = OnSurface, fontSize = TextSize.headline, fontWeight = FontWeight.Bold)
            IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.settings_close), tint = OnSurfaceDim, modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.height(Space.xxs))
        Text(
            stringResource(R.string.settings_maps_intro, region),
            color = OnSurface.copy(alpha = 0.4f), fontSize = TextSize.caption,
        )
        Spacer(Modifier.height(Space.l))

        if (manifest == null) {
            StatusCard(
                if (manifestError) stringResource(R.string.settings_maps_load_error)
                else stringResource(R.string.settings_maps_loading),
                if (manifestError) Error else OnSurfaceDim,
            )
            if (manifestError) TextButton(onClick = { viewModel.loadManifest() }) { Text(stringResource(R.string.settings_maps_retry), color = GoldAccent) }
            return@Column
        }
        val m = manifest!!

        // Live download status
        when (val s = downloadState) {
            is DownloadState.Downloading -> {
                DownloadProgressCard(s)
                TextButton(onClick = { viewModel.cancel() }) { Text(stringResource(R.string.settings_maps_pause), color = OnSurface.copy(alpha = 0.6f)) }
                Spacer(Modifier.height(Space.s))
            }
            is DownloadState.Waiting -> {
                StatusCard(stringResource(if (allowMobileData) R.string.map_update_waiting_any else R.string.map_update_waiting), GoldAccent)
                TextButton(onClick = { viewModel.cancel() }) { Text(stringResource(R.string.settings_maps_cancel), color = OnSurface.copy(alpha = 0.6f)) }
                Spacer(Modifier.height(Space.s))
            }
            is DownloadState.Complete -> { StatusCard(stringResource(R.string.settings_maps_installed, s.regionName), Success); Spacer(Modifier.height(Space.l)) }
            is DownloadState.Failed -> { StatusCard(s.message, Error); Spacer(Modifier.height(Space.l)) }
            else -> {}
        }

        val allInstalled = status.values.all { it.installed }
        val anyUpdate = status.values.any { it.updateAvailable }
        if (!allInstalled || anyUpdate) {
            val neededMb = status.filterValues { !it.installed || it.updateAvailable }.keys.sumOf { m.asset(it)?.sizeMb ?: 0 }
            Button(
                onClick = { viewModel.downloadMissing() },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = GoldAccent, contentColor = Color.Black),
            ) {
                Text(
                    if (anyUpdate && allInstalled) stringResource(R.string.settings_maps_update_region, region) else stringResource(R.string.settings_maps_download_all, region, fmtSize(neededMb)),
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                (if (metered && !allowMobileData && !waiting) stringResource(R.string.map_update_will_wait) + " " else "") +
                    stringResource(R.string.settings_maps_uses, fmtSize(m.totalInstalledMb)),
                color = if (metered && !allowMobileData && !waiting) GoldAccent else OnSurface.copy(alpha = 0.4f), fontSize = TextSize.caption,
            )
            Spacer(Modifier.height(Space.xl))
        }

        com.recon.dash.ui.update.MobileDataSwitch(
            allowMobileData, viewModel::setAllowMobileData,
            Modifier.clip(RoundedCornerShape(Radius.sm)).background(DarkSurface).padding(horizontal = Space.l, vertical = Space.sm),
            detail = stringResource(R.string.map_update_mobile_data_detail),
        )
        Spacer(Modifier.height(Space.l))

        // Total installed
        if (installedSizeMb > 0) {
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.sm))
                    .background(DarkSurface).padding(Space.l),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                // Weighted: with a large font the version beside it would get what is left.
                Text(stringResource(R.string.settings_maps_on_device, fmtSize(installedSizeMb)), color = Success, fontSize = TextSize.body, fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f).padding(end = Space.s))
                Text(stringResource(R.string.settings_maps_data_version, m.version), color = OnSurface.copy(alpha = 0.4f), fontSize = TextSize.caption)
            }
            Spacer(Modifier.height(Space.l))
        }

        SectionLabel(stringResource(R.string.settings_maps_section_map))
        AssetCard(
            title = stringResource(R.string.settings_maps_map_title, region),
            subtitle = stringResource(R.string.settings_maps_map_subtitle, fmtSize(m.map.sizeMb)),
            installed = status[RegionAsset.MAP]?.installed == true,
            updateAvailable = status[RegionAsset.MAP]?.updateAvailable == true,
            busy = busy,
            deleteTitle = stringResource(R.string.settings_maps_delete_map_title, region),
            deleteBody = stringResource(R.string.settings_maps_delete_map_body),
            onDownload = { viewModel.download(RegionAsset.MAP) },
            onDelete = { viewModel.delete(RegionAsset.MAP) },
        )
        Spacer(Modifier.height(Space.xl))

        SectionLabel(stringResource(R.string.settings_maps_section_routing))
        AssetCard(
            title = stringResource(R.string.settings_maps_routing_title, region),
            subtitle = stringResource(R.string.settings_maps_routing_subtitle, fmtSize(m.routing.sizeMb), region),
            installed = status[RegionAsset.ROUTING]?.installed == true,
            updateAvailable = status[RegionAsset.ROUTING]?.updateAvailable == true,
            busy = busy,
            deleteTitle = stringResource(R.string.settings_maps_delete_routing_title, region),
            deleteBody = stringResource(R.string.settings_maps_delete_routing_body),
            onDownload = { viewModel.download(RegionAsset.ROUTING) },
            onDelete = { viewModel.delete(RegionAsset.ROUTING) },
        )
        m.search?.let { s ->
            Spacer(Modifier.height(Space.xl))
            SectionLabel(stringResource(R.string.settings_maps_section_search))
            AssetCard(
                title = stringResource(R.string.settings_maps_search_title, region),
                subtitle = stringResource(R.string.settings_maps_search_subtitle, fmtSize(s.sizeMb), fmtSize(s.installedMb)),
                installed = status[RegionAsset.SEARCH]?.installed == true,
                updateAvailable = status[RegionAsset.SEARCH]?.updateAvailable == true,
                busy = busy,
                deleteTitle = stringResource(R.string.settings_maps_delete_search_title),
                deleteBody = stringResource(R.string.settings_maps_delete_search_body),
                onDownload = { viewModel.download(RegionAsset.SEARCH) },
                onDelete = { viewModel.delete(RegionAsset.SEARCH) },
            )
        }
        Spacer(Modifier.height(Space.l))
        Text(m.attribution, color = OnSurface.copy(alpha = 0.3f), fontSize = TextSize.micro)
        Spacer(Modifier.height(Space.xxl))
    }
}

@Composable private fun SectionLabel(text: String) {
    Text(text, color = OnSurface.copy(alpha = 0.5f), fontSize = TextSize.small, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(Space.s))
}

@Composable
internal fun fmtSize(mb: Int): String =
    if (mb >= 1024) stringResource(R.string.settings_maps_size_gb, mb / 1024f) else stringResource(R.string.settings_maps_size_mb, mb)

/** A single downloadable asset (map or routing) with download / update / delete affordances. */
@Composable
private fun AssetCard(
    title: String,
    subtitle: String,
    installed: Boolean,
    updateAvailable: Boolean,
    busy: Boolean,
    deleteTitle: String,
    deleteBody: String,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    var confirm by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.sm)).background(DarkSurface)
            .padding(horizontal = Space.l, vertical = Space.ml),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = OnSurface, fontSize = TextSize.body)
            // On its own line: beside a long title it was squeezed to one letter per line.
            if (updateAvailable) Text(stringResource(R.string.settings_maps_update_available), color = GoldAccent, fontSize = TextSize.caption)
            Text(subtitle, color = OnSurface.copy(alpha = 0.4f), fontSize = TextSize.caption)
        }
        when {
            busy -> Text("…", color = OnSurface.copy(alpha = 0.4f), fontSize = TextSize.small)
            updateAvailable -> TextButton(onClick = onDownload) { Text(stringResource(R.string.settings_maps_update), color = GoldAccent, fontSize = TextSize.small) }
            installed -> Text(stringResource(R.string.settings_maps_delete), color = Error, fontSize = TextSize.small, modifier = Modifier.clickable { confirm = true })
            else -> TextButton(onClick = onDownload) { Text(stringResource(R.string.settings_maps_download), color = GoldAccent, fontSize = TextSize.small) }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(deleteTitle) },
        text = { Text(deleteBody) },
        confirmButton = { TextButton(onClick = { onDelete(); confirm = false }) { Text(stringResource(R.string.settings_maps_delete), color = Error) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.settings_maps_cancel)) } },
    )
}

@Composable
private fun DownloadProgressCard(state: DownloadState.Downloading) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.sm)).background(DarkSurface).padding(Space.l),
    ) {
        Text(stringResource(R.string.settings_maps_downloading, state.regionName), color = OnSurface, fontSize = TextSize.body)
        Spacer(Modifier.height(Space.s))
        LinearProgressIndicator(
            progress = { state.progress },
            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(Radius.hairline)),
            color = GoldAccent, trackColor = DarkBackground,
        )
        Spacer(Modifier.height(Space.xxs))
        Text("${(state.progress * 100).toInt()}%", color = OnSurface.copy(alpha = 0.5f), fontSize = TextSize.caption)
    }
}

@Composable
private fun StatusCard(message: String, color: Color) {
    Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.sm)).background(color.copy(alpha = 0.1f)).padding(Space.m)) {
        Text(message, color = color, fontSize = TextSize.small)
    }
}
