package cn.anitabi.navigator.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What the user can give the app a key for. Transitous needs none; [OWN_SERVER]'s is a [ConnectionCode]. */
enum class KeyService { GOOGLE, MAPBOX, OWN_SERVER }

/** A key or token. Its text form is masked, so that printing one by accident gives nothing away. */
@JvmInline
value class ApiKey(val value: String) {
    /** Enough to tell two keys apart, and nothing to use. */
    val tail: String get() = value.takeLast(VISIBLE_CHARACTERS)

    override fun toString(): String = "ApiKey(…)"

    private companion object {
        const val VISIBLE_CHARACTERS = 4
    }
}

/** Where the routing clients and the map read the user's keys. */
interface ApiKeys {
    val keys: StateFlow<Map<KeyService, ApiKey>>

    fun key(service: KeyService): ApiKey? = keys.value[service]
}

/**
 * Keeps the user's keys on this phone only: encrypted with a key that never leaves the Android
 * Keystore, left out of backups, and sent to nobody but the service each one belongs to.
 *
 * The store and alias must stay different from the ones of v0.1, which [AppSettingsStore] wipes at
 * every start.
 */
class ApiKeyStore(context: Context) : ApiKeys {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    // Decrypting takes the Keystore a moment, so it waits until a key is first asked for.
    private val state by lazy { MutableStateFlow(readAll()) }
    override val keys: StateFlow<Map<KeyService, ApiKey>> get() = state.asStateFlow()

    /** False when the phone could not encrypt or store it; what was there before is kept. */
    fun save(service: KeyService, key: ApiKey): Boolean {
        val stored = runCatching {
            preferences.writeNow(service.name, encryptOrStartOver(key.value))
        }.getOrDefault(false)
        if (stored) state.update { it + (service to key) }
        return stored
    }

    /** False when the phone could not write it; the key is still there then. */
    fun remove(service: KeyService): Boolean {
        val isRemoved = preferences.writeNow(service.name, null)
        if (isRemoved) state.update { it - service }
        return isRemoved
    }

    private fun readAll(): Map<KeyService, ApiKey> = KeyService.entries.mapNotNull { service ->
        preferences.getString(service.name, null)?.let { decrypt(it) ?: decrypt(it) }?.let { service to ApiKey(it) }
    }.toMap()

    /**
     * An entry the Keystore can no longer use would stop every save until the app is installed again.
     * It is made anew, but only when nothing stored can be read with it any more.
     */
    private fun encryptOrStartOver(text: String): String = try {
        encrypt(text)
    } catch (failure: GeneralSecurityException) {
        if (readAll().isNotEmpty()) throw failure
        cipher.reset()
        encrypt(text)
    }

    private val cipher = DeviceCipher(KEY_ALIAS)
    private fun encrypt(text: String) = cipher.encrypt(text)
    private fun decrypt(payload: String) = cipher.decrypt(payload)

    companion object {
        internal const val PREFERENCES_NAME = "provider_keys_v1"
        internal const val KEY_ALIAS = "junrei_provider_keys_v1"
    }
}

internal class DeviceCipher(private val alias: String) {
    fun reset() = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }.deleteEntry(alias)

    fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        return listOf(cipher.iv, encrypted).joinToString(SEPARATOR) { Base64.encodeToString(it, Base64.NO_WRAP) }
    }

    /** Null when it cannot be read. It is not deleted then, and tried twice: some phones fail once and recover. */
    fun decrypt(payload: String): String? = runCatching {
        val (iv, encrypted) = payload.split(SEPARATOR, limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_LENGTH, iv))
        cipher.doFinal(encrypted).toString(Charsets.UTF_8)
    }.getOrNull()

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
            generateKey()
        }
    }

    private companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH = 128
        private const val SEPARATOR = ":"
    }
}
