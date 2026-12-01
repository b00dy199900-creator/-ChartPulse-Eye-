package com.chartpulse.eye.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.chartpulse.eye.network.ApiTokenProvider
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureTokenStore(context: Context) : ApiTokenProvider {

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "ChartPulseEye.ApiToken"
        private const val PREFS_NAME = "chartpulse_secure_settings"
        private const val ENCRYPTED_TOKEN = "encrypted_api_token"
        private const val TOKEN_IV = "api_token_iv"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH = 128
    }

    private val preferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun saveToken(token: String): Boolean {
        val cleanToken = token.trim()

        if (cleanToken.isBlank() || cleanToken.any { it == '\n' || it == '\r' }) {
            return false
        }

        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())

            val encrypted = cipher.doFinal(
                cleanToken.toByteArray(Charsets.UTF_8)
            )

            val encryptedText = Base64.encodeToString(
                encrypted,
                Base64.NO_WRAP
            )

            val ivText = Base64.encodeToString(
                cipher.iv,
                Base64.NO_WRAP
            )

            preferences.edit()
                .putString(ENCRYPTED_TOKEN, encryptedText)
                .putString(TOKEN_IV, ivText)
                .commit()
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    override fun getToken(): String? {
        val encryptedText = preferences.getString(ENCRYPTED_TOKEN, null)
            ?: return null

        val ivText = preferences.getString(TOKEN_IV, null)
            ?: return null

        return try {
            val encrypted = Base64.decode(
                encryptedText,
                Base64.NO_WRAP
            )
            val iv = Base64.decode(ivText, Base64.NO_WRAP)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(GCM_TAG_LENGTH, iv)
            )

            cipher.doFinal(encrypted).toString(Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun hasToken(): Boolean {
        return !getToken().isNullOrBlank()
    }

    @Synchronized
    fun clearToken(): Boolean {
        return preferences.edit()
            .remove(ENCRYPTED_TOKEN)
            .remove(TOKEN_IV)
            .commit()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply {
            load(null)
        }

        val existingKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existingKey != null) {
            return existingKey
        }

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )

        val specification = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()

        generator.init(specification)
        return generator.generateKey()
    }
}
