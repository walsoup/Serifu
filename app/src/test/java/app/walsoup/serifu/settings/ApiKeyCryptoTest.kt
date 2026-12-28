package app.walsoup.serifu.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class ApiKeyCryptoTest {
    private fun crypto() = ApiKeyCrypto(RuntimeEnvironment.getApplication())

    @Test
    fun roundTripPreservesTheKey() {
        val crypto = crypto()
        assertEquals("sk-test-123", crypto.decrypt(crypto.encrypt("sk-test-123")))
        assertEquals("", crypto.decrypt(crypto.encrypt("")))
    }

    @Test
    fun legacyPlaintextReadsBackAsIs() {
        val crypto = crypto()
        assertEquals("plain-old-key", crypto.decrypt("plain-old-key"))
        assertEquals("", crypto.decrypt(null))
        assertEquals("", crypto.decrypt(""))
    }

    @Test
    fun corruptCiphertextFailsClosed() {
        val crypto = crypto()
        assertEquals("", crypto.decrypt("v1:not-valid-base64!!!"))
        assertEquals("", crypto.decrypt("v1:AAAA"))
        assertTrue(crypto.decryptResult("v1:AAAA") is ApiKeyCrypto.Result.Error)
    }

    @Test
    fun updatePreservesCiphertextWhenDecryptionFails() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val crypto = crypto()
        val realCiphertext = crypto.encrypt("sk-secret-key-12345")

        // A crypto instance whose decryption simulates a transient Keystore error.
        val transientFailingCrypto = object : ApiKeyCrypto(app) {
            override fun decryptResult(stored: String?): Result {
                return Result.Error(IllegalStateException("Keystore transient error"))
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repository = SettingsRepository(app, scope, crypto)

        // Seed with a valid key.
        repository.update { it.copy(aiApiKey = "sk-secret-key-12345") }

        // Now an update occurs while decryption fails.
        val repoWithFailingCrypto = SettingsRepository(app, scope, transientFailingCrypto)
        repoWithFailingCrypto.update { it.copy(dynamicColor = true) }

        // The stored ciphertext must not have been erased/overwritten with an empty key.
        val repoAfterRecovery = SettingsRepository(app, scope, crypto)
        assertEquals("sk-secret-key-12345", repoAfterRecovery.settings.value?.aiApiKey)
    }

    /** Every slider step is a write, and the Keystore is slow. */
    @Test
    fun anotherSettingDoesNotEncryptTheKeyAgain() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        var encryptions = 0
        // Robolectric has no Keystore, so stand in something that is not the plain key.
        val crypto = object : ApiKeyCrypto(app) {
            override fun encrypt(plaintext: String): String {
                encryptions++
                return if (plaintext.isEmpty()) "" else "v1:" + plaintext.reversed()
            }

            override fun decryptResult(stored: String?): Result = when {
                stored.isNullOrEmpty() -> Result.Empty
                stored.startsWith("v1:") -> Result.Success(stored.removePrefix("v1:").reversed())
                else -> Result.Success(stored)
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        fun storedKey() = SettingsRepository(app, scope, crypto).settings.value?.aiApiKey
        val repository = SettingsRepository(app, scope, crypto)

        repository.update { it.copy(aiApiKey = "sk-first") }
        assertEquals("sk-first", storedKey())
        encryptions = 0
        repository.update { it.copy(pillIdleAlpha = 0.4f) }
        assertEquals(0, encryptions)
        assertEquals("sk-first", storedKey())

        repository.update { it.copy(aiApiKey = "sk-second") }
        assertEquals("sk-second", storedKey())
        repository.update { it.copy(aiApiKey = "") }
        assertEquals("", storedKey())
    }

    @Test
    fun aKeyStoredInTheClearIsEncryptedByTheNextWrite() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val before = object : ApiKeyCrypto(app) {
            override fun encrypt(plaintext: String) = plaintext
        }
        SettingsRepository(app, scope, before).update { it.copy(aiApiKey = "sk-plain") }

        val encrypted = mutableListOf<String>()
        val now = object : ApiKeyCrypto(app) {
            override fun encrypt(plaintext: String): String {
                encrypted += plaintext
                return plaintext
            }
        }
        SettingsRepository(app, scope, now).update { it.copy(haptics = false) }
        assertEquals(listOf("sk-plain"), encrypted)
    }
}
