package com.recon.dash.dash

/** The instrument style set on the dash itself; it decides what the dash accepts from the phone. */
enum class DashMode {
    /** Arrows only: turn-by-turn packets, no video. */
    ANALOGUE,
    /** The map, streamed as video into the projection window. */
    DIGITAL;

    companion object {
        /**
         * Value of the dash's 09 07 event, sent just before auth completes and again whenever the
         * rider changes the style: 55 = analogue, AA = digital (ride logs, 2026-12-12). Null = unknown.
         */
        fun fromStyleFlag(value: Byte?): DashMode? = when (value) {
            0x55.toByte() -> ANALOGUE
            0xAA.toByte() -> DIGITAL
            else -> null
        }
    }
}
