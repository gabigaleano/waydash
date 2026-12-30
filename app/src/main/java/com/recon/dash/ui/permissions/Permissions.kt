package com.recon.dash.ui.permissions

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.recon.dash.R
import com.recon.dash.media.MediaSessionListener

/** What the rider has granted. The ones this Android version or this build does not ask for count as granted. */
internal data class GrantedPermissions(
    val location: Boolean,
    val bgLocation: Boolean,
    val listener: Boolean,
    val notifications: Boolean,
) {
    val all get() = location && bgLocation && listener && notifications
}

internal fun grantedPermissions(context: Context): GrantedPermissions {
    fun has(name: String) = context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
    return GrantedPermissions(
        location = has(Manifest.permission.ACCESS_FINE_LOCATION),
        bgLocation = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || has(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
        listener = MediaSessionListener.listener(context) == null ||
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context),
        notifications = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || has(Manifest.permission.POST_NOTIFICATIONS),
    )
}

/**
 * Kept up to date while the screen is in front: notification access is granted in the system settings,
 * which report nothing back, and Android saves it a moment later.
 */
@Composable
internal fun rememberGrantedPermissions(): GrantedPermissions {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(grantedPermissions(context)) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                granted = grantedPermissions(context)
                kotlinx.coroutines.delay(1_000)
            }
        }
    }
    return granted
}

internal fun openListenerSettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
}

/** The permissions this Android version and this build have, each with the way to grant it. */
@Composable
internal fun permissionItems(granted: GrantedPermissions): List<PermissionItem> {
    val context = LocalContext.current
    val ask = rememberPermissionRequest()
    return buildList {
        add(PermissionItem(
            title = stringResource(R.string.perm_location_title),
            description = stringResource(R.string.perm_location_desc),
            granted = granted.location,
            action = { ask(LOCATION) },
        ))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            add(PermissionItem(
                title = stringResource(R.string.perm_bg_location_title),
                description = stringResource(R.string.perm_bg_location_desc),
                granted = granted.bgLocation,
                // Android only takes it once location is on.
                action = { ask(if (granted.location) listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION) else LOCATION) },
            ))
        }
        // Only the test builds have the service that needs it.
        if (MediaSessionListener.listener(context) != null) {
            add(PermissionItem(
                title = stringResource(R.string.perm_listener_title),
                description = stringResource(R.string.perm_listener_desc),
                granted = granted.listener,
                action = { openListenerSettings(context) },
            ))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(PermissionItem(
                title = stringResource(R.string.perm_notifications_title),
                description = stringResource(R.string.perm_notifications_desc),
                granted = granted.notifications,
                action = { ask(listOf(Manifest.permission.POST_NOTIFICATIONS)) },
            ))
        }
    }
}

internal val LOCATION = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

/**
 * Asks for permissions; the first of the list is the one that matters. After being turned down twice
 * Android stops showing the question, so the button would do nothing: then the app's page in the
 * system settings opens, the only place left to grant it.
 */
@Composable
private fun rememberPermissionRequest(): (List<String>) -> Unit {
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf<String?>(null) }
    var explainable by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val name = asked
        asked = null
        // True before or after the question means that Android showed it.
        if (name != null && result[name] == false && !explainable && !context.canExplain(name)) openAppSettings(context)
    }
    return { names ->
        asked = names.first()
        explainable = context.canExplain(names.first())
        launcher.launch(names.toTypedArray())
    }
}

private fun Context.canExplain(permission: String): Boolean =
    generateSequence(this) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<Activity>().firstOrNull()?.shouldShowRequestPermissionRationale(permission) == true

private fun openAppSettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
}
