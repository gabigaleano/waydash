package com.recon.dash.ui.history

import com.recon.dash.R
import androidx.compose.ui.res.stringResource

import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Radius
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
import androidx.compose.ui.platform.LocalDensity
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
            .padding(horizontal = Space.xl),
    ) {
        Spacer(Modifier.height(Space.l))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.history_title),
                color = OnSurface,
                fontSize = TextSize.headline,
                fontWeight = FontWeight.Bold,
            )
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.history_close),
                    tint = OnSurfaceDim,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Spacer(Modifier.height(Space.xl))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.sm))
                .background(DarkSurface)
                .padding(Space.l),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            StatBlock(value = "${rides.size}", label = stringResource(R.string.history_rides))
            StatBlock(value = "%.0f km".format(totalKm), label = stringResource(R.string.history_total))
            val measured = rides.kmPerLitre()
            (measured ?: bike?.model?.ratedKmPerLitre)?.let {
                StatBlock(value = "%.0f km/l".format(it), label = stringResource(if (measured != null) R.string.history_average else R.string.history_rated))
            }
        }

        Spacer(Modifier.height(Space.xl))

        if (rides.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(top = Space.huge),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.history_empty),
                    color = OnSurface.copy(alpha = 0.3f),
                    fontSize = TextSize.body,
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                items(rides, key = { it.id }) { ride ->
                    RideCard(ride, ends[ride.id], onClick = { onRideTap(ride.id) })
                }
            }
        }
    }
}

@Composable
private fun StatBlock(value: String, label: String) {
    // Own line heights: the inherited 24.sp leaves more air under the small label than over the figure.
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.xxs),
    ) {
        Text(text = value, color = OnSurface, fontSize = TextSize.headline, lineHeight = TextSize.headline, fontWeight = FontWeight.Bold)
        Text(text = label, color = OnSurface.copy(alpha = 0.45f), fontSize = TextSize.caption, lineHeight = TextSize.caption)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RideCard(ride: RideRecord, ends: RideEnds?, onClick: () -> Unit) {
    val dateFormat = remember { SimpleDateFormat("EEE dd MMM · HH:mm", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.m))
            .background(DarkSurface)
            .clickable(onClick = onClick)
            .padding(Space.l),
    ) {
        Row(Modifier.fillMaxWidth()) {
            Text(
                text = dateFormat.format(Date(ride.startTime)).replaceFirstChar { it.uppercase() },
                color = OnSurface.copy(alpha = 0.45f),
                fontSize = TextSize.caption,
                modifier = Modifier.weight(1f),
            )
            MiniStat(formatDuration(ride.durationSeconds))
        }
        Spacer(Modifier.height(Space.sm))
        RouteEnds(
            from = ends?.start?.cardLine(),
            to = ends?.end?.cardLine() ?: ride.destinationName.ifBlank { null },
            missedDestination = ends?.missedDestination,
        )
        Spacer(Modifier.height(Space.m))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.l), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            MiniStat("%.1f km".format(ride.distanceMeters / 1000.0))
            MiniStat(stringResource(R.string.history_km_avg, "%.0f".format(ride.avgSpeedKmh)))
            MiniStat(stringResource(R.string.history_km_max, "%.0f".format(ride.maxSpeedKmh)))
            ride.fuelLitres?.let { MiniStat(formatLitres(it)) }
        }
    }
}

/** "From → To" as two stacked lines joined by a dotted rail, each wrapping up to two lines. */
@Composable
internal fun RouteEnds(from: String?, to: String?, fontSize: Int = 14,
                       fromDetail: String? = null, toDetail: String? = null,
                       missedDestination: String? = null) {
    // Each mark is centred on its own address line, whatever goes under it.
    val lineHeight = with(LocalDensity.current) { (fontSize + 4).sp.toDp() }
    Column {
        Row(modifier = Modifier.height(IntrinsicSize.Min)) {
            Column(Modifier.width(14.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.height(lineHeight), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(9.dp).clip(CircleShape).border(2.dp, OnSurface.copy(alpha = 0.6f), CircleShape))
                }
                Box(Modifier.weight(1f).width(2.dp).background(OnSurface.copy(alpha = 0.2f)))
            }
            Spacer(Modifier.width(Space.sm))
            Column(Modifier.padding(bottom = Space.s)) {
                Text(
                    text = from ?: stringResource(R.string.history_start_unknown),
                    color = OnSurface.copy(alpha = if (from != null) 0.75f else 0.35f),
                    fontSize = fontSize.sp,
                    lineHeight = (fontSize + 4).sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                fromDetail?.let { Text(it, color = OnSurface.copy(alpha = 0.4f), fontSize = (fontSize - 3).sp) }
            }
        }
        Row {
            Box(Modifier.width(14.dp).height(lineHeight), contentAlignment = Alignment.Center) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(GoldAccent))
            }
            Spacer(Modifier.width(Space.sm))
            Column {
                Text(
                    text = to ?: stringResource(R.string.history_free_ride),
                    color = OnSurface,
                    fontSize = fontSize.sp,
                    lineHeight = (fontSize + 4).sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                toDetail?.let { Text(it, color = OnSurface.copy(alpha = 0.4f), fontSize = (fontSize - 3).sp) }
                missedDestination?.let {
                    Text(stringResource(R.string.history_headed_to, it), color = OnSurface.copy(alpha = 0.55f), fontSize = (fontSize - 2).sp)
                }
            }
        }
    }
}

@Composable
private fun MiniStat(text: String) {
    Text(text = text, color = OnSurface.copy(alpha = 0.6f), fontSize = TextSize.caption)
}

private fun formatDuration(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}
