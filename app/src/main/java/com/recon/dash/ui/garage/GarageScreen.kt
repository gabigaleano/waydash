package com.recon.dash.ui.garage

import com.recon.dash.R
import androidx.compose.ui.res.stringResource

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
            estimatedOdometer = odometer.estimateKm(),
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
                text = stringResource(R.string.garage_title),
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
                    contentDescription = stringResource(R.string.garage_close),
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
            var editOdometer by remember { mutableStateOf(false) }
            OdometerCard(odometer, onClick = { editOdometer = true })
            if (editOdometer) {
                OdometerSheet(
                    estimatedKm = odometer.estimateKm(),
                    onDismiss = { editOdometer = false },
                    onSubmit = { km -> viewModel.setOdometerReading(km); editOdometer = false },
                )
            }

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
                text = stringResource(R.string.garage_service_tracker),
                color = OnSurface.copy(alpha = 0.5f),
                fontSize = TextSize.small,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(Space.s))

            var serviceSheetItem by remember { mutableStateOf<ServiceDisplayItem?>(null) }

            serviceSheetItem?.let { item ->
                ServiceDoneSheet(
                    itemName = serviceItemName(item.item.name),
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
                            text = stringResource(R.string.garage_loading_services),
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

/** Default service items are stored with English names; show them translated, rider-made ones as typed. */
@Composable
private fun serviceItemName(name: String): String = when (name) {
    "Engine oil" -> stringResource(R.string.garage_item_engine_oil)
    "Oil filter" -> stringResource(R.string.garage_item_oil_filter)
    "Air filter" -> stringResource(R.string.garage_item_air_filter)
    "Chain lube" -> stringResource(R.string.garage_item_chain_lube)
    "Brake pads inspect" -> stringResource(R.string.garage_item_brake_pads)
    "Tyre inspect" -> stringResource(R.string.garage_item_tyre)
    else -> name
}

@Composable
private fun OdometerCard(odometer: com.recon.dash.data.OdometerState, onClick: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Card(
        onClick = onClick,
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
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.garage_odometer),
                    color = OnSurface.copy(alpha = 0.5f),
                    fontSize = TextSize.caption,
                )
                Text(
                    text = when {
                        !odometer.isSet -> stringResource(R.string.garage_odometer_not_set)
                        // Right after a reading it is the bike's own number; from then on, an estimate.
                        odometer.metersSince == 0.0 -> "%,d km".format(odometer.readingKm)
                        else -> "≈ %,d km".format(odometer.estimateKm())
                    },
                    color = OnSurface,
                    fontSize = TextSize.display,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = when {
                        !odometer.isSet -> stringResource(R.string.garage_odometer_enter)
                        odometer.readingAtMs == 0L ->
                            stringResource(R.string.garage_odometer_reading, "%,d".format(odometer.readingKm))
                        else -> stringResource(
                            R.string.garage_odometer_reading_on,
                            "%,d".format(odometer.readingKm),
                            android.text.format.DateUtils.formatDateTime(
                                context, odometer.readingAtMs,
                                android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_ABBREV_MONTH,
                            ),
                        )
                    },
                    color = OnSurfaceDim,
                    fontSize = TextSize.caption,
                )
            }
            Icon(
                imageVector = Icons.Rounded.Edit,
                contentDescription = stringResource(R.string.garage_odometer_edit),
                tint = OnSurfaceDim,
                modifier = Modifier.size(20.dp),
            )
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
                text = stringResource(R.string.garage_fuel),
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
                        text = stringResource(R.string.garage_avg_mileage),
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
                        text = stringResource(R.string.garage_last_30_days),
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
                    contentPadding = PaddingValues(horizontal = Space.s),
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
                    Text(stringResource(R.string.garage_log_fuel), fontSize = TextSize.small, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onFindFuel,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = Space.s),
                    shape = RoundedCornerShape(Radius.sm),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = OnSurface),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NearMe,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(Space.xs))
                    Text(stringResource(R.string.garage_find_fuel), fontSize = TextSize.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                    text = stringResource(R.string.garage_nearby_stations),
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
                        contentDescription = stringResource(R.string.garage_dismiss),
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
        ServiceStatus.OK -> stringResource(R.string.garage_km_remaining, displayItem.remainingKm)
        ServiceStatus.DUE_SOON -> stringResource(R.string.garage_km_remaining, displayItem.remainingKm)
        ServiceStatus.OVERDUE -> stringResource(R.string.garage_overdue_by, -displayItem.remainingKm)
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
                text = serviceItemName(displayItem.item.name),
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
                text = stringResource(R.string.garage_mark_done),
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
                text = stringResource(R.string.garage_mark_item_done, itemName),
                color = OnSurface,
                fontSize = TextSize.title,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(Space.xl))

            SheetTextField(
                value = cost,
                onValueChange = { cost = it },
                label = stringResource(R.string.garage_cost_optional),
                placeholder = stringResource(R.string.garage_cost_example_service),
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
                    Text(stringResource(R.string.garage_skip_cost), fontSize = TextSize.body)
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
                    Text(stringResource(R.string.garage_save), fontSize = TextSize.body, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** Enter the number shown on the dash; the estimate goes on from it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OdometerSheet(estimatedKm: Int, onDismiss: () -> Unit, onSubmit: (km: Int) -> Unit) {
    var text by remember { mutableStateOf("") }
    val km = text.toIntOrNull()?.takeIf { it > 0 }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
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
                text = stringResource(R.string.garage_odometer_edit),
                color = OnSurface,
                fontSize = TextSize.title,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(Space.s))
            Text(stringResource(R.string.garage_odometer_hint), color = OnSurfaceDim, fontSize = TextSize.small)
            Spacer(Modifier.height(Space.xl))
            SheetTextField(
                value = text,
                onValueChange = { text = it },
                label = stringResource(R.string.garage_odometer_km),
                placeholder = odometerPlaceholder(estimatedKm),
            )
            Spacer(Modifier.height(Space.xxl))
            Button(
                onClick = { km?.let(onSubmit) },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(Radius.sm),
                colors = ButtonDefaults.buttonColors(containerColor = GoldAccent, contentColor = DarkBackground),
                enabled = km != null,
            ) {
                Text(stringResource(R.string.garage_save), fontSize = TextSize.bodyLarge, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** The estimate is only a hint: prefilled, saving untouched would pass it off as a real reading. */
@Composable
private fun odometerPlaceholder(estimatedKm: Int): String =
    if (estimatedKm > 0) "≈ $estimatedKm" else stringResource(R.string.garage_odometer_example)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FuelLogSheet(
    estimatedOdometer: Int,
    onDismiss: () -> Unit,
    onSubmit: (litres: Double, cost: Double, odometer: Int) -> Unit,
) {
    var litres by remember { mutableStateOf("") }
    var cost by remember { mutableStateOf("") }
    var odo by remember { mutableStateOf("") }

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
                text = stringResource(R.string.garage_log_fuel_title),
                color = OnSurface,
                fontSize = TextSize.title,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(Space.xl))

            SheetTextField(
                value = litres,
                onValueChange = { litres = it },
                label = stringResource(R.string.garage_litres),
                placeholder = stringResource(R.string.garage_litres_example),
            )
            Spacer(Modifier.height(Space.m))

            SheetTextField(
                value = cost,
                onValueChange = { cost = it },
                label = stringResource(R.string.garage_cost),
                placeholder = stringResource(R.string.garage_cost_example_fuel),
            )
            Spacer(Modifier.height(Space.m))

            SheetTextField(
                value = odo,
                onValueChange = { odo = it },
                label = stringResource(R.string.garage_odometer_km),
                placeholder = odometerPlaceholder(estimatedOdometer),
            )
            Spacer(Modifier.height(Space.xxl))

            Button(
                onClick = {
                    val l = litres.toDoubleOrNull() ?: return@Button
                    val c = cost.toDoubleOrNull() ?: return@Button
                    val o = odo.toIntOrNull()?.takeIf { it > 0 } ?: return@Button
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
                    && (odo.toIntOrNull() ?: 0) > 0,
            ) {
                Text(stringResource(R.string.garage_save), fontSize = TextSize.bodyLarge, fontWeight = FontWeight.SemiBold)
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
