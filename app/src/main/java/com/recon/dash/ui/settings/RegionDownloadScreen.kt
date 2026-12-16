package com.recon.dash.ui.settings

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
            .padding(horizontal = 20.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Offline Maps", color = OnSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = OnSurfaceDim, modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Download $region once: the map, the routing and the address search. Everything then works " +
                "with no signal, airplane mode or the phone on the dash's WiFi.",
            color = OnSurface.copy(alpha = 0.4f), fontSize = 12.sp,
        )
        Spacer(Modifier.height(16.dp))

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
                Spacer(Modifier.height(8.dp))
            }
            is DownloadState.Complete -> { StatusCard("${s.regionName} installed", Success); Spacer(Modifier.height(16.dp)) }
            is DownloadState.Failed -> { StatusCard(s.message, Error); Spacer(Modifier.height(16.dp)) }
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
                color = if (metered) GoldAccent else OnSurface.copy(alpha = 0.4f), fontSize = 12.sp,
            )
            Spacer(Modifier.height(20.dp))
        }

        // Total installed
        if (installedSizeMb > 0) {
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(DarkSurface).padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(fmtSize(installedSizeMb) + " on device", color = Success, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text("data ${m.version}", color = OnSurface.copy(alpha = 0.4f), fontSize = 12.sp)
            }
            Spacer(Modifier.height(16.dp))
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
        Spacer(Modifier.height(20.dp))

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
            Spacer(Modifier.height(20.dp))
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
        Spacer(Modifier.height(16.dp))
        Text(m.attribution, color = OnSurface.copy(alpha = 0.3f), fontSize = 11.sp)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable private fun SectionLabel(text: String) {
    Text(text, color = OnSurface.copy(alpha = 0.5f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(8.dp))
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
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(DarkSurface)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, color = OnSurface, fontSize = 14.sp)
                if (updateAvailable) Text("Update available", color = GoldAccent, fontSize = 10.sp)
            }
            Text(subtitle, color = OnSurface.copy(alpha = 0.4f), fontSize = 12.sp)
        }
        when {
            busy -> Text("…", color = OnSurface.copy(alpha = 0.4f), fontSize = 13.sp)
            updateAvailable -> TextButton(onClick = onDownload) { Text("Update", color = GoldAccent, fontSize = 13.sp) }
            installed -> Text("Delete", color = Error, fontSize = 13.sp, modifier = Modifier.clickable { confirm = true })
            else -> TextButton(onClick = onDownload) { Text("Download", color = GoldAccent, fontSize = 13.sp) }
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
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(DarkSurface).padding(16.dp),
    ) {
        Text("Downloading ${state.regionName}", color = OnSurface, fontSize = 14.sp)
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { state.progress },
            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
            color = GoldAccent, trackColor = DarkBackground,
        )
        Spacer(Modifier.height(4.dp))
        Text("${(state.progress * 100).toInt()}%", color = OnSurface.copy(alpha = 0.5f), fontSize = 12.sp)
    }
}

@Composable
private fun StatusCard(message: String, color: Color) {
    Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.1f)).padding(12.dp)) {
        Text(message, color = color, fontSize = 13.sp)
    }
}
