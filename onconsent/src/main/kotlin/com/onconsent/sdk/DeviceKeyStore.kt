package com.onconsent.sdk

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The customer's approval key: an Ed25519 key made on this phone. The 32-byte seed is encrypted with an AES key that lives
 * in the Android Keystore (hardware-backed where the phone has it) and the encrypted copy is kept in app-private storage,
 * excluded from backup. Your app asks for fingerprint or face through BiometricPrompt before calling approve(); see the docs.
 *
 * Honest note: Android Keystore does not offer Ed25519 on every supported Android version, so the seed is wrapped by the
 * Keystore rather than generated inside it.
 */
class DeviceKeyStore(context: Context, private val name: String = "onconsent_sdk") {
    private val prefs = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val alias = "$name.wrap"

    val deviceId: String? get() = prefs.getString("deviceId", null)
    val publicKeyBase64: String? get() = prefs.getString("publicKey", null)

    internal fun saveDeviceId(id: String) { prefs.edit().putString("deviceId", id).apply() }

    /** Makes a new key, replacing any old one. Returns the public half, base64. */
    internal fun createKey(): String {
        val seed = ByteArray(32).also { SecureRandom().nextBytes(it) }
        try {
            val pub = Signing.b64(Signing.publicKeyFromSeed(seed))
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, wrapKey()) }
            prefs.edit().putString("seed", Signing.b64(c.iv + c.doFinal(seed))).putString("publicKey", pub).remove("deviceId").apply()
            return pub
        } finally { seed.fill(0) }
    }

    internal fun sign(message: ByteArray): String {
        val stored = prefs.getString("seed", null) ?: throw OnConsentException.NoDeviceKey()
        val raw = Signing.unb64(stored)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, raw, 0, 12)) }
        val seed = c.doFinal(raw, 12, raw.size - 12)
        try { return Signing.b64(Signing.sign(seed, message)) } finally { seed.fill(0) }
    }

    fun wipe() { prefs.edit().clear().apply(); runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias) } }

    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return gen.generateKey()
    }
}
