package com.lisekmovie.android.tv

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** File names of the pictures that [ArtworkProvider] shows to the TV launcher. */
internal object ArtworkNames {
    private val NAME = Regex("[0-9a-f]{64}")

    /** The name for [item] (its id and the kind of picture): HMAC-SHA256 with [secret]. */
    fun of(secret: ByteArray, item: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
        return mac.doFinal(item.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    fun isName(name: String): Boolean = NAME.matches(name)
}
