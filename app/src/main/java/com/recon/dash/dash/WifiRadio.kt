package com.recon.dash.dash

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import com.recon.dash.R
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The phone's WiFi switch. Some phones turn it off by themselves when no known network is around
 * (Samsung's "Intelligent Wi-Fi"), and apps can't turn it on: all we can do is tell the rider.
 */
object WifiRadio {
    private const val TAG = "WifiRadio"
    private const val CHANNEL_ID = "dash_alerts"
    private const val NOTIF_ID = 4702

    /** Emits the current state at once, then every change. */
    fun enabled(context: Context): Flow<Boolean> = callbackFlow {
        val app = context.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)) {
                    WifiManager.WIFI_STATE_ENABLED -> trySend(true)
                    WifiManager.WIFI_STATE_DISABLED -> trySend(false)
                }
            }
        }
        trySend((app.getSystemService(Context.WIFI_SERVICE) as WifiManager).isWifiEnabled)
        app.registerReceiver(receiver, IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION))
        awaitClose { app.unregisterReceiver(receiver) }
    }.distinctUntilChanged()

    /** The system's WiFi switch: a small panel over the app where available. */
    fun settingsIntent(): Intent =
        Intent(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_WIFI
            else Settings.ACTION_WIFI_SETTINGS,
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun showOffNotice(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.notif_dash_alerts), NotificationManager.IMPORTANCE_HIGH),
            )
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(context)
        }
        val tap = PendingIntent.getActivity(context, 1, settingsIntent(), PendingIntent.FLAG_IMMUTABLE)
        runCatching {
            nm.notify(
                NOTIF_ID,
                builder
                    .setContentTitle(context.getString(R.string.notif_wifi_off_title))
                    .setContentText(context.getString(R.string.notif_wifi_off_text))
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentIntent(tap)
                    .setOnlyAlertOnce(true)
                    .build(),
            )
        }.onFailure { DebugLog.w(TAG) { "WiFi notice not shown: ${it.message}" } }
    }

    fun hideOffNotice(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
    }
}
