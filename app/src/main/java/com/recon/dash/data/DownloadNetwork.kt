package com.recon.dash.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/** The phone's internet connection, to know what the maps are downloaded on. The bike's WiFi has none and never counts. */
@Singleton
open class DownloadNetwork @Inject constructor(@ApplicationContext private val context: Context) {
    /** [metered]: mobile data, or the WiFi another phone shares. */
    data class Link(val network: Network?, val metered: Boolean)

    private val manager get() = context.getSystemService(ConnectivityManager::class.java)

    /** Null without internet. */
    open fun now(): Link? = manager.activeNetwork?.let { link(it, manager.getNetworkCapabilities(it)) }

    open fun changes(): Flow<Link?> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { trySend(link(network, caps)) }
            override fun onLost(network: Network) { trySend(null) }
        }
        trySend(now())
        manager.registerDefaultNetworkCallback(callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.conflate().distinctUntilChanged()

    /** On [link] itself: a WiFi that drops ends the download instead of letting it go on over mobile data. */
    open fun open(link: Link, url: URL): HttpURLConnection =
        (link.network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection

    private fun link(network: Network, caps: NetworkCapabilities?): Link? = caps
        ?.takeIf { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) }
        ?.let { Link(network, metered = !it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) }
}
