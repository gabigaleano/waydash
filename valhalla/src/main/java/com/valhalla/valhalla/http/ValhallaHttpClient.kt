package com.valhalla.valhalla.http

/**
 * The type the native engine calls back into to fetch tiles when a config sets `mjolnir.tile_url`.
 * RutaLink routes offline from a downloaded tar and never sets it (and passes no client), so every
 * fetch reports a failure. Kept because the .so refers to this class and these method signatures.
 */
open class ValhallaHttpClient {
    open fun get(url: String, rangeOffset: Long, rangeSize: Long, acceptGzip: Boolean): ValhallaHttpResponse =
        ValhallaHttpResponse.failure()

    open fun head(url: String, headerMask: Int): ValhallaHttpResponse = ValhallaHttpResponse.failure()
}
