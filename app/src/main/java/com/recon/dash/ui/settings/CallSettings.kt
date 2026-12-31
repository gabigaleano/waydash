package com.recon.dash.ui.settings

import android.Manifest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.R
import com.recon.dash.calls.PhoneCalls
import com.recon.dash.ui.permissions.rememberPermissionRequest
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.Warning

/** Calls on the dash. The only place that asks for their permissions, and only when turned on. */
@Composable
internal fun CallSettings() {
    val context = LocalContext.current
    val calls = remember { PhoneCalls.get(context) }
    val enabled by calls.enabled.collectAsStateWithLifecycle()
    var missing by remember { mutableStateOf(calls.missingPermissions()) }
    // Turned on, but something was not allowed.
    var wanted by rememberSaveable { mutableStateOf(false) }
    // Android's own settings can take them away, or grant what its question no longer asks for.
    LifecycleResumeEffect(Unit) {
        missing = calls.missingPermissions()
        if (wanted && missing.isEmpty()) { wanted = false; calls.setEnabled(true) }
        onPauseOrDispose { }
    }
    val ask = rememberPermissionRequest {
        missing = calls.missingPermissions()
        wanted = missing.isNotEmpty()
        if (!wanted) calls.setEnabled(true)
    }
    CallRow(on = enabled && missing.isEmpty(), missing = if (wanted || enabled) missing else emptyList()) {
        when {
            missing.isNotEmpty() -> ask(missing)
            else -> calls.setEnabled(!enabled)
        }
    }
}

@Composable
internal fun CallRow(on: Boolean, missing: List<String>, onToggle: () -> Unit) {
    SettingsToggleRow(
        title = stringResource(R.string.calls_title),
        subtitle = when {
            missing.isNotEmpty() -> stringResource(R.string.calls_missing, missing.map { permissionName(it) }.distinct().joinToString())
            else -> stringResource(R.string.calls_subtitle)
        },
        checked = on,
        onToggle = onToggle,
        subtitleColor = if (missing.isEmpty()) OnSurface.copy(alpha = 0.45f) else Warning,
    )
}

/** As Android's own question calls it: the first two come together there. */
@Composable
private fun permissionName(permission: String): String = stringResource(when (permission) {
    Manifest.permission.READ_CALL_LOG -> R.string.calls_permission_log
    Manifest.permission.READ_CONTACTS -> R.string.calls_permission_contacts
    else -> R.string.calls_permission_phone
})
