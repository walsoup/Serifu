package app.walsoup.serifu.settings

/**
 * Shared endpoint classifier: the single place that decides which AI preset an
 * endpoint belongs to. Used by both `Settings.apiConfigured` and the Engine UI
 * preset chips so validation and highlighting can never disagree.
 */
enum class ApiPreset(
    val requiresApiKey: Boolean,
    /** Where choosing the preset points the engine. */
    val endpoint: String = "",
    val defaultModel: String = "",
) {
    OPENAI(
        requiresApiKey = true,
        endpoint = "https://api.openai.com/v1/chat/completions",
        defaultModel = "gpt-4o-mini",
    ),
    GEMINI(
        requiresApiKey = true,
        endpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
        defaultModel = "gemini-2.5-flash",
    ),
    OPENROUTER(
        requiresApiKey = true,
        endpoint = "https://openrouter.ai/api/v1/chat/completions",
        defaultModel = "google/gemini-2.5-flash",
    ),
    LOCAL(
        requiresApiKey = false,
        endpoint = "http://127.0.0.1:11434/v1/chat/completions",
        defaultModel = "qwen2.5:7b",
    ),

    /** Any other address the reader typed in. Not offered as a choice. */
    CUSTOM(requiresApiKey = false);

    /**
     * The model to use after switching to this preset. The services do not share
     * model names, so [current] only stays when it is one of OpenAI's own.
     */
    fun modelAfterSwitch(current: String): String =
        if (this == OPENAI && openAiModel.matches(current.trim())) current else defaultModel

    companion object {
        private val openAiModel = Regex("(gpt-|chatgpt-|o\\d)[\\w.-]*|ft:.+", RegexOption.IGNORE_CASE)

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
