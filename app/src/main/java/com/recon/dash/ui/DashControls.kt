package com.recon.dash.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.recon.dash.dash.DashState
import com.recon.dash.ui.theme.*

fun DashState.riderLabel(): Pair<String, Color> = when (this) {
    DashState.IDLE -> "Not connected" to Color(0xFF8E8E93)
    DashState.CONNECTING -> "Connecting…" to Color(0xFFF59E0B)
    DashState.AUTHENTICATING -> "Connecting…" to Color(0xFFF59E0B)
    DashState.READY -> "Connected" to Color(0xFF30D158)
    DashState.STREAMING -> "Connected" to Color(0xFF30D158)
    DashState.ERROR -> "Couldn't connect" to Color(0xFFFF453A)
}

/** "Dash found — pair with RE_xxx?" card. */
@Composable
fun DashPairingCard(ssid: String, onPair: () -> Unit, onCancel: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(DarkSurface)
            .border(1.dp, GoldAccent.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .padding(16.dp),
    ) {
        Text("Dash found", color = GoldAccent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text("Is \"$ssid\" your bike? Pair to connect to it from now on.", color = OnSurface, fontSize = 14.sp)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onPair,
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = GoldAccent, contentColor = DarkBackground),
            ) { Text("Pair", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = OnSurface.copy(alpha = 0.7f)),
            ) { Text("Cancel", fontSize = 14.sp) }
        }
    }
}
