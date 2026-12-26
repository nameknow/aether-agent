package com.aether.agent.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.aether.core.llm.LlmConfig
import com.aether.core.llm.LlmProvider
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore (AES-256-GCM) vault for BYOK API keys.
 * Zero third-party crypto dependencies; safe on API 26+.
 */
class SecureVault(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveApiKey(provider: LlmProvider, apiKey: String) {
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) {
            prefs.edit().remove(keyFor(provider)).apply()
            return
        }
        val encrypted = encrypt(trimmed)
        prefs.edit().putString(keyFor(provider), encrypted).apply()
    }

    fun getApiKey(provider: LlmProvider): String {
        val encoded = prefs.getString(keyFor(provider), null) ?: return ""
        return runCatching { decrypt(encoded) }.getOrDefault("")
    }

    fun hasApiKey(provider: LlmProvider): Boolean = getApiKey(provider).isNotBlank()

    fun saveConfig(config: LlmConfig) {
        prefs.edit()
            .putString(KEY_PROVIDER, config.provider.name)
            .putString(KEY_MODEL, config.model)
            .putString(KEY_BASE_URL, config.baseUrl)
            .apply()
    }

    fun loadConfig(): LlmConfig {
        val providerName = prefs.getString(KEY_PROVIDER, LlmProvider.GEMINI.name)
        val provider = runCatching { LlmProvider.valueOf(providerName ?: LlmProvider.GEMINI.name) }
            .getOrDefault(LlmProvider.GEMINI)
        val model = prefs.getString(KEY_MODEL, defaultModelFor(provider)) ?: defaultModelFor(provider)
        val baseUrl = prefs.getString(KEY_BASE_URL, "") ?: ""
        return LlmConfig(provider = provider, model = model, baseUrl = baseUrl)
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + cipherBytes.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
        val cipherBytes = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }

    private fun keyFor(provider: LlmProvider) = "enc_key_${provider.name}"

    companion object {
        private const val PREFS_NAME = "aether_secure_vault"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "aether_byok_aes_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val KEY_PROVIDER = "cfg_provider"
        private const val KEY_MODEL = "cfg_model"
        private const val KEY_BASE_URL = "cfg_base_url"

        fun defaultModelFor(provider: LlmProvider): String = when (provider) {
            LlmProvider.GEMINI -> "gemini-2.5-flash"
            LlmProvider.DEEPSEEK -> "deepseek-chat"
            LlmProvider.OPENROUTER -> "google/gemini-2.0-flash-exp:free"
            LlmProvider.ANTHROPIC -> "claude-sonnet-4-20250514"
        }
    }
}
