package com.recon.dash.ui

import com.recon.dash.R
import androidx.compose.ui.res.stringResource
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

@Composable
fun DashState.riderLabel(): Pair<String, Color> = when (this) {
    DashState.IDLE -> stringResource(R.string.dash_state_not_connected) to OnSurfaceDim
    DashState.CONNECTING -> stringResource(R.string.dash_state_connecting) to Warning
    DashState.AUTHENTICATING -> stringResource(R.string.dash_state_connecting) to Warning
    DashState.READY -> stringResource(R.string.dash_state_connected) to Success
    DashState.STREAMING -> stringResource(R.string.dash_state_connected) to Success
    DashState.ERROR -> stringResource(R.string.dash_state_error) to Error
}

/** "Dash found — pair with RE_xxx?" card. */
@Composable
fun DashPairingCard(ssid: String, onPair: () -> Unit, onCancel: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.m))
            .background(DarkSurface)
            .border(1.dp, GoldAccent.copy(alpha = 0.4f), RoundedCornerShape(Radius.m))
            .padding(Space.l),
    ) {
        Text(stringResource(R.string.dash_found_title), color = GoldAccent, fontSize = TextSize.body, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(Space.xxs))
        Text(stringResource(R.string.dash_found_body, ssid), color = OnSurface, fontSize = TextSize.body)
        Spacer(Modifier.height(Space.m))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            Button(
                onClick = onPair,
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(Radius.sm),
                colors = ButtonDefaults.buttonColors(containerColor = GoldAccent, contentColor = DarkBackground),
            ) { Text(stringResource(R.string.dash_pair), fontSize = TextSize.body, fontWeight = FontWeight.SemiBold) }
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(Radius.sm),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = OnSurface.copy(alpha = 0.7f)),
            ) { Text(stringResource(R.string.dash_cancel), fontSize = TextSize.body) }
        }
    }
}
