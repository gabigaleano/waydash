package com.recon.dash.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.TurnRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.recon.dash.dash.DashMode
import com.recon.dash.dash.DashState
import com.recon.dash.ui.theme.*

/** What the dash shows while riding, as the rider thinks of it. */
fun DashMode.riderLabel(): String = when (this) {
    DashMode.DIGITAL -> "Map"
    DashMode.ANALOGUE -> "Arrows only"
}

fun DashState.riderLabel(): Pair<String, Color> = when (this) {
    DashState.IDLE -> "Not connected" to Color(0xFF8E8E93)
    DashState.CONNECTING -> "Connecting…" to Color(0xFFF59E0B)
    DashState.AUTHENTICATING -> "Connecting…" to Color(0xFFF59E0B)
    DashState.READY -> "Connected" to Color(0xFF30D158)
    DashState.STREAMING -> "Connected" to Color(0xFF30D158)
    DashState.ERROR -> "Couldn't connect" to Color(0xFFFF453A)
}

/**
 * Compact "Dash: Map | Arrows only" switch for the Navigation screen. Map streams the moving map
 * as video (digital mode); Arrows only sends just the turn card (analogue, less battery). The
 * mode is fixed for a connection, so it is locked while the dash is connected.
 */
@Composable
fun DashModeSwitch(
    mode: DashMode,
    locked: Boolean,
    onSelect: (DashMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(DarkSurface.copy(alpha = 0.92f))
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Dash", color = OnSurface.copy(alpha = 0.6f), fontSize = 12.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 10.dp, end = 6.dp))
        for (m in listOf(DashMode.DIGITAL, DashMode.ANALOGUE)) {
            val selected = m == mode
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (selected) GoldAccent.copy(alpha = 0.22f) else Color.Transparent)
                    .clickable(enabled = !locked && !selected) { onSelect(m) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (m == DashMode.DIGITAL) Icons.Rounded.Map else Icons.Rounded.TurnRight, null,
                    tint = if (selected) GoldAccent else OnSurface.copy(alpha = if (locked) 0.25f else 0.55f),
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    m.riderLabel(),
                    color = if (selected) GoldAccent else OnSurface.copy(alpha = if (locked) 0.25f else 0.6f),
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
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
