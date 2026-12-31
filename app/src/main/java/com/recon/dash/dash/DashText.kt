package com.recon.dash.dash

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Names of people go to the dash encrypted with the key of the session: AES/CBC, with the random
 * first block (IV) in front. The dash reads one byte per letter (Latin-1) up to a zero.
 */
object DashText {
    /** As many letters as the official app sends. */
    private const val MAX = 19
    private const val IV_BYTES = 16

    fun encrypt(text: String, key: ByteArray): ByteArray {
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return iv + cipher.doFinal(text.toByteArray(Charsets.ISO_8859_1) + 0)
    }

    /** The first of [options] the dash can write, without emoji and other letters it lacks. */
    fun readable(vararg options: String?): String = options.firstNotNullOfOrNull { option ->
        option?.filter { it in ' '..'~' || it in '\u00A1'..'\u00FF' }
            ?.replace(Regex(" +"), " ")?.trim()?.take(MAX)?.trimEnd()?.takeIf { it.isNotEmpty() }
    }.orEmpty()
}
