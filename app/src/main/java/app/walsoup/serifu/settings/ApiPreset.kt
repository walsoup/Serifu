package app.walsoup.serifu.settings

/**
 * Shared endpoint classifier: the single place that decides which AI preset an
 * endpoint belongs to. Used by both `Settings.apiConfigured` and the Engine UI
 * preset chips so validation and highlighting can never disagree.
 */
enum class ApiPreset(val requiresApiKey: Boolean) {
    OPENAI(requiresApiKey = true),
    GEMINI(requiresApiKey = true),
    OPENROUTER(requiresApiKey = true),
    LOCAL(requiresApiKey = false),
    CUSTOM(requiresApiKey = false);

    companion object {
        fun detect(endpoint: String): ApiPreset {
            val normalized = endpoint.trim().lowercase()
            return when {
                normalized.isEmpty() || "api.openai.com" in normalized -> OPENAI
                isGeminiEndpoint(normalized) -> GEMINI
                "openrouter.ai" in normalized -> OPENROUTER
                isLocalhostEndpoint(normalized) -> LOCAL
                else -> CUSTOM
            }
        }
    }
}

internal fun isGeminiEndpoint(endpoint: String): Boolean =
    endpoint.contains("googleapis.com", ignoreCase = true)

internal fun isLocalhostEndpoint(endpoint: String): Boolean =
    endpoint.contains("127.0.0.1") || endpoint.contains("localhost")
