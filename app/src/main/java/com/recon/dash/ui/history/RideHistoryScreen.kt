package com.recon.dash.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.data.RideRecord
import com.recon.dash.data.formatLitres
import com.recon.dash.data.kmPerLitre
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun RideHistoryScreen(
    onBack: () -> Unit,
    onRideTap: (Long) -> Unit = {},
    viewModel: RideHistoryViewModel = hiltViewModel(),
) {
    val bike by viewModel.bike.collectAsStateWithLifecycle()
    val rides by viewModel.rides.collectAsStateWithLifecycle()
    val totalKm by viewModel.totalKm.collectAsStateWithLifecycle()
    val ends by viewModel.ends.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Ride History",
                color = OnSurface,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close",
                    tint = OnSurfaceDim,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(DarkSurface)
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            StatBlock(value = "${rides.size}", label = "Rides")
            StatBlock(value = "%.0f km".format(totalKm), label = "Total")
            val measured = rides.kmPerLitre()
            (measured ?: bike?.model?.ratedKmPerLitre)?.let {
                StatBlock(value = "%.0f km/l".format(it), label = if (measured != null) "Average" else "Rated")
            }
        }

        Spacer(Modifier.height(20.dp))

        if (rides.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "No rides recorded yet",
                    color = OnSurface.copy(alpha = 0.3f),
                    fontSize = 14.sp,
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(rides, key = { it.id }) { ride ->
                    RideCard(ride, ends[ride.id], onClick = { onRideTap(ride.id) })
                }
            }
        }
    }
}

@Composable
private fun StatBlock(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = value, color = OnSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(text = label, color = OnSurface.copy(alpha = 0.45f), fontSize = 12.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RideCard(ride: RideRecord, ends: RideEnds?, onClick: () -> Unit) {
    val dateFormat = remember { SimpleDateFormat("EEE dd MMM · HH:mm", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(DarkSurface)
            .clickable(onClick = onClick)
            .padding(16.dp),
    ) {
        Row(Modifier.fillMaxWidth()) {
            Text(
                text = dateFormat.format(Date(ride.startTime)).replaceFirstChar { it.uppercase() },
                color = OnSurface.copy(alpha = 0.45f),
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
            MiniStat(formatDuration(ride.durationSeconds))
        }
        Spacer(Modifier.height(10.dp))
        RouteEnds(
            from = ends?.start?.cardLine(),
            to = ends?.end?.cardLine() ?: ride.destinationName.ifBlank { null },
            missedDestination = ends?.missedDestination,
        )
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MiniStat("%.1f km".format(ride.distanceMeters / 1000.0))
            MiniStat("%.0f km/h avg".format(ride.avgSpeedKmh))
            MiniStat("%.0f km/h max".format(ride.maxSpeedKmh))
            ride.fuelLitres?.let { MiniStat(formatLitres(it)) }
        }
    }
}

/** "From → To" as two stacked lines joined by a dotted rail, each wrapping up to two lines. */
@Composable
internal fun RouteEnds(from: String?, to: String?, fontSize: Int = 14,
                       fromDetail: String? = null, toDetail: String? = null,
                       missedDestination: String? = null) {
    Row(modifier = Modifier.height(IntrinsicSize.Min)) {
        Column(
            modifier = Modifier.width(14.dp).fillMaxHeight().padding(vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(9.dp).clip(CircleShape).border(2.dp, OnSurface.copy(alpha = 0.6f), CircleShape))
            Box(Modifier.weight(1f).width(2.dp).padding(vertical = 3.dp).background(OnSurface.copy(alpha = 0.2f)))
            Box(Modifier.size(9.dp).clip(CircleShape).background(GoldAccent))
        }
        Spacer(Modifier.width(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column {
                Text(
                    text = from ?: "Start unknown",
                    color = OnSurface.copy(alpha = if (from != null) 0.75f else 0.35f),
                    fontSize = fontSize.sp,
                    lineHeight = (fontSize + 4).sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                fromDetail?.let { Text(it, color = OnSurface.copy(alpha = 0.4f), fontSize = (fontSize - 3).sp) }
            }
            Column {
                Text(
                    text = to ?: "Free ride (no destination)",
                    color = OnSurface,
                    fontSize = fontSize.sp,
                    lineHeight = (fontSize + 4).sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                toDetail?.let { Text(it, color = OnSurface.copy(alpha = 0.4f), fontSize = (fontSize - 3).sp) }
                missedDestination?.let {
                    Text("Headed to $it", color = OnSurface.copy(alpha = 0.55f), fontSize = (fontSize - 2).sp)
                }
            }
        }
    }
}

@Composable
private fun MiniStat(text: String) {
    Text(text = text, color = OnSurface.copy(alpha = 0.6f), fontSize = 12.sp)
}

private fun formatDuration(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}
