package com.valhalla.valhalla

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * One native Valhalla engine, built from a config file (see [ValhallaConfig]). Not safe to use
 * from several threads at once, so every call is serialised; holding the lock across the native
 * call also keeps [close] from freeing the engine mid-request. Call [close] to free it.
 *
 * Tiles are read only from the config's `tile_extract` tar: no HTTP tile client is attached, so
 * the app never fetches routing data while riding.
 */
class ValhallaActor(configPath: String) : AutoCloseable {
    private val native = ValhallaKotlin()
    private val lock = Any()

    /** Zero once closed. Guarded by [lock]. */
    private var handle: Long = native.createActor(configPath, null)

    init {
        check(handle != 0L) { "could not allocate the native Valhalla actor" }
    }

    fun route(request: String): String = perform(request, native::route)

    /** Map-matches a GPS trace and returns a route along it. */
    fun traceRoute(request: String): String = perform(request, native::traceRoute)

    /** Map-matches a GPS trace and returns the attributes (speed limit, names, class…) of each road. */
    fun traceAttributes(request: String): String = perform(request, native::traceAttributes)

    /** Times and distances between every source and every target. */
    fun matrix(request: String): String = perform(request, native::matrix)

    override fun close() {
        synchronized(lock) {
            if (handle != 0L) {
                native.deleteActor(handle)
                handle = 0L
            }
        }
    }

    private fun perform(request: String, action: (Long, ByteArray) -> ByteArray): String =
        synchronized(lock) {
            check(handle != 0L) { "ValhallaActor is closed" }
            decode(action(handle, request.toByteArray(Charsets.UTF_8)))
        }

    private fun decode(response: ByteArray): String =
        try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(response)).toString()
        } catch (e: CharacterCodingException) {
            "{\"code\":-1,\"message\":\"response was not valid UTF-8\"}"
        }
}
