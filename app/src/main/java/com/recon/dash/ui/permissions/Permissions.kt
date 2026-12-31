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
import com.recon.dash.calls.PhoneCalls
import com.recon.dash.media.MediaSessionListener

/** What the rider has granted. The ones this Android version or this build does not ask for count as granted. */
internal data class GrantedPermissions(
    val location: Boolean,
    val bgLocation: Boolean,
    val listener: Boolean,
    val notifications: Boolean,
    /** True unless the rider turned the calls on and some permission for them is missing. */
    val calls: Boolean = true,
) {
    /** Without the calls: they are a choice, not needed to ride. */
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
        calls = PhoneCalls.get(context).let { !it.enabled.value || it.missingPermissions().isEmpty() },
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
    val calls = remember { PhoneCalls.get(context) }
    val callsOn by calls.enabled.collectAsState()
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
        // Only for who turned the calls on in Settings, where they are asked for: nobody else needs them.
        if (callsOn) {
            add(PermissionItem(
                title = stringResource(R.string.perm_calls_title),
                description = stringResource(R.string.perm_calls_desc),
                granted = granted.calls,
                action = { ask(calls.missingPermissions()) },
            ))
        }
    }
}

internal val LOCATION = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

/**
 * Asks for permissions; [onAnswer] comes with the ones still denied. After being turned down twice
 * Android stops showing the question, so the button would do nothing: then the app's page in the
 * system settings opens, the only place left to grant it.
 */
@Composable
internal fun rememberPermissionRequest(onAnswer: (List<String>) -> Unit = {}): (List<String>) -> Unit {
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    var explainable by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val denied = result.filterValues { !it }.keys.toList()
        // True before or after the question means that Android showed it.
        if (asked && denied.isNotEmpty() && denied.none { it in explainable || context.canExplain(it) }) openAppSettings(context)
        asked = false
        onAnswer(denied)
    }
    return { names ->
        asked = true
        explainable = names.filter { context.canExplain(it) }
        launcher.launch(names.toTypedArray())
    }
}

private fun Context.canExplain(permission: String): Boolean =
    generateSequence(this) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<Activity>().firstOrNull()?.shouldShowRequestPermissionRationale(permission) == true

private fun openAppSettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
}
