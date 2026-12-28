package app.walsoup.serifu.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiPresetTest {
    private val offered = ApiPreset.entries - ApiPreset.CUSTOM

    @Test
    fun detectMapsKnownEndpoints() {
        assertEquals(ApiPreset.OPENAI, ApiPreset.detect(""))
        assertEquals(ApiPreset.OPENAI, ApiPreset.detect("https://api.openai.com/v1/chat/completions"))
        assertEquals(
            ApiPreset.GEMINI,
            ApiPreset.detect("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"),
        )
        assertEquals(ApiPreset.OPENROUTER, ApiPreset.detect("https://openrouter.ai/api/v1/chat/completions"))
        assertEquals(ApiPreset.LOCAL, ApiPreset.detect("http://127.0.0.1:11434/v1/chat/completions"))
        assertEquals(ApiPreset.LOCAL, ApiPreset.detect("http://localhost:11434/v1/chat/completions"))
        assertEquals(ApiPreset.CUSTOM, ApiPreset.detect("http://192.168.1.10:8080/v1/chat/completions"))
    }

    @Test
    fun everyOfferedPresetIsRecognisedFromItsOwnEndpoint() {
        for (preset in offered) assertEquals(preset, ApiPreset.detect(preset.endpoint))
    }

    @Test
    fun switchingNeverCarriesOverAnotherServicesModel() {
        for (from in offered) {
            for (to in offered - from) {
                assertEquals("$from to $to", to.defaultModel, to.modelAfterSwitch(from.defaultModel))
            }
        }
        assertEquals("gpt-4o-mini", ApiPreset.OPENAI.modelAfterSwitch("mistral"))
        assertEquals("an Ollama tag", "gpt-4o-mini", ApiPreset.OPENAI.modelAfterSwitch("gpt-oss:20b"))
        assertEquals("gpt-4o-mini", ApiPreset.OPENAI.modelAfterSwitch(""))
    }

    @Test
    fun switchingToOpenAiKeepsAModelItHas() {
        for (model in listOf("gpt-4.1", "o3-mini", "chatgpt-4o-latest", "ft:gpt-4o-mini:acme")) {
            assertEquals(model, ApiPreset.OPENAI.modelAfterSwitch(model))
        }
    }

    @Test
    fun cloudPresetsRequireApiKey() {
        assertFalse(Settings(aiApiKey = "", aiEndpoint = "").apiConfigured)
        assertFalse(Settings(aiApiKey = "", aiEndpoint = "https://api.openai.com/v1/chat/completions").apiConfigured)
        assertTrue(Settings(aiApiKey = "sk-test", aiEndpoint = "").apiConfigured)
        assertTrue(
            Settings(
                aiApiKey = "key",
                aiEndpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
            ).apiConfigured,
        )
    }

    @Test
    fun localAndCustomNeedOnlyAnEndpoint() {
        assertTrue(Settings(aiApiKey = "", aiEndpoint = "http://127.0.0.1:11434/v1/chat/completions").apiConfigured)
        assertTrue(Settings(aiApiKey = "", aiEndpoint = "http://192.168.1.10:8080/v1/chat/completions").apiConfigured)
        assertTrue(Settings(aiEndpoint = "").apiPreset.requiresApiKey)
    }
}
