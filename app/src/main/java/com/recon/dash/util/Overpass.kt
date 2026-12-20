package com.recon.dash.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** OpenStreetMap queries on the public Overpass servers, one at a time. */
object Overpass {
    private const val TAG = "Overpass"
    /** Public servers, tried in turn: they are often busy, and then answer with an error. */
    private val SERVERS = listOf(
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
        "https://overpass-api.de/api/interpreter",
    )
    private const val UA = "RutaLink/1.0 (Android; motorcycle-nav)"
    /** Busy servers ask to retry later, waiting longer each time. */
    private val RETRY_WAIT_MS = longArrayOf(0, 10_000, 30_000)
    private val oneAtATime = Mutex()

    /** The JSON answer, or null when every try failed (no internet, servers busy). */
    suspend fun query(q: String): String? = withContext(Dispatchers.IO) {
        for ((round, wait) in RETRY_WAIT_MS.withIndex()) {
            if (wait > 0) delay(wait)
            for (server in SERVERS) {
                oneAtATime.withLock { runCatching { post(server, q) } }
                    .onSuccess { return@withContext it }
                    .onFailure { DebugLog.w(TAG) { "${URL(server).host} (try ${round + 1}): ${it.message}" } }
            }
        }
        null
    }

    private fun post(server: String, q: String): String {
        val conn = (URL(server).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connectTimeout = 10_000
            readTimeout = 70_000
        }
        try {
            conn.outputStream.use { it.write(("data=" + URLEncoder.encode(q, "UTF-8")).toByteArray()) }
            if (conn.responseCode != 200) {
                val why = conn.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                error("HTTP ${conn.responseCode} ${why.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").take(200)}")
            }
            val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            // A busy server may answer 200 with an HTML error page, or with a "remark" and half the data.
            if (!body.trimStart().startsWith("{")) error("not JSON")
            if (Regex("\"remark\"\\s*:\\s*\"runtime error").containsMatchIn(body)) error("query cut short")
            return body
        } finally {
            conn.disconnect()
        }
    }
}
