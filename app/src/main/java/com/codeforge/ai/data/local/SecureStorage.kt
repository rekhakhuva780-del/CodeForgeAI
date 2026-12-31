package com.codeforge.ai.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

enum class AiProviderType(val displayName: String, val defaultModel: String, val defaultBaseUrl: String) {
    GEMINI("Google Gemini", "gemini-2.5-flash", "https://generativelanguage.googleapis.com/"),
    OPENAI("OpenAI", "gpt-4o", "https://api.openai.com/v1/"),
    CUSTOM("OpenAI-Compatible", "deepseek-coder", "https://api.deepseek.com/v1/")
}

class SecureStorage(context: Context) {

    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "codeforge_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        context.getSharedPreferences("codeforge_fallback_prefs", Context.MODE_PRIVATE)
    }

    var aiProvider: AiProviderType
        get() = AiProviderType.entries.find { it.name == prefs.getString("ai_provider", AiProviderType.GEMINI.name) }
            ?: AiProviderType.GEMINI
        set(value) = prefs.edit().putString("ai_provider", value.name).apply()

    var geminiApiKey: String
        get() = prefs.getString("gemini_api_key", "") ?: ""
        set(value) = prefs.edit().putString("gemini_api_key", value.trim()).apply()

    var openAiApiKey: String
        get() = prefs.getString("openai_api_key", "") ?: ""
        set(value) = prefs.edit().putString("openai_api_key", value.trim()).apply()

    var customApiKey: String
        get() = prefs.getString("custom_api_key", "") ?: ""
        set(value) = prefs.edit().putString("custom_api_key", value.trim()).apply()

    var customBaseUrl: String
        get() = prefs.getString("custom_base_url", AiProviderType.CUSTOM.defaultBaseUrl)
            ?: AiProviderType.CUSTOM.defaultBaseUrl
        set(value) = prefs.edit().putString("custom_base_url", value.trim()).apply()

    var selectedModel: String
        get() = prefs.getString("selected_model", aiProvider.defaultModel) ?: aiProvider.defaultModel
        set(value) = prefs.edit().putString("selected_model", value.trim()).apply()

    var githubToken: String
        get() = prefs.getString("github_token", "") ?: ""
        set(value) = prefs.edit().putString("github_token", value.trim()).apply()

    var githubUsername: String
        get() = prefs.getString("github_username", "") ?: ""
        set(value) = prefs.edit().putString("github_username", value.trim()).apply()

    var githubOAuthClientId: String
        get() = prefs.getString("github_oauth_client_id", "") ?: ""
        set(value) = prefs.edit().putString("github_oauth_client_id", value.trim()).apply()

    var darkTheme: Boolean
        get() = prefs.getBoolean("dark_theme", true)
        set(value) = prefs.edit().putBoolean("dark_theme", value).apply()

    var totalTokensUsed: Long
        get() = prefs.getLong("total_tokens_used", 0L)
        set(value) = prefs.edit().putLong("total_tokens_used", value).apply()

    fun addTokens(count: Int) {
        if (count > 0) {
            totalTokensUsed += count
        }
    }

    fun getActiveApiKey(): String = when (aiProvider) {
        AiProviderType.GEMINI -> geminiApiKey
        AiProviderType.OPENAI -> openAiApiKey
        AiProviderType.CUSTOM -> customApiKey
    }

    fun clearGitHubCredentials() {
        prefs.edit().remove("github_token").remove("github_username").apply()
    }
}
