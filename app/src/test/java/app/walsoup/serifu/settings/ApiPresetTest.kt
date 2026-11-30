package app.walsoup.serifu.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiPresetTest {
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
