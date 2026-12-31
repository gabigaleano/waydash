package com.recon.dash.media

import android.graphics.Bitmap
import android.media.ThumbnailUtils
import java.io.ByteArrayOutputStream

/** The cover of a song as the dash takes it: a small JPEG, equal to another with the same picture. */
class SongCover(val jpeg: ByteArray) {
    override fun equals(other: Any?) = other is SongCover && jpeg.contentEquals(other.jpeg)
    override fun hashCode() = jpeg.contentHashCode()

    companion object {
        private const val SIDE_PX = 75
        private const val QUALITY = 50

        /** Null when the picture cannot be read. */
        fun of(picture: Bitmap): SongCover? = runCatching {
            // Pictures kept in the graphics chip cannot be drawn on: they are copied first.
            val readable = if (picture.config == Bitmap.Config.ARGB_8888) picture else picture.copy(Bitmap.Config.ARGB_8888, false)
            val small = ThumbnailUtils.extractThumbnail(readable, SIDE_PX, SIDE_PX)
            ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
        }.getOrNull()?.takeIf { it.isNotEmpty() }?.let(::SongCover)
    }
}

/** The cover among [parts] without names: the biggest picture that is about square. */
internal fun coverAmong(parts: List<WidgetPart>): Int? = parts.indices
    .filter { i -> parts[i].picture?.let { (w, h) -> minOf(w, h) >= MIN_COVER_PX && maxOf(w, h) <= minOf(w, h) * 1.2 } == true }
    .maxByOrNull { parts[it].picture!!.first }

private const val MIN_COVER_PX = 60
