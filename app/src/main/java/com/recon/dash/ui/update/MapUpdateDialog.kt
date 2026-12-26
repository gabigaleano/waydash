package com.recon.dash.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.recon.dash.R
import com.recon.dash.data.RegionAsset
import com.recon.dash.ui.settings.fmtSize
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.Error
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Success
import com.recon.dash.ui.theme.TextSize
import com.recon.dash.update.MapUpdate
import com.recon.dash.update.MapUpdateStep

/** The newer maps and how their download goes. Unlike the app's, it can be closed meanwhile: they are large. */
@Composable
internal fun MapUpdateDialog(
    update: MapUpdate,
    step: MapUpdateStep,
    /** Whether mobile data may be used; null when it does not matter. */
    mobileData: Boolean?,
    onMobileData: (Boolean) -> Unit,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onClose: () -> Unit,
) {
    val language = LocalConfiguration.current.locales[0].language
    val notes = update.notes.mapNotNull { it[language] ?: it["en"] }.joinToString("\n")
    val parts = update.parts.map {
        stringResource(when (it) {
            RegionAsset.ROUTING -> R.string.map_update_routing
            RegionAsset.MAP -> R.string.map_update_map
            RegionAsset.SEARCH -> R.string.map_update_search
        })
    }
    val underWay = step is MapUpdateStep.Downloading || step == MapUpdateStep.Waiting
    AlertDialog(
        // A tap outside does not hide a download by accident; its button does.
        onDismissRequest = { if (!underWay) onClose() },
        containerColor = DarkSurface,
        title = { Text(stringResource(if (step == MapUpdateStep.Done) R.string.map_update_done else R.string.map_update_title), color = OnSurface) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                Text(
                    stringResource(R.string.map_update_what, update.regionName, parts.joinToString(", "), fmtSize(update.sizeMb)),
                    color = OnSurface, fontSize = TextSize.body,
                )
                if (notes.isNotEmpty()) Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    Text(notes, color = OnSurfaceDim, fontSize = TextSize.small)
                }
                when (step) {
                    MapUpdateStep.Ready -> {
                        if (mobileData == false) Text(stringResource(R.string.map_update_will_wait), color = GoldAccent, fontSize = TextSize.small)
                        Text(stringResource(R.string.map_update_keeps), color = OnSurfaceDim, fontSize = TextSize.small)
                    }
                    is MapUpdateStep.Downloading -> {
                        LinearProgressIndicator(progress = { step.percent / 100f }, color = GoldAccent, modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.update_downloading, step.percent), color = OnSurfaceDim, fontSize = TextSize.small)
                        Text(stringResource(R.string.map_update_goes_on), color = OnSurfaceDim, fontSize = TextSize.small)
                    }
                    MapUpdateStep.Waiting -> {
                        LinearProgressIndicator(color = GoldAccent, modifier = Modifier.fillMaxWidth())
                        Text(stringResource(if (mobileData == true) R.string.map_update_waiting_any else R.string.map_update_waiting), color = OnSurfaceDim, fontSize = TextSize.small)
                    }
                    MapUpdateStep.Done -> Text(stringResource(R.string.map_update_in_use), color = Success, fontSize = TextSize.small)
                    MapUpdateStep.Failed -> Text(stringResource(R.string.update_failed_download), color = Error, fontSize = TextSize.small)
                }
                if (mobileData != null && step != MapUpdateStep.Done) MobileDataSwitch(mobileData, onMobileData)
            }
        },
        confirmButton = {
            when (step) {
                MapUpdateStep.Ready -> Action(R.string.update_install, onInstall)
                is MapUpdateStep.Downloading, MapUpdateStep.Waiting -> Action(R.string.map_update_hide, onClose)
                MapUpdateStep.Done -> Action(R.string.common_ok, onClose)
                MapUpdateStep.Failed -> Action(R.string.common_retry, onInstall)
            }
        },
        dismissButton = {
            when (step) {
                MapUpdateStep.Ready, MapUpdateStep.Failed -> Action(R.string.update_later, onClose, main = false)
                is MapUpdateStep.Downloading, MapUpdateStep.Waiting -> Action(R.string.update_cancel, onCancel, main = false)
                MapUpdateStep.Done -> Unit
            }
        },
    )
}

/** Off, the maps are only downloaded on WiFi. */
@Composable
internal fun MobileDataSwitch(allowed: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, detail: String? = null) = Row(
    modifier.fillMaxWidth().toggleable(allowed, role = Role.Switch, onValueChange = onChange),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = Space.m)) {
        Text(stringResource(R.string.map_update_mobile_data), color = OnSurface, fontSize = TextSize.body)
        if (detail != null) Text(detail, color = OnSurfaceDim, fontSize = TextSize.caption)
    }
    Switch(allowed, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = GoldAccent, uncheckedTrackColor = OnSurface.copy(alpha = 0.1f)))
}

@Composable
private fun Action(text: Int, onClick: () -> Unit, main: Boolean = true) =
    TextButton(onClick = onClick) { Text(stringResource(text), color = if (main) GoldAccent else OnSurfaceDim) }
