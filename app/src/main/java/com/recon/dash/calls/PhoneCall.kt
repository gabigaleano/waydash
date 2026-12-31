package com.recon.dash.calls

/** What the phone is doing, with the [code] the dash knows it by. */
enum class CallState(val code: Int) {
    INCOMING(0x0A),
    ACTIVE(0x14),
    OUTGOING(0x1E),
    NONE(0x32),
}

/** [number] is null while unknown, and stays so for private numbers. */
data class PhoneCall(val state: CallState, val number: String?)

/**
 * Follows a call through what Android announces: ringing, line in use, free. Each may come twice,
 * with and without the number.
 */
internal class CallTracker {
    var call: PhoneCall? = null
        private set

    fun ringing(number: String?) {
        val same = call?.takeIf { it.state == CallState.INCOMING }
        call = PhoneCall(CallState.INCOMING, number ?: same?.number)
    }

    fun lineInUse(number: String?) {
        val before = call
        call = when (before?.state) {
            // It was ringing: somebody answered.
            CallState.INCOMING, CallState.ACTIVE -> PhoneCall(CallState.ACTIVE, before.number ?: number)
            else -> PhoneCall(CallState.OUTGOING, before?.number ?: number)
        }
    }

    fun free() { call = null }
}

/** The lists of the dash's phone screen, with the [code] each is asked by. */
enum class CallList(val code: Int) {
    FAVORITES(0x55), RECEIVED(0xAA), MISSED(0xBB), DIALLED(0xCC), RECENT(0xDD);

    companion object {
        /** Entries the dash has room for in each list. */
        const val SIZE = 5
        fun of(code: Int) = entries.firstOrNull { it.code == code }
    }
}

data class Contact(val name: String?, val number: String)

/** The first five people of [calls], each once however many times they called. */
internal fun firstPeople(calls: Sequence<Contact>): List<Contact> = calls
    .filter { it.number.any(Char::isDigit) }
    .distinctBy { contact -> contact.number.filter(Char::isDigit).takeLast(8) }
    .take(CallList.SIZE).toList()

/** What the dash asks from its phone screen (09 01): a list, or to call one of its entries. */
internal sealed interface PhoneScreenEvent {
    data class Show(val list: CallList) : PhoneScreenEvent
    data class Call(val list: CallList, val entry: Int) : PhoneScreenEvent

    companion object {
        private const val WHOLE_LIST = 0xAA

        fun of(value: ByteArray): PhoneScreenEvent? {
            if (value.size != 2) return null
            val what = value[0].toInt() and 0xFF
            val list = CallList.of(value[1].toInt() and 0xFF) ?: return null
            return when (what) {
                WHOLE_LIST -> Show(list)
                in 0 until CallList.SIZE -> Call(list, what)
                else -> null
            }
        }
    }
}
