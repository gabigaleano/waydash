package com.recon.dash.ui.nav

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.GpsNotFixed
import androidx.compose.material.icons.rounded.GpsOff
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.recon.dash.R
import com.recon.dash.ui.common.NoticeBar
import com.recon.dash.ui.common.NoticeKind

/** How the route stands, for the notice about it. */
enum class RouteTrouble {
    NONE,
    /** Nothing to route from yet. */
    WAITING_GPS,
    /** There is no route at all. */
    NO_ROUTE,
    /** A new one could not be worked out: the one before is still followed. */
    OLD_ROUTE,
}

/** What can be wrong while riding, the most pressing first. */
enum class NavNotice { WAITING_GPS, NO_ROUTE, GPS_LOST, OLD_ROUTE, WIFI_OFF, DASH_BUSY, DASH_SILENT, DASH_LOST, GPS_WEAK, BATTERY_SAVER }

/** The ones to show, at most [room]. Of the dash only one: the cause, rather than what comes of it. */
fun noticesToShow(
    route: RouteTrouble = RouteTrouble.NONE, gps: GpsSignal = GpsSignal.OK, wifiOff: Boolean = false,
    dashBusy: Boolean = false, dashSilent: Boolean = false, dashLost: Boolean = false, batterySaver: Boolean = false,
    room: Int = 2,
): List<NavNotice> = listOfNotNull(
    when (route) {
        RouteTrouble.NONE -> null
        RouteTrouble.WAITING_GPS -> NavNotice.WAITING_GPS
        RouteTrouble.NO_ROUTE -> NavNotice.NO_ROUTE
        RouteTrouble.OLD_ROUTE -> NavNotice.OLD_ROUTE
    },
    when (gps.takeIf { route != RouteTrouble.WAITING_GPS }) {
        GpsSignal.LOST -> NavNotice.GPS_LOST
        GpsSignal.WEAK -> NavNotice.GPS_WEAK
        else -> null
    },
    when {
        wifiOff -> NavNotice.WIFI_OFF
        dashBusy -> NavNotice.DASH_BUSY
        dashSilent -> NavNotice.DASH_SILENT
        dashLost -> NavNotice.DASH_LOST
        else -> null
    },
    NavNotice.BATTERY_SAVER.takeIf { batterySaver },
).sorted().take(room)

val NavNotice.isDash: Boolean
    get() = this == NavNotice.WIFI_OFF || this == NavNotice.DASH_BUSY || this == NavNotice.DASH_SILENT || this == NavNotice.DASH_LOST

@Composable
internal fun NavNoticeBar(
    notice: NavNotice, hasStops: Boolean, onRetry: () -> Unit, onTurnWifiOn: () -> Unit, onReconnect: () -> Unit,
) {
    val retry = stringResource(R.string.common_retry)
    when (notice) {
        NavNotice.WAITING_GPS -> NoticeBar(
            stringResource(R.string.nav_notice_waiting), kind = NoticeKind.INFO, icon = Icons.Rounded.GpsNotFixed,
            detail = stringResource(R.string.nav_notice_waiting_detail),
        )
        NavNotice.NO_ROUTE -> NoticeBar(
            stringResource(R.string.nav_route_unavailable), kind = NoticeKind.ERROR, icon = Icons.Rounded.WarningAmber,
            detail = stringResource(if (hasStops) R.string.nav_notice_no_route_stops else R.string.nav_notice_no_route),
            action = retry, onAction = onRetry,
        )
        NavNotice.OLD_ROUTE -> NoticeBar(
            stringResource(if (hasStops) R.string.nav_notice_old_route_stops else R.string.nav_notice_old_route),
            icon = Icons.Rounded.WarningAmber, detail = stringResource(R.string.nav_notice_old_route_detail),
            action = retry, onAction = onRetry,
        )
        NavNotice.GPS_LOST -> NoticeBar(
            stringResource(R.string.nav_notice_gps_lost), icon = Icons.Rounded.GpsOff,
            detail = stringResource(R.string.nav_notice_gps_detail),
        )
        NavNotice.GPS_WEAK -> NoticeBar(
            stringResource(R.string.nav_notice_gps_weak), icon = Icons.Rounded.GpsNotFixed,
            detail = stringResource(R.string.nav_notice_gps_detail),
        )
        NavNotice.WIFI_OFF -> NoticeBar(
            stringResource(R.string.nav_notice_wifi), icon = Icons.Rounded.WifiOff,
            detail = stringResource(R.string.nav_notice_wifi_detail),
            action = stringResource(R.string.nav_notice_wifi_action), onAction = onTurnWifiOn,
        )
        NavNotice.DASH_BUSY -> NoticeBar(
            stringResource(R.string.nav_close_re_app), icon = Icons.Rounded.Speed,
            detail = stringResource(R.string.nav_notice_dash_busy_detail),
        )
        NavNotice.DASH_SILENT -> NoticeBar(
            stringResource(R.string.nav_notice_dash_silent), icon = Icons.Rounded.Speed,
            detail = stringResource(R.string.nav_notice_dash_silent_detail),
        )
        NavNotice.DASH_LOST -> NoticeBar(
            stringResource(R.string.nav_dash_not_connected), icon = Icons.Rounded.Speed,
            detail = stringResource(R.string.nav_notice_dash_lost_detail),
            action = stringResource(R.string.nav_notice_dash_lost_action), onAction = onReconnect,
        )
        NavNotice.BATTERY_SAVER -> NoticeBar(
            stringResource(R.string.nav_notice_battery), icon = Icons.Rounded.BatterySaver,
            detail = stringResource(R.string.nav_notice_battery_detail),
        )
    }
}
