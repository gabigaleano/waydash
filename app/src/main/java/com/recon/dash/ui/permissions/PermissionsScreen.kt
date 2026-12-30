package com.recon.dash.ui.permissions

import com.recon.dash.R
import androidx.compose.ui.res.stringResource
import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Radius
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.recon.dash.ui.settings.BackTitle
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
    val granted = rememberGrantedPermissions()

    // "Grant all", one step after another because Android won't take them together: the normal
    // permissions, then background location (only once location is on), then notification access.
    // The results arrive before the next look at what is granted, so they look by themselves.
    val allBgLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        if (!grantedPermissions(context).listener) openListenerSettings(context)
    }
    fun grantAllSpecial() {
        val now = grantedPermissions(context)
        when {
            !now.location -> Unit
            !now.bgLocation -> allBgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            !now.listener -> openListenerSettings(context)
        }
    }
    val allLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grantAllSpecial() }
    fun grantAll() {
        val missing = buildList {
            if (!granted.location) addAll(LOCATION)
            if (!granted.notifications) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isEmpty()) grantAllSpecial() else allLauncher.launch(missing.toTypedArray())
    }

    val allGranted = granted.all

    LaunchedEffect(allGranted) {
        if (allGranted) onAllGranted()
    }

    val items = permissionItems(granted)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = Space.xl),
    ) {
        Spacer(Modifier.height(Space.m))

        Text(
            text = "WAYDASH",
            color = OnSurface,
            fontSize = TextSize.headline,
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp,
        )
        Text(
            text = stringResource(R.string.perm_heading),
            color = OnSurface.copy(alpha = 0.5f),
            fontSize = TextSize.body,
        )

        Spacer(Modifier.height(Space.l))

        // Scrolls on small screens or with large text; the button below stays in view.
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            items.forEach { item ->
                PermissionRow(item)
                Spacer(Modifier.height(Space.m))
            }
        }

        Spacer(Modifier.height(Space.m))

        Button(
            onClick = { if (allGranted) onAllGranted() else grantAll() },
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(Radius.m),
            colors = ButtonDefaults.buttonColors(
                containerColor = GoldAccent,
                contentColor = DarkBackground,
            ),
        ) {
            Text(
                stringResource(if (allGranted) R.string.perm_continue else R.string.perm_grant_all),
                fontSize = TextSize.bodyLarge, fontWeight = FontWeight.SemiBold,
            )
        }

        Spacer(Modifier.height(Space.l))
    }
}

/** The same list, opened from Settings: it stays open with everything granted. */
@Composable
internal fun PermissionsSettingsScreen(onBack: () -> Unit) {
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
        BackTitle(stringResource(R.string.perm_section), onBack)
        Spacer(Modifier.height(Space.l))
        permissionItems(rememberGrantedPermissions()).forEach { item ->
            PermissionRow(item)
            Spacer(Modifier.height(Space.m))
        }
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
