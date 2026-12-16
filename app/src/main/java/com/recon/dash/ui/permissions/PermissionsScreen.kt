package com.recon.dash.ui.permissions

import com.recon.dash.R
import androidx.compose.ui.res.stringResource
import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Radius
import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.Warning
import com.recon.dash.ui.theme.Success
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface

data class PermissionItem(
    val title: String,
    val description: String,
    val granted: Boolean,
    val action: () -> Unit,
)

@Composable
fun PermissionsScreen(
    onAllGranted: () -> Unit,
) {
    val context = LocalContext.current
    var locationGranted by remember { mutableStateOf(false) }
    var bgLocationGranted by remember { mutableStateOf(false) }
    var notifListenerGranted by remember { mutableStateOf(false) }
    var notifPostGranted by remember { mutableStateOf(true) }
    // Phone (call notifications on the dash) is OPTIONAL — it does NOT gate "Continue".
    var phoneGranted by remember { mutableStateOf(false) }

    fun checkPermissions() {
        locationGranted = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        bgLocationGranted = context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        notifListenerGranted = Settings.Secure.getString(
            context.contentResolver, "enabled_notification_listeners"
        )?.contains(context.packageName) == true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPostGranted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        phoneGranted = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    LaunchedEffect(Unit) { checkPermissions() }

    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { checkPermissions() }

    val bgLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { checkPermissions() }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { checkPermissions() }

    val phoneLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { checkPermissions() }

    // Phone is intentionally NOT part of allGranted — it's an optional convenience.
    val allGranted = locationGranted && bgLocationGranted && notifListenerGranted && notifPostGranted

    LaunchedEffect(allGranted) {
        if (allGranted) onAllGranted()
    }

    val items = buildList {
        add(PermissionItem(
            title = stringResource(R.string.perm_location_title),
            description = stringResource(R.string.perm_location_desc),
            granted = locationGranted,
            action = {
                locationLauncher.launch(arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ))
            },
        ))
        add(PermissionItem(
            title = stringResource(R.string.perm_bg_location_title),
            description = stringResource(R.string.perm_bg_location_desc),
            granted = bgLocationGranted,
            action = {
                if (locationGranted) {
                    bgLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                } else {
                    locationLauncher.launch(arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ))
                }
            },
        ))
        add(PermissionItem(
            title = stringResource(R.string.perm_listener_title),
            description = stringResource(R.string.perm_listener_desc),
            granted = notifListenerGranted,
            action = {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
        ))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(PermissionItem(
                title = stringResource(R.string.perm_notifications_title),
                description = stringResource(R.string.perm_notifications_desc),
                granted = notifPostGranted,
                action = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
            ))
        }
        add(PermissionItem(
            title = stringResource(R.string.perm_phone_title),
            description = stringResource(R.string.perm_phone_desc),
            granted = phoneGranted,
            action = {
                phoneLauncher.launch(arrayOf(
                    Manifest.permission.READ_PHONE_STATE,
                    Manifest.permission.READ_CONTACTS,
                ))
            },
        ))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = Space.xl),
    ) {
        Spacer(Modifier.height(Space.huge))

        Text(
            text = "RECON DASH",
            color = OnSurface,
            fontSize = TextSize.headline,
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp,
        )
        Spacer(Modifier.height(Space.s))
        Text(
            text = stringResource(R.string.perm_heading),
            color = OnSurface.copy(alpha = 0.5f),
            fontSize = TextSize.body,
        )

        Spacer(Modifier.height(Space.xxxl))

        items.forEach { item ->
            PermissionRow(item)
            Spacer(Modifier.height(Space.m))
        }

        Spacer(Modifier.weight(1f))

        if (allGranted) {
            Button(
                onClick = onAllGranted,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(Radius.m),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GoldAccent,
                    contentColor = DarkBackground,
                ),
            ) {
                Text(stringResource(R.string.perm_continue), fontSize = TextSize.bodyLarge, fontWeight = FontWeight.SemiBold)
            }
        } else {
            Text(
                text = stringResource(R.string.perm_grant_all),
                color = OnSurface.copy(alpha = 0.35f),
                fontSize = TextSize.small,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }

        Spacer(Modifier.height(Space.xxxl))
    }
}

@Composable
private fun PermissionRow(item: PermissionItem) {
    val statusColor = if (item.granted) Success else Warning

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.m))
            .background(DarkSurface)
            .padding(Space.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                color = OnSurface,
                fontSize = TextSize.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = item.description,
                color = OnSurface.copy(alpha = 0.45f),
                fontSize = TextSize.caption,
            )
        }
        Spacer(Modifier.width(Space.m))
        if (item.granted) {
            Text(
                text = stringResource(R.string.perm_granted),
                color = statusColor,
                fontSize = TextSize.caption,
                fontWeight = FontWeight.SemiBold,
            )
        } else {
            TextButton(onClick = item.action) {
                Text(stringResource(R.string.perm_grant), color = GoldAccent, fontSize = TextSize.small)
            }
        }
    }
}
