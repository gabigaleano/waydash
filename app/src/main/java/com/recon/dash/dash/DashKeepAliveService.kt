package com.recon.dash.dash

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.recon.dash.ui.MainActivity
import com.recon.dash.R
import com.recon.dash.util.DebugLog

/**
 * Foreground service that keeps OpenDash streaming to the dash while the
 * phone screen is OFF — the whole reason this app exists.
 *
 * It does NOT own the streaming pipeline (that stays in DashViewModel, which
 * survives Activity onStop). Its job is purely to stop Android from freezing
 * the process:
 *   • PARTIAL_WAKE_LOCK  — CPU keeps running the 4 Hz encoder/RTP loop with
 *     the screen off (otherwise Doze suspends the coroutine → dash times out).
 *   • WifiLock (LOW_LATENCY / HIGH_PERF) — stops WiFi power-save from tearing
 *     down the WifiNetworkSpecifier link to the Tripper hotspot.
 *   • Ongoing notification — required for a foreground service; also lets the
 *     rider re-open the app.
 */
class DashKeepAliveService : Service() {
    companion object {
        private const val TAG          = "DashKeepAlive"
        private const val CHANNEL_ID   = "opendash_dash"
        private const val NOTIF_ID     = 4701
        const val ACTION_START = "com.recon.dash.DASH_START"
        const val ACTION_STOP  = "com.recon.dash.DASH_STOP"

        /**
         * The service (wakelock + foreground `location` type) keeps GPS alive with the screen off.
         * It is needed by TWO independent things: the dash stream AND active navigation. Previously
         * only the dash started/stopped it, so when the dash link flapped the service died and GPS
         * froze mid-ride even though nav still needed it. We track WHO needs it and only stop when
         * NOBODY does. [KeepAliveReasons] holds the pure decision so it's unit-testable.
         */
        private val reasons = KeepAliveReasons()

        fun startFor(context: Context, reason: String) {
            val wasIdle = !reasons.anyActive()
            reasons.add(reason)
            if (wasIdle) {
                val i = Intent(context, DashKeepAliveService::class.java).setAction(ACTION_START)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
                else context.startService(i)
            }
        }

        /** Release one reason; only actually stops the service when no reason remains. */
        fun stopFor(context: Context, reason: String) {
            reasons.remove(reason)
            if (!reasons.anyActive()) {
                context.startService(
                    Intent(context, DashKeepAliveService::class.java).setAction(ACTION_STOP)
                )
            }
        }

        /** The wake lock lapses on its own after this unless the watchdog renews it. */
        private const val WAKE_LOCK_TIMEOUT_MS = 10 * 60_000L
        private const val WATCHDOG_MS = 5 * 60_000L

        const val REASON_DASH = "dash"
        const val REASON_NAV  = "nav"
        const val REASON_RIDE = "ride"
        const val REASON_SEARCH = "search"

        // Back-compat shims (dash side still calls these).
        fun start(context: Context) = startFor(context, REASON_DASH)
        fun stop(context: Context)  = stopFor(context, REASON_DASH)
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when {
            intent?.action == ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            // Restarted by Android after the process was killed: the reasons died with it, so
            // nothing needs the locks any more. Holding them would drain the battery for nothing.
            intent == null && !reasons.anyActive() -> {
                DebugLog.w(TAG) { "Sticky restart with no reason: stopping" }
                stopSelf(); return START_NOT_STICKY
            }
            else -> startForegroundLocks()
        }
        // START_STICKY: if the OS kills us under memory pressure, restart so the
        // ride keeps streaming.
        return START_STICKY
    }

    private fun startForegroundLocks() {
        createChannel()
        // The LOCATION type is what lets GPS keep updating with the screen off —
        // without it Android 14+ freezes location for backgrounded apps and the
        // rider marker sticks at its first fix.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID, buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } else {
            startForeground(NOTIF_ID, buildNotification())
        }
        acquireLocks()
        watchdog.removeCallbacks(check)
        watchdog.postDelayed(check, WATCHDOG_MS)
        DebugLog.i(TAG) { "Foreground service up — wake+wifi locks held" }
    }

    /**
     * Safety net: the wake lock expires on its own after [WAKE_LOCK_TIMEOUT_MS] and is renewed here
     * while something still needs it; if nothing does (a missed stopFor), the service stops itself.
     */
    private val watchdog = android.os.Handler(android.os.Looper.getMainLooper())
    private val check = object : Runnable {
        override fun run() {
            if (!reasons.anyActive()) {
                DebugLog.w(TAG) { "Watchdog: no reason left, stopping" }
                stopSelf()
                return
            }
            runCatching { wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS) }
            watchdog.postDelayed(this, WATCHDOG_MS)
        }
    }

    private fun acquireLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "opendash:dash").apply {
            setReferenceCounted(false)
            acquire(WAKE_LOCK_TIMEOUT_MS)
        }

        // HIGH_PERF keeps the link awake (prevents WiFi power-save from dropping the
        // WifiNetworkSpecifier connection) at lower power than LOW_LATENCY. 4 fps /
        // ~200 kbps doesn't need low-latency mode's extra power draw.
        @Suppress("DEPRECATION")
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "opendash:dash").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseLocks() {
        watchdog.removeCallbacks(check)
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wakeLock = null
        wifiLock = null
    }

    override fun onDestroy() {
        releaseLocks()
        DebugLog.i(TAG) { "Foreground service stopped — locks released" }
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, getString(R.string.notif_streaming_channel), NotificationManager.IMPORTANCE_LOW
                ).apply { description = getString(R.string.notif_streaming_channel_desc) }
            )
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL_ID)
        else
            @Suppress("DEPRECATION") Notification.Builder(this)

        return builder
            .setContentTitle(getString(R.string.notif_running_title))
            .setContentText(getString(R.string.notif_running_text))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }
}
