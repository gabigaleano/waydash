package com.recon.dash.ui.settings

import com.recon.dash.ui.common.AppDialog
import com.recon.dash.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.recon.dash.ui.theme.TextSize
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.Radius
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recon.dash.ui.DashPairingCard
import com.recon.dash.ui.permissions.permissionItems
import com.recon.dash.ui.permissions.rememberGrantedPermissions
import com.recon.dash.ui.riderLabel
import com.recon.dash.data.FavoriteSlot
import com.recon.dash.data.presetName
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.Error
import com.recon.dash.ui.theme.DarkSurface
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.OnSurfaceDim
import com.recon.dash.update.UpdateState

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onBikeTap: () -> Unit = {},
    onRegionTap: () -> Unit = {},
    onManagePlacesTap: () -> Unit = {},
    onPermissionsTap: () -> Unit = {},
    onAboutTap: () -> Unit = {},
    dashViewModel: com.recon.dash.ui.DashViewModel,
    updates: com.recon.dash.ui.update.AppUpdateViewModel,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val ssid by dashViewModel.pairedSsid.collectAsStateWithLifecycle()
    val dashState by dashViewModel.connectionState.collectAsStateWithLifecycle()
    val pendingPairing by dashViewModel.pendingPairingSsid.collectAsStateWithLifecycle()
    val voiceMode by viewModel.voiceMode.collectAsStateWithLifecycle()
    val musicApp by viewModel.musicApp.collectAsStateWithLifecycle()
    val autoConnect by viewModel.autoConnect.collectAsStateWithLifecycle()
    val streetNames by viewModel.streetNames.collectAsStateWithLifecycle()
    val redCameraAlerts by viewModel.redCameraAlerts.collectAsStateWithLifecycle()
    val speedCameraAlerts by viewModel.speedCameraAlerts.collectAsStateWithLifecycle()
    val tripWeather by viewModel.tripWeather.collectAsStateWithLifecycle()
    val tripFuel by viewModel.tripFuel.collectAsStateWithLifecycle()
    val bike by viewModel.bike.collectAsStateWithLifecycle()
    val bikeChosen by viewModel.bikeChosen.collectAsStateWithLifecycle()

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

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.settings_title),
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
                    contentDescription = stringResource(R.string.settings_close),
                    tint = OnSurfaceDim,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Spacer(Modifier.height(Space.xxl))

        SectionHeader(stringResource(R.string.settings_section_bike))
        Spacer(Modifier.height(Space.s))
        SettingsCard {
            val shown = bikeChosen ?: bike
            SettingsRow(
                title = if (bikeChosen == null) stringResource(R.string.settings_bike_choose)
                        else stringResource(R.string.settings_bike_model_color, shown!!.model.name, shown.color.name),
                subtitle = if (bikeChosen == null) stringResource(R.string.settings_bike_needed)
                           else stringResource(R.string.settings_bike_specs, shown!!.model.tankLitres, shown.model.ratedKmPerLitre),
                onClick = onBikeTap,
                highlight = bikeChosen == null,
            )
        }

        Spacer(Modifier.height(Space.xl))

        // -- Home Screen --
        SectionHeader(stringResource(R.string.settings_section_home))
        Spacer(Modifier.height(Space.s))
        SettingsCard {
            SettingsRow(
                title = stringResource(R.string.settings_music_app),
                subtitle = when {
                    musicApp.contains("spotify") -> "Spotify"
                    musicApp.contains("youtube.music") -> stringResource(R.string.settings_music_ytmusic)
                    musicApp.contains("amazon.mp3") -> "Amazon Music"
                    musicApp.contains("apple") -> "Apple Music"
                    musicApp.isBlank() -> stringResource(R.string.settings_music_auto)
                    else -> musicApp
                },
                onClick = { viewModel.cycleMusicApp() },
            )
        }

        Spacer(Modifier.height(Space.m))

        SettingsCard {
            SettingsRow(
                title = stringResource(R.string.settings_places_title),
                subtitle = stringResource(R.string.settings_places_subtitle),
                onClick = onManagePlacesTap,
            )
        }

        Spacer(Modifier.height(Space.xl))

        // -- Dash Connection --
        SectionHeader(stringResource(R.string.settings_section_dash))
        Spacer(Modifier.height(Space.s))
        val heldByOtherApp by com.recon.dash.dash.DashConnectionState.heldByOtherApp.collectAsStateWithLifecycle()
        val notAnswering by com.recon.dash.dash.DashConnectionState.notAnswering.collectAsStateWithLifecycle()
        val wifiOff by dashViewModel.wifiOff.collectAsStateWithLifecycle()
        val wifiContext = androidx.compose.ui.platform.LocalContext.current
        val (stateLabel, stateColor) = when {
            wifiOff -> stringResource(R.string.settings_wifi_off) to Error
            heldByOtherApp -> stringResource(R.string.settings_other_app) to Error
            notAnswering -> stringResource(R.string.dash_not_answering) to Error
            else -> dashState.riderLabel()
        }
        val idle = dashState == com.recon.dash.dash.DashState.IDLE || dashState == com.recon.dash.dash.DashState.ERROR
        SettingsCard {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.ml),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(if (ssid.isBlank()) stringResource(R.string.settings_not_paired) else stringResource(R.string.settings_paired_with, ssid), color = OnSurface, fontSize = TextSize.bodyLarge)
                    Text(stateLabel, color = stateColor, fontSize = TextSize.small)
                }
                TextButton(onClick = {
                    when {
                        !idle -> dashViewModel.disconnectByRider()
                        wifiOff -> runCatching { wifiContext.startActivity(com.recon.dash.dash.WifiRadio.settingsIntent()) }
                        else -> dashViewModel.connect()   // unpaired: discovers the dash and asks below
                    }
                }) {
                    Text(
                        when {
                            !idle -> stringResource(R.string.settings_disconnect)
                            wifiOff -> stringResource(R.string.settings_turn_on)
                            ssid.isBlank() -> stringResource(R.string.settings_pair_dash)
                            else -> stringResource(R.string.settings_connect)
                        },
                        color = if (idle) GoldAccent else Error,
                    )
                }
            }
            if (ssid.isBlank() && pendingPairing == null && dashState == com.recon.dash.dash.DashState.CONNECTING) {
                Text(
                    stringResource(R.string.settings_looking_for_dash),
                    color = OnSurface.copy(alpha = 0.5f), fontSize = TextSize.caption,
                    modifier = Modifier.padding(horizontal = Space.l, vertical = Space.xxs),
                )
            }
            var confirmForget by remember { mutableStateOf(false) }
            if (ssid.isNotBlank()) {
                SettingsToggleRow(
                    title = stringResource(R.string.settings_autoconnect_title),
                    subtitle = stringResource(R.string.settings_autoconnect_subtitle),
                    checked = autoConnect,
                    onToggle = { viewModel.toggleAutoConnect() },
                )
                SettingsRow(
                    title = stringResource(R.string.settings_forget_dash),
                    subtitle = stringResource(R.string.settings_forget_dash_subtitle),
                    onClick = { confirmForget = true },
                )
                if (confirmForget) AppDialog(
                    title = stringResource(R.string.settings_forget_dash_title),
                    body = stringResource(R.string.settings_forget_dash_body, ssid),
                    confirm = stringResource(R.string.settings_forget_dash_confirm),
                    dismiss = stringResource(R.string.common_cancel),
                    onConfirm = { confirmForget = false; dashViewModel.forgetDash() },
                    onDismiss = { confirmForget = false },
                    danger = true,
                )
            }
        }
        pendingPairing?.let { found ->
            Spacer(Modifier.height(Space.s))
            DashPairingCard(found, onPair = { dashViewModel.confirmPairing() }, onCancel = { dashViewModel.rejectPairing() })
        }

        Spacer(Modifier.height(Space.xl))

        SectionHeader(stringResource(R.string.settings_section_on_dash))
        Spacer(Modifier.height(Space.s))
        SettingsCard {
            SongSettings(viewModel)
            CallSettings()
        }

        Spacer(Modifier.height(Space.xl))

        SectionHeader(stringResource(R.string.settings_section_voice))
        Spacer(Modifier.height(Space.s))
        SettingsCard {
            SettingsRow(
                title = stringResource(R.string.settings_voice_mode),
                subtitle = when (voiceMode) {
                    "OFF" -> stringResource(R.string.settings_voice_silent)
                    "CHIME" -> stringResource(R.string.settings_voice_chime)
                    "FULL" -> stringResource(R.string.settings_voice_full)
                    else -> voiceMode
                },
                onClick = { viewModel.cycleVoiceMode() },
            )
            // Only the spoken directions use it (Voz completa).
            if (voiceMode == "FULL") {
                SettingsToggleRow(
                    title = stringResource(R.string.settings_street_names),
                    subtitle = stringResource(if (streetNames) R.string.settings_street_names_on else R.string.settings_street_names_off),
                    checked = streetNames,
                    onToggle = { viewModel.toggleStreetNames() },
                )
            }
        }

        Spacer(Modifier.height(Space.xl))

        // -- Route preview --
        SectionHeader(stringResource(R.string.settings_section_trip))
        Spacer(Modifier.height(Space.s))
        SettingsCard {
            SettingsToggleRow(
                title = stringResource(R.string.weather_title),
                subtitle = stringResource(R.string.settings_trip_weather_subtitle),
                checked = tripWeather,
                onToggle = { viewModel.toggleTripWeather() },
            )
            SettingsToggleRow(
                title = stringResource(R.string.route_fuel_title),
                subtitle = stringResource(R.string.settings_trip_fuel_subtitle),
                checked = tripFuel,
                onToggle = { viewModel.toggleTripFuel() },
            )
        }

        Spacer(Modifier.height(Space.xl))

        // -- Riding --
        SectionHeader(stringResource(R.string.settings_section_riding))
        Spacer(Modifier.height(Space.s))
        SettingsCard {
            SettingsToggleRow(
                title = stringResource(R.string.settings_red_camera_alerts),
                subtitle = stringResource(R.string.settings_camera_alerts_subtitle),
                checked = redCameraAlerts,
                onToggle = { viewModel.toggleRedCameraAlerts() },
            )
            SettingsToggleRow(
                title = stringResource(R.string.settings_speed_camera_alerts),
                subtitle = stringResource(R.string.settings_camera_alerts_subtitle),
                checked = speedCameraAlerts,
                onToggle = { viewModel.toggleSpeedCameraAlerts() },
            )
        }

        Spacer(Modifier.height(Space.xl))

        if (android.os.Build.VERSION.SDK_INT >= 33) {
            SectionHeader(stringResource(R.string.settings_section_language))
            Spacer(Modifier.height(Space.s))
            SettingsCard { LanguageRow() }
            Spacer(Modifier.height(Space.xl))
        }

        SectionHeader(stringResource(R.string.perm_section))
        Spacer(Modifier.height(Space.s))
        PermissionsRow(onPermissionsTap)

        Spacer(Modifier.height(Space.xl))

        SectionHeader(stringResource(R.string.settings_section_data))
        Spacer(Modifier.height(Space.s))
        SettingsCard {
            SettingsRow(
                title = stringResource(R.string.settings_routing_graph),
                subtitle = if (viewModel.hasGraph) stringResource(R.string.settings_installed) else stringResource(R.string.settings_not_downloaded),
                onClick = onRegionTap,
            )
            SettingsRow(
                title = stringResource(R.string.settings_tile_cache),
                subtitle = viewModel.tileCacheSize,
            )
        }

        Spacer(Modifier.height(Space.xl))

        val update by updates.state.collectAsStateWithLifecycle()
        SettingsCard {
            VersionRow(update, onTap = updates::onVersionTap, onUpdate = updates::updateNow)
            SettingsRow(
                title = stringResource(R.string.settings_section_about),
                subtitle = stringResource(R.string.about_row_detail),
                onClick = onAboutTap,
            )
        }

        Spacer(Modifier.height(Space.xxxl))
    }
}

/** Says which permissions are missing, if any, and opens the list. */
@Composable
internal fun PermissionsRow(onTap: () -> Unit) {
    val missing = permissionItems(rememberGrantedPermissions()).filter { !it.granted }
    SettingsCard {
        SettingsRow(
            title = if (missing.isEmpty()) stringResource(R.string.perm_row_all)
                    else pluralStringResource(R.plurals.perm_row_missing, missing.size, missing.size),
            subtitle = if (missing.isEmpty()) stringResource(R.string.perm_row_all_detail) else missing.joinToString { it.title },
            onClick = onTap,
            highlight = missing.isNotEmpty(),
        )
    }
}

/** The installed version; with a newer one, a button to update as for the maps. The row itself shows what it brings. */
@Composable
internal fun VersionRow(update: UpdateState, onTap: () -> Unit, onUpdate: () -> Unit) {
    val found = update as? UpdateState.Found
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onTap).padding(end = if (found != null) Space.s else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(horizontal = Space.l, vertical = Space.ml)) {
            Text(
                stringResource(R.string.settings_about_version, stringResource(R.string.app_name), com.recon.dash.BuildConfig.VERSION_NAME),
                color = OnSurface, fontSize = TextSize.bodyLarge,
            )
            Text(
                text = when (update) {
                    UpdateState.Idle -> stringResource(R.string.update_row_look)
                    UpdateState.Checking -> stringResource(R.string.update_row_checking)
                    UpdateState.UpToDate -> stringResource(R.string.update_row_none)
                    UpdateState.CheckFailed -> stringResource(R.string.update_row_failed)
                    is UpdateState.Found -> stringResource(R.string.update_row_available, update.release.version)
                },
                color = if (found != null) GoldAccent else OnSurface.copy(alpha = 0.45f),
                fontSize = TextSize.small,
            )
        }
        if (found != null) TextButton(onClick = onUpdate) {
            Text(stringResource(R.string.update_install), color = GoldAccent, fontSize = TextSize.small)
        }
    }
}

/** App language (Android 13+ per-app language): tap cycles system -> Español -> English. */
@androidx.annotation.RequiresApi(33)
@Composable
private fun LanguageRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lm = remember { context.getSystemService(android.app.LocaleManager::class.java) }
    var tag by remember { mutableStateOf(lm.applicationLocales.toLanguageTags().substringBefore('-')) }
    // Language names stay in their own language.
    val options = listOf(
        "" to stringResource(R.string.settings_language_system),
        "es" to stringResource(R.string.settings_language_es),
        "en" to stringResource(R.string.settings_language_en),
    )
    SettingsRow(
        title = options.firstOrNull { it.first == tag }?.second ?: options[0].second,
        subtitle = stringResource(R.string.settings_language_subtitle),
        onClick = {
            val next = options[(options.indexOfFirst { it.first == tag }.coerceAtLeast(0) + 1) % options.size].first
            tag = next
            lm.applicationLocales = if (next.isEmpty()) android.os.LocaleList.getEmptyLocaleList()
            else android.os.LocaleList.forLanguageTags(next)
        },
    )
}

private fun slotLabel(slot: FavoriteSlot): String = slot.presetName()

@Composable
internal fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
    subtitleColor: Color = OnSurface.copy(alpha = 0.45f),
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = Space.l, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = OnSurface,
                fontSize = TextSize.bodyLarge,
            )
            Text(
                text = subtitle,
                color = subtitleColor,
                fontSize = TextSize.small,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = { onToggle() },
            colors = SwitchDefaults.colors(
                checkedTrackColor = GoldAccent,
                uncheckedTrackColor = OnSurface.copy(alpha = 0.1f),
            ),
        )
    }
}

@Composable
internal fun SectionHeader(text: String) {
    Text(
        text = text,
        color = OnSurface.copy(alpha = 0.5f),
        fontSize = TextSize.small,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
internal fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.m))
            .background(DarkSurface)
            .padding(vertical = Space.xxs),
        content = content,
    )
}

@Composable
private fun SettingsRow(
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    highlight: Boolean = false,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = Space.l, vertical = Space.ml),
    ) {
        Text(
            text = title,
            color = if (highlight) GoldAccent else OnSurface,
            fontSize = TextSize.bodyLarge,
        )
        Text(
            text = subtitle,
            color = OnSurface.copy(alpha = 0.45f),
            fontSize = TextSize.small,
        )
    }
}
