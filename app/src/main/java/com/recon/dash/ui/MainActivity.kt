package com.recon.dash.ui

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import com.recon.dash.ui.theme.ReconDashTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A location shared from Google Maps / Waze (only on a fresh launch, not on rotation).
        if (savedInstanceState == null) com.recon.dash.share.ShareInbox.offer(intent)
        enableEdgeToEdge()
        setContent {
            ReconDashTheme {
                var permissionsOk by remember {
                    mutableStateOf(hasRequiredPermissions())
                }
                if (permissionsOk) {
                    AppNavigation()
                } else {
                    com.recon.dash.ui.permissions.PermissionsScreen(
                        onAllGranted = { permissionsOk = true }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        com.recon.dash.share.ShareInbox.offer(intent)
    }

    private fun hasRequiredPermissions(): Boolean {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }
}
