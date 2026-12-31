package com.recon.dash.calls

import android.Manifest.permission.CALL_PHONE
import android.Manifest.permission.READ_CALL_LOG
import android.Manifest.permission.READ_CONTACTS
import android.Manifest.permission.READ_PHONE_STATE
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.CallLog
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.PhoneLookup
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import com.recon.dash.dash.DashConfig
import com.recon.dash.util.DebugLog
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The phone's calls, for the dash. Off until the rider turns it on in Settings, the only place where
 * its permissions are asked for. Names and numbers go only to the dash: they are neither kept nor
 * written to the log.
 */
class PhoneCalls private constructor(private val app: Context) {

    private val config = DashConfig.get(app)
    private val _enabled = MutableStateFlow(config.dashCalls)
    val enabled = _enabled.asStateFlow()

    fun setEnabled(on: Boolean) {
        config.dashCalls = on
        _enabled.value = on
    }

    fun missingPermissions(): List<String> = PERMISSIONS.filterNot(::has)

    private fun has(permission: String) = app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** The call going on, null without any. Only listens to the phone while somebody collects it. */
    val current: Flow<PhoneCall?> = callbackFlow {
        val tracker = CallTracker()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                @Suppress("DEPRECATION")
                val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)?.takeIf { it.isNotBlank() }
                when (intent.getStringExtra(TelephonyManager.EXTRA_STATE)) {
                    TelephonyManager.EXTRA_STATE_RINGING -> tracker.ringing(number)
                    TelephonyManager.EXTRA_STATE_OFFHOOK -> tracker.lineInUse(number)
                    TelephonyManager.EXTRA_STATE_IDLE -> tracker.free()
                }
                DebugLog.i(TAG) { "Call: ${tracker.call?.state ?: "none"}, number known=${tracker.call?.number != null}" }
                trySend(tracker.call)
            }
        }
        // Connecting to the dash in the middle of a call: Android says so, but not with whom.
        @Suppress("DEPRECATION")
        when (runCatching { app.getSystemService(TelephonyManager::class.java).callState }.getOrNull()) {
            TelephonyManager.CALL_STATE_RINGING -> tracker.ringing(null)
            TelephonyManager.CALL_STATE_OFFHOOK -> tracker.lineInUse(null)
        }
        trySend(tracker.call)
        // Only Android itself can send this one.
        app.registerReceiver(receiver, IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED))
        awaitClose { app.unregisterReceiver(receiver) }
    }.distinctUntilChanged()

    /** The name saved for [number], null without one. Reads the contacts: not for the main thread. */
    fun nameOf(number: String): String? = read(
        READ_CONTACTS, Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
        arrayOf(PhoneLookup.DISPLAY_NAME),
    ) { row -> row.map { it.getString(0) }.firstOrNull() }

    fun contacts(list: CallList): List<Contact> = when (list) {
        CallList.FAVORITES -> read(
            READ_CONTACTS, Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER),
            "${Phone.STARRED}=1", "${Phone.IS_SUPER_PRIMARY} DESC, ${Phone.DISPLAY_NAME}",
        ) { row -> onePerName(row.map { Contact(it.getString(0), it.getString(1).orEmpty()) }) }
        CallList.RECEIVED -> calls("${CallLog.Calls.TYPE}=${CallLog.Calls.INCOMING_TYPE}")
        CallList.MISSED -> calls("${CallLog.Calls.TYPE}=${CallLog.Calls.MISSED_TYPE}")
        CallList.DIALLED -> calls("${CallLog.Calls.TYPE}=${CallLog.Calls.OUTGOING_TYPE}")
        CallList.RECENT -> calls(
            "${CallLog.Calls.TYPE} IN (${CallLog.Calls.INCOMING_TYPE},${CallLog.Calls.OUTGOING_TYPE}," +
                "${CallLog.Calls.MISSED_TYPE},${CallLog.Calls.REJECTED_TYPE})",
        )
    }.orEmpty()

    /** A favourite with several numbers takes one place, with the main number. */
    private fun onePerName(contacts: Sequence<Contact>) = firstPeople(contacts.distinctBy { it.name ?: it.number })

    private fun calls(where: String) = read(
        READ_CALL_LOG, CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER),
        where, "${CallLog.Calls.DATE} DESC",
    ) { row -> firstPeople(row.map { Contact(it.getString(0)?.takeIf(String::isNotBlank), it.getString(1).orEmpty()) }) }
        // The call log keeps the name of the day of the call, or none.
        ?.map { it.copy(name = nameOf(it.number) ?: it.name) }

    /** Missed calls not looked at yet. */
    fun newMissed(): Int = read(
        READ_CALL_LOG, CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls._ID),
        "${CallLog.Calls.TYPE}=${CallLog.Calls.MISSED_TYPE} AND ${CallLog.Calls.NEW}=1",
    ) { it.count() } ?: 0

    private fun <T> read(
        permission: String, from: Uri, columns: Array<String>, where: String? = null, order: String? = null,
        rows: (Sequence<android.database.Cursor>) -> T,
    ): T? {
        if (!has(permission)) return null
        return runCatching {
            app.contentResolver.query(from, columns, where, null, order)?.use { cursor ->
                rows(generateSequence { cursor.takeIf { it.moveToNext() } })
            }
        }.onFailure { DebugLog.w(TAG) { "Not readable: ${it.javaClass.simpleName}" } }.getOrNull()
    }

    private var lastDial = -DIAL_AGAIN_MS

    /** Calls [number] with the phone's own app. The dash may repeat itself: only the first counts. */
    @SuppressLint("MissingPermission")
    fun dial(number: String) {
        val now = SystemClock.elapsedRealtime()
        if (!has(CALL_PHONE) || now - lastDial < DIAL_AGAIN_MS) return
        lastDial = now
        DebugLog.i(TAG) { "Calling the one chosen on the dash" }
        // Unlike opening the dialler, it also works with the screen off and Waydash behind.
        runCatching {
            app.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), Bundle())
        }.onFailure { DebugLog.w(TAG) { "Could not call: ${it.javaClass.simpleName}" } }
    }

    companion object {
        private const val TAG = "PhoneCalls"
        private const val DIAL_AGAIN_MS = 5_000L

        /** The first one is what the rest needs: without it there is nothing to show. */
        val PERMISSIONS = listOf(READ_PHONE_STATE, CALL_PHONE, READ_CALL_LOG, READ_CONTACTS)

        @Volatile private var instance: PhoneCalls? = null
        fun get(context: Context): PhoneCalls = instance ?: synchronized(this) {
            instance ?: PhoneCalls(context.applicationContext).also { instance = it }
        }
    }
}
