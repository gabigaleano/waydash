package com.recon.dash.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.recon.dash.R
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.Error
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.TextSize
import com.recon.dash.update.UpdateState

/** The new version, what it brings and, once accepted, how its download goes. */
@Composable
internal fun AppUpdateDialog(
    state: UpdateState.Found,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onLater: () -> Unit,
) {
    val busy = state is UpdateState.Downloading || state is UpdateState.Installing
    AlertDialog(
        // A tap outside does not hide a download on its way.
        onDismissRequest = { if (!busy) onLater() },
        containerColor = DarkSurface,
        title = { Text(stringResource(R.string.update_title), color = OnSurface) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                val mb = (state.release.sizeBytes / 1_000_000).toInt().coerceAtLeast(1)
                Text(
                    stringResource(R.string.update_version, stringResource(R.string.app_name), state.release.version, mb),
                    color = OnSurface, fontSize = TextSize.body,
                )
                if (state.release.notes.isNotEmpty()) {
                    Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                        Text(state.release.notes, color = OnSurfaceDim, fontSize = TextSize.small)
                    }
                }
                when (state) {
                    is UpdateState.Available -> Unit
                    is UpdateState.Downloading -> {
                        LinearProgressIndicator(progress = { state.percent / 100f }, color = GoldAccent, modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.update_downloading, state.percent), color = OnSurfaceDim, fontSize = TextSize.small)
                    }
                    is UpdateState.Installing -> Text(stringResource(R.string.update_installing), color = OnSurfaceDim, fontSize = TextSize.small)
                    is UpdateState.Failed -> Text(
                        stringResource(if (state.reason == UpdateState.Reason.DOWNLOAD) R.string.update_failed_download else R.string.update_failed_install),
                        color = Error, fontSize = TextSize.small,
                    )
                }
            }
        },
        confirmButton = {
            if (!busy) TextButton(onClick = onInstall) {
                Text(stringResource(if (state is UpdateState.Failed) R.string.common_retry else R.string.update_install), color = GoldAccent)
            }
        },
        dismissButton = {
            if (state is UpdateState.Downloading) TextButton(onClick = onCancel) {
                Text(stringResource(R.string.update_cancel), color = OnSurfaceDim)
            } else TextButton(onClick = onLater) { Text(stringResource(R.string.update_later), color = OnSurfaceDim) }
        },
    )
}
