package com.valhalla.valhalla

import com.valhalla.valhalla.http.ValhallaHttpClient

/**
 * JNI binding to the Valhalla routing engine (libvalhalla-wrapper.so, Valhalla 3.9.2).
 *
 * The prebuilt .so comes from Rallista/valhalla-mobile 0.6.6 (MIT). Its native symbols
 * (`Java_com_valhalla_valhalla_ValhallaKotlin_*`) bind by this exact package + class name and by
 * these method names, so none of them may change. Requests and answers are UTF-8 bytes: JNI
 * strings are Modified UTF-8, which breaks on characters outside the BMP.
 *
 * Use it through [ValhallaActor], which owns the native handle and serialises calls.
 */
class ValhallaKotlin {
    /** Builds a native actor from the config at [configPath]; 0 when it could not be allocated. */
    external fun createActor(configPath: String, httpClient: ValhallaHttpClient?): Long

    /** Frees a handle from [createActor]. 0 is a no-op. */
    external fun deleteActor(handle: Long)

    external fun route(handle: Long, request: ByteArray): ByteArray

    external fun traceRoute(handle: Long, request: ByteArray): ByteArray

    external fun traceAttributes(handle: Long, request: ByteArray): ByteArray

    external fun height(handle: Long, request: ByteArray): ByteArray

    external fun matrix(handle: Long, request: ByteArray): ByteArray

    companion object {
        init {
            System.loadLibrary("valhalla-wrapper")
        }
    }
}
