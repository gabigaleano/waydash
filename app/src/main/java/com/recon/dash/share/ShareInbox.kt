package com.recon.dash.share

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Hands a location shared into the app (ACTION_SEND / ACTION_VIEW) from MainActivity to the
 * Compose navigation, which resolves it and opens the route preview.
 */
object ShareInbox {
    private val _pending = MutableStateFlow<String?>(null)
    val pending = _pending.asStateFlow()

    /** Extract the shared text/URI from [intent]; true if it carried one. */
    fun offer(intent: Intent?): Boolean {
        intent ?: return false
        val payload = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                intent.getStringExtra(Intent.EXTRA_SUBJECT),
                intent.getStringExtra(Intent.EXTRA_TEXT),
            ).joinToString("\n").takeIf { it.isNotBlank() }
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return false
        _pending.value = payload
        return true
    }

    fun consume() { _pending.value = null }
}
