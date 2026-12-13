package ai.openjarvis.mobile

import android.content.SharedPreferences

enum class Provider(val displayName: String) {
    OPENJARVIS_SERVER("Servidor OpenJarvis"),
    GEMINI("Google Gemini"),
    OPENAI("OpenAI"),
    OPENAI_COMPATIBLE("API compatível com OpenAI")
}

fun apiKeyPreferenceKey(provider: Provider): String = "api_key_${provider.name}"

fun defaultBaseUrl(provider: Provider): String = when (provider) {
    Provider.OPENJARVIS_SERVER -> "http://127.0.0.1:8000"
    Provider.GEMINI -> "https://generativelanguage.googleapis.com/v1beta"
    Provider.OPENAI -> "https://api.openai.com/v1"
    Provider.OPENAI_COMPATIBLE -> "https://api.openai.com/v1"
}

fun defaultModel(provider: Provider): String = when (provider) {
    Provider.OPENJARVIS_SERVER -> "default"
    Provider.GEMINI -> "gemini-2.5-flash"
    Provider.OPENAI -> "gpt-4o-mini"
    Provider.OPENAI_COMPATIBLE -> "default"
}

fun loadInitialProvider(prefs: SharedPreferences): Provider {
    val provider = runCatching {
        Provider.valueOf(prefs.getString("provider", Provider.GEMINI.name) ?: Provider.GEMINI.name)
    }.getOrDefault(Provider.GEMINI)

    val savedBaseUrl = prefs.getString("baseUrl", null)
    if (provider == Provider.OPENJARVIS_SERVER &&
        !prefs.getBoolean("providerConfigured", false) &&
        savedBaseUrl == defaultBaseUrl(Provider.OPENJARVIS_SERVER)
    ) {
        prefs.edit()
            .putString("provider", Provider.GEMINI.name)
            .remove("baseUrl")
            .putString("model", defaultModel(Provider.GEMINI))
            .apply()
        return Provider.GEMINI
    }

    return provider
}

fun loadBaseUrl(prefs: SharedPreferences, provider: Provider): String {
    prefs.getString("baseUrl_${provider.name}", null)?.let { return it }

    val configuredProvider = runCatching {
        Provider.valueOf(prefs.getString("provider", Provider.GEMINI.name) ?: Provider.GEMINI.name)
    }.getOrDefault(Provider.GEMINI)
    if (configuredProvider == provider) {
        prefs.getString("baseUrl", null)?.let { return it }
    }

    val legacyKey = when (provider) {
        Provider.OPENJARVIS_SERVER -> "serverBaseUrl"
        Provider.GEMINI -> "geminiBaseUrl"
        Provider.OPENAI -> "openAiBaseUrl"
        Provider.OPENAI_COMPATIBLE -> "compatibleBaseUrl"
    }
    return prefs.getString(legacyKey, defaultBaseUrl(provider)) ?: defaultBaseUrl(provider)
}

fun loadModel(prefs: SharedPreferences, provider: Provider): String {
    prefs.getString("model_${provider.name}", null)?.let { savedModel ->
        return migrateGeminiModel(prefs, provider, savedModel)
    }
    val configuredProvider = runCatching {
        Provider.valueOf(prefs.getString("provider", Provider.GEMINI.name) ?: Provider.GEMINI.name)
    }.getOrDefault(Provider.GEMINI)
    if (configuredProvider == provider) {
        prefs.getString("model", null)?.let { savedModel ->
            return migrateGeminiModel(prefs, provider, savedModel)
        }
    }
    return defaultModel(provider)
}

private fun migrateGeminiModel(prefs: SharedPreferences, provider: Provider, savedModel: String): String {
    if (provider != Provider.GEMINI || savedModel != "gemini-2.0-flash") return savedModel
    val replacement = defaultModel(Provider.GEMINI)
    val editor = prefs.edit().putString("model_${Provider.GEMINI.name}", replacement)
    val configuredProvider = runCatching {
        Provider.valueOf(prefs.getString("provider", Provider.GEMINI.name) ?: Provider.GEMINI.name)
    }.getOrDefault(Provider.GEMINI)
    if (configuredProvider == Provider.GEMINI) editor.putString("model", replacement)
    editor.apply()
    return replacement
}
