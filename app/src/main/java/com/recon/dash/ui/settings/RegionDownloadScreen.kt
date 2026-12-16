package com.recon.dash.ui.settings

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

    val busy = downloadState is DownloadState.Downloading
    val region = manifest?.name ?: "Region"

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
            Text("Offline Maps", color = OnSurface, fontSize = TextSize.headline, fontWeight = FontWeight.Bold)
            IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = OnSurfaceDim, modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.height(Space.xxs))
        Text(
            "Download $region once: the map, the routing and the address search. Everything then works " +
                "with no signal, airplane mode or the phone on the dash's WiFi.",
            color = OnSurface.copy(alpha = 0.4f), fontSize = TextSize.caption,
        )
        Spacer(Modifier.height(Space.l))

        if (manifest == null) {
            StatusCard(
                if (manifestError) "Couldn't load the list of offline regions. Check the connection and retry."
                else "Loading offline regions…",
                if (manifestError) Error else OnSurfaceDim,
            )
            if (manifestError) TextButton(onClick = { viewModel.loadManifest() }) { Text("Retry", color = GoldAccent) }
            return@Column
        }
        val m = manifest!!

        // Live download status
        when (val s = downloadState) {
            is DownloadState.Downloading -> {
                DownloadProgressCard(s)
                TextButton(onClick = { viewModel.cancel() }) { Text("Pause", color = OnSurface.copy(alpha = 0.6f)) }
                Spacer(Modifier.height(Space.s))
            }
            is DownloadState.Complete -> { StatusCard("${s.regionName} installed", Success); Spacer(Modifier.height(Space.l)) }
            is DownloadState.Failed -> { StatusCard(s.message, Error); Spacer(Modifier.height(Space.l)) }
            else -> {}
        }

        val allInstalled = status.values.all { it.installed }
        val anyUpdate = status.values.any { it.updateAvailable }
        if (!allInstalled || anyUpdate) {
            Button(
                onClick = { viewModel.downloadAll() },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = GoldAccent, contentColor = Color.Black),
            ) {
                Text(
                    if (anyUpdate && allInstalled) "Update $region" else "Download all $region · ${fmtSize(m.totalDownloadMb)}",
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                (if (metered) "You're on mobile data — WiFi recommended. " else "") +
                    "Uses ${fmtSize(m.totalInstalledMb)} on the phone. Interrupted downloads resume.",
                color = if (metered) GoldAccent else OnSurface.copy(alpha = 0.4f), fontSize = TextSize.caption,
            )
            Spacer(Modifier.height(Space.xl))
        }

        // Total installed
        if (installedSizeMb > 0) {
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.sm))
                    .background(DarkSurface).padding(Space.l),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(fmtSize(installedSizeMb) + " on device", color = Success, fontSize = TextSize.body, fontWeight = FontWeight.Medium)
                Text("data ${m.version}", color = OnSurface.copy(alpha = 0.4f), fontSize = TextSize.caption)
            }
            Spacer(Modifier.height(Space.l))
        }

        SectionLabel("Map (what you see)")
        AssetCard(
            title = "$region map",
            subtitle = "~${fmtSize(m.map.sizeMb)} · phone and dash map",
            installed = status[RegionAsset.MAP]?.installed == true,
            updateAvailable = status[RegionAsset.MAP]?.updateAvailable == true,
            busy = busy,
            deleteTitle = "Delete $region map?",
            deleteBody = "The map falls back to online tiles until you download it again.",
            onDownload = { viewModel.download(RegionAsset.MAP) },
            onDelete = { viewModel.delete(RegionAsset.MAP) },
        )
        Spacer(Modifier.height(Space.xl))

        SectionLabel("Routing (how routes are found)")
        AssetCard(
            title = "$region routing",
            subtitle = "~${fmtSize(m.routing.sizeMb)} · motorcycle routes anywhere in $region",
            installed = status[RegionAsset.ROUTING]?.installed == true,
            updateAvailable = status[RegionAsset.ROUTING]?.updateAvailable == true,
            busy = busy,
            deleteTitle = "Delete $region routing?",
            deleteBody = "Navigation falls back to online routing until you download it again.",
            onDownload = { viewModel.download(RegionAsset.ROUTING) },
            onDelete = { viewModel.delete(RegionAsset.ROUTING) },
        )
        m.search?.let { s ->
            Spacer(Modifier.height(Space.xl))
            SectionLabel("Search (find addresses offline)")
            AssetCard(
                title = "$region addresses & places",
                subtitle = "~${fmtSize(s.sizeMb)} download · ${fmtSize(s.installedMb)} on device · \"Street 1234, Town\"",
                installed = status[RegionAsset.SEARCH]?.installed == true,
                updateAvailable = status[RegionAsset.SEARCH]?.updateAvailable == true,
                busy = busy,
                deleteTitle = "Delete offline search?",
                deleteBody = "Search will only work with an internet connection.",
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

private fun fmtSize(mb: Int): String =
    if (mb >= 1024) "%.1f GB".format(mb / 1024f) else "$mb MB"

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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(title, color = OnSurface, fontSize = TextSize.body)
                if (updateAvailable) Text("Update available", color = GoldAccent, fontSize = TextSize.micro)
            }
            Text(subtitle, color = OnSurface.copy(alpha = 0.4f), fontSize = TextSize.caption)
        }
        when {
            busy -> Text("…", color = OnSurface.copy(alpha = 0.4f), fontSize = TextSize.small)
            updateAvailable -> TextButton(onClick = onDownload) { Text("Update", color = GoldAccent, fontSize = TextSize.small) }
            installed -> Text("Delete", color = Error, fontSize = TextSize.small, modifier = Modifier.clickable { confirm = true })
            else -> TextButton(onClick = onDownload) { Text("Download", color = GoldAccent, fontSize = TextSize.small) }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(deleteTitle) },
        text = { Text(deleteBody) },
        confirmButton = { TextButton(onClick = { onDelete(); confirm = false }) { Text("Delete", color = Error) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
    )
}

@Composable
private fun DownloadProgressCard(state: DownloadState.Downloading) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.sm)).background(DarkSurface).padding(Space.l),
    ) {
        Text("Downloading ${state.regionName}", color = OnSurface, fontSize = TextSize.body)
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
