package com.lisekmovie.android.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import kotlinx.serialization.builtins.ListSerializer
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Saved servers and the session tokens of each server, in the app's private
 * storage. Tokens are encrypted with an AES key from the Android Keystore,
 * so the stored file alone does not reveal them. Passwords are never stored.
 */
class ServerStore(context: Context) : TokenKeeper {
    private val prefs = context.getSharedPreferences("servers", Context.MODE_PRIVATE)
    private val listSerializer = ListSerializer(ServerEntry.serializer())

    /** Stable random id of this installation, sent as `device_id`. */
    val deviceId: String
        get() = prefs.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit { putString(KEY_DEVICE_ID, it) }
        }

    /** Server to open on start ("connect to the last one automatically"). */
    var lastServerId: String?
        get() = prefs.getString(KEY_LAST, null)
        set(value) = prefs.edit { putString(KEY_LAST, value) }

    fun servers(): List<ServerEntry> =
        prefs.getString(KEY_LIST, null)
            ?.let { runCatching { ApiClient.json.decodeFromString(listSerializer, it) }.getOrNull() }
            .orEmpty()

    fun saveServers(list: List<ServerEntry>) =
        prefs.edit { putString(KEY_LIST, ApiClient.json.encodeToString(listSerializer, list)) }

    fun upsert(entry: ServerEntry) {
        val list = servers()
        val index = list.indexOfFirst { it.id == entry.id }
        saveServers(if (index >= 0) list.toMutableList().also { it[index] = entry } else list + entry)
    }

    fun remove(id: String) {
        saveServers(servers().filterNot { it.id == id })
        clearTokens(id)
        if (lastServerId == id) lastServerId = null
    }

    override fun tokens(serverId: String): SessionTokens? =
        sealed(KEY_TOKEN + serverId)?.let { SessionTokens(it, sealed(KEY_REFRESH + serverId)) }

    // Written to the disk before this returns: the server has already ended the old tokens.
    override fun saveTokens(serverId: String, tokens: SessionTokens) = prefs.edit(commit = true) {
        putString(KEY_TOKEN + serverId, encrypt(tokens.access))
        if (tokens.refresh != null) {
            putString(KEY_REFRESH + serverId, encrypt(tokens.refresh))
        } else {
            remove(KEY_REFRESH + serverId)
        }
    }

    override fun dropRefreshToken(serverId: String) = prefs.edit(commit = true) { remove(KEY_REFRESH + serverId) }

    fun clearTokens(serverId: String) = prefs.edit {
        remove(KEY_TOKEN + serverId)
        remove(KEY_REFRESH + serverId)
    }

    private fun sealed(key: String): String? =
        prefs.getString(key, null)?.let { runCatching { decrypt(it) }.getOrNull() }

    fun hasToken(serverId: String): Boolean = prefs.contains(KEY_TOKEN + serverId)

    // ---- Keystore -----------------------------------------------------------

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(data, Base64.NO_WRAP)
    }

    private fun decrypt(sealed: String): String {
        val data = Base64.decode(sealed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, IV_SIZE))
        return String(cipher.doFinal(data, IV_SIZE, data.size - IV_SIZE), Charsets.UTF_8)
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "lisek_sessions"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_LIST = "list"
        const val KEY_LAST = "last_server"
        const val KEY_TOKEN = "token_"
        const val KEY_REFRESH = "refresh_"
    }
}
