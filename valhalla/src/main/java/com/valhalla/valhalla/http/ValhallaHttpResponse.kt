package com.valhalla.valhalla.http

/**
 * A tile-server answer for the native tile getter. The .so looks this class and its fields up by
 * name (JNI), so the package, class and field names must stay exactly as they are.
 */
class ValhallaHttpResponse(
    @JvmField val success: Boolean,
    @JvmField val httpCode: Int,
    @JvmField val lastModified: Long,
    @JvmField val body: ByteArray?,
) {
    companion object {
        fun failure(httpCode: Int = 0): ValhallaHttpResponse =
            ValhallaHttpResponse(success = false, httpCode = httpCode, lastModified = 0, body = null)
    }
}
