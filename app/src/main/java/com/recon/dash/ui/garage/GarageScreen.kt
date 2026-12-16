package com.recon.dash.ui.garage

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.search.SearchResult
import com.recon.dash.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GarageScreen(
    onBack: () -> Unit,
    onFuelStationTap: (SearchResult) -> Unit = {},
    viewModel: GarageViewModel = hiltViewModel(),
) {
    val odometer by viewModel.odometer.collectAsStateWithLifecycle()
    val services by viewModel.services.collectAsStateWithLifecycle()
    val fuelStats by viewModel.fuelStats.collectAsStateWithLifecycle()
    val showFuelSheet by viewModel.showFuelSheet.collectAsStateWithLifecycle()
    val nearbyFuel by viewModel.nearbyFuel.collectAsStateWithLifecycle()

    if (showFuelSheet) {
        FuelLogSheet(
            currentOdometer = odometer,
            onDismiss = { viewModel.closeFuelSheet() },
            onSubmit = { litres, cost, odo -> viewModel.logFillup(litres, cost, odo) },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.xl)
                .padding(top = Space.l),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Garage",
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
                    contentDescription = "Close",
                    tint = OnSurfaceDim,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = Space.xl)
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(Space.xl))

            // Odometer display
            OdometerCard(odometer)

            Spacer(Modifier.height(Space.l))

            // Fuel stats card
            FuelStatsCard(
                stats = fuelStats,
                onLogFuel = { viewModel.openFuelSheet() },
                onFindFuel = { viewModel.searchNearbyFuel() },
            )

            // Nearby fuel results
            val fuelState = nearbyFuel
            if (fuelState !is NearbyFuelState.Idle) {
                Spacer(Modifier.height(Space.m))
                NearbyFuelCard(
                    state = fuelState,
                    onStationTap = onFuelStationTap,
                    onDismiss = { viewModel.clearNearbyFuel() },
                )
            }

            Spacer(Modifier.height(Space.xl))

            // Service items
            Text(
                text = "Service Tracker",
                color = OnSurface.copy(alpha = 0.5f),
                fontSize = TextSize.small,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(Space.s))

            var serviceSheetItem by remember { mutableStateOf<ServiceDisplayItem?>(null) }

            serviceSheetItem?.let { item ->
                ServiceDoneSheet(
                    itemName = item.item.name,
                    onDismiss = { serviceSheetItem = null },
                    onSubmit = { cost ->
                        viewModel.markServiceDone(item.item.id, cost)
                        serviceSheetItem = null
                    },
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.m))
                    .background(DarkSurface)
                    .padding(vertical = Space.xxs),
            ) {
                services.forEach { displayItem ->
                    ServiceRow(
                        displayItem = displayItem,
                        onMarkDone = { serviceSheetItem = displayItem },
                    )
                }
                if (services.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(Space.xl),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Loading service items...",
                            color = OnSurfaceDim,
                            fontSize = TextSize.body,
                        )
                    }
                }
            }

            Spacer(Modifier.height(Space.xxxl))
        }
    }
}

@Composable
private fun OdometerCard(odometer: Int) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        shape = RoundedCornerShape(Radius.l),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Space.xl),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            Icon(
                imageVector = Icons.Rounded.Speed,
                contentDescription = null,
                tint = GoldAccent,
                modifier = Modifier.size(28.dp),
            )
            Column {
                Text(
                    text = "Odometer",
                    color = OnSurface.copy(alpha = 0.5f),
                    fontSize = TextSize.caption,
                )
                Text(
                    text = "%,d km".format(odometer),
                    color = OnSurface,
                    fontSize = TextSize.display,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun FuelStatsCard(
    stats: FuelStats,
    onLogFuel: () -> Unit,
    onFindFuel: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        shape = RoundedCornerShape(Radius.l),
    ) {
        Column(modifier = Modifier.padding(Space.xl)) {
            Text(
                text = "Fuel",
                color = OnSurface,
                fontSize = TextSize.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(Space.m))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "Avg mileage",
                        color = OnSurface.copy(alpha = 0.5f),
                        fontSize = TextSize.caption,
                    )
                    Text(
                        text = if (stats.avgKml != null) "%.1f km/l".format(stats.avgKml) else "--",
                        color = OnSurface,
                        fontSize = TextSize.button,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "Last 30 days",
                        color = OnSurface.copy(alpha = 0.5f),
                        fontSize = TextSize.caption,
                    )
                    Text(
                        text = if (stats.last30DaysSpend > 0) "$%.0f".format(stats.last30DaysSpend) else "--",
                        color = OnSurface,
                        fontSize = TextSize.button,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(Modifier.height(Space.l))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                Button(
                    onClick = onLogFuel,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(Radius.sm),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GoldAccent,
                        contentColor = DarkBackground,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LocalGasStation,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(Space.xs))
                    Text("Log fuel", fontSize = TextSize.small, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onFindFuel,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(Radius.sm),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = OnSurface),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NearMe,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(Space.xs))
                    Text("Find fuel", fontSize = TextSize.small)
                }
            }
        }
    }
}

@Composable
private fun NearbyFuelCard(
    state: NearbyFuelState,
    onStationTap: (SearchResult) -> Unit,
    onDismiss: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        shape = RoundedCornerShape(Radius.l),
    ) {
        Column(modifier = Modifier.padding(Space.l)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Nearby Fuel Stations",
                    color = OnSurface,
                    fontSize = TextSize.body,
                    fontWeight = FontWeight.SemiBold,
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = OnSurfaceDim,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Spacer(Modifier.height(Space.s))
            when (state) {
                is NearbyFuelState.Loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(Space.l),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            color = GoldAccent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                is NearbyFuelState.Results -> {
                    state.stations.forEach { station ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(Radius.s))
                                .clickable { onStationTap(station) }
                                .padding(vertical = Space.s, horizontal = Space.xxs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.sm),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LocalGasStation,
                                contentDescription = null,
                                tint = GoldAccent,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = station.name,
                                    color = OnSurface,
                                    fontSize = TextSize.body,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = station.address,
                                    color = OnSurfaceDim,
                                    fontSize = TextSize.caption,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = OnSurfaceDim,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                is NearbyFuelState.Error -> {
                    Text(
                        text = state.message,
                        color = OnSurfaceDim,
                        fontSize = TextSize.small,
                    )
                }
                else -> {}
            }
        }
    }
}

@Composable
private fun ServiceRow(
    displayItem: ServiceDisplayItem,
    onMarkDone: () -> Unit,
) {
    val statusColor = when (displayItem.status) {
        ServiceStatus.OK -> Success
        ServiceStatus.DUE_SOON -> Warning
        ServiceStatus.OVERDUE -> Error
    }
    val statusText = when (displayItem.status) {
        ServiceStatus.OK -> "${displayItem.remainingKm} km remaining"
        ServiceStatus.DUE_SOON -> "${displayItem.remainingKm} km remaining"
        ServiceStatus.OVERDUE -> "Overdue by ${-displayItem.remainingKm} km"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.l, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(Radius.xs))
                .background(statusColor),
        )
        Spacer(Modifier.width(Space.m))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayItem.item.name,
                color = OnSurface,
                fontSize = TextSize.bodyLarge,
            )
            Text(
                text = statusText,
                color = statusColor.copy(alpha = 0.8f),
                fontSize = TextSize.caption,
            )
        }
        TextButton(
            onClick = onMarkDone,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                text = "Mark done",
                color = GoldAccent,
                fontSize = TextSize.caption,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServiceDoneSheet(
    itemName: String,
    onDismiss: () -> Unit,
    onSubmit: (cost: Double) -> Unit,
) {
    var cost by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = DarkSurface,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.xxl)
                .padding(bottom = Space.xxxl),
        ) {
            Text(
                text = "Mark $itemName Done",
                color = OnSurface,
                fontSize = TextSize.title,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(Space.xl))

            SheetTextField(
                value = cost,
                onValueChange = { cost = it },
                label = "Cost (\$, optional)",
                placeholder = "e.g. 1500",
            )
            Spacer(Modifier.height(Space.xxl))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                OutlinedButton(
                    onClick = { onSubmit(0.0) },
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(Radius.sm),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = OnSurface),
                ) {
                    Text("Skip cost", fontSize = TextSize.body)
                }
                Button(
                    onClick = { onSubmit(cost.toDoubleOrNull() ?: 0.0) },
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(Radius.sm),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GoldAccent,
                        contentColor = DarkBackground,
                    ),
                    enabled = cost.toDoubleOrNull() != null && cost.toDoubleOrNull()!! > 0,
                ) {
                    Text("Save", fontSize = TextSize.body, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FuelLogSheet(
    currentOdometer: Int,
    onDismiss: () -> Unit,
    onSubmit: (litres: Double, cost: Double, odometer: Int) -> Unit,
) {
    var litres by remember { mutableStateOf("") }
    var cost by remember { mutableStateOf("") }
    var odo by remember { mutableStateOf(if (currentOdometer > 0) currentOdometer.toString() else "") }

    val sheetState = rememberModalBottomSheetState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = DarkSurface,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.xxl)
                .padding(bottom = Space.xxxl),
        ) {
            Text(
                text = "Log Fuel",
                color = OnSurface,
                fontSize = TextSize.title,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(Space.xl))

            SheetTextField(
                value = litres,
                onValueChange = { litres = it },
                label = "Litres",
                placeholder = "e.g. 12.5",
            )
            Spacer(Modifier.height(Space.m))

            SheetTextField(
                value = cost,
                onValueChange = { cost = it },
                label = "Cost (\$)",
                placeholder = "e.g. 1250",
            )
            Spacer(Modifier.height(Space.m))

            SheetTextField(
                value = odo,
                onValueChange = { odo = it },
                label = "Odometer (km)",
                placeholder = "e.g. 5420",
            )
            Spacer(Modifier.height(Space.xxl))

            Button(
                onClick = {
                    val l = litres.toDoubleOrNull() ?: return@Button
                    val c = cost.toDoubleOrNull() ?: return@Button
                    val o = odo.toIntOrNull() ?: return@Button
                    onSubmit(l, c, o)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(Radius.sm),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GoldAccent,
                    contentColor = DarkBackground,
                ),
                enabled = litres.toDoubleOrNull() != null
                    && cost.toDoubleOrNull() != null
                    && odo.toIntOrNull() != null,
            ) {
                Text("Save", fontSize = TextSize.bodyLarge, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun SheetTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
) {
    Column {
        Text(
            text = label,
            color = OnSurface.copy(alpha = 0.6f),
            fontSize = TextSize.small,
        )
        Spacer(Modifier.height(Space.xxs))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = {
                Text(placeholder, color = OnSurfaceDim.copy(alpha = 0.4f))
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            shape = RoundedCornerShape(Radius.sm),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = OnSurface,
                unfocusedTextColor = OnSurface,
                focusedBorderColor = GoldAccent,
                unfocusedBorderColor = OnSurfaceDim.copy(alpha = 0.3f),
                cursorColor = GoldAccent,
            ),
        )
    }
}
