package app.walsoup.serifu.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BookJobStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `save, load, and resume nextPendingPageIndex round-trip`() {
        val store = BookJobStore(tmp.newFolder("books"))
        val job = BookJob(
            id = "abc123",
            title = "Test Manga",
            sourceKind = BookSourceKind.CBZ,
            sourceUri = "content://example/test.cbz",
            pageNames = listOf("0001.jpg", "0002.jpg", "0003.jpg"),
            completedPages = setOf(0, 1),
            status = BookJobStatus.PAUSED,
            createdAtMs = 1000L,
            updatedAtMs = 2000L,
        )
        store.save(job)

        val loaded = store.load("abc123")
        assertNotNull(loaded)
        assertEquals(job, loaded)
        assertEquals(2, loaded!!.nextPendingPageIndex())
        assertEquals(listOf(job), store.listAll())

        store.delete("abc123")
        assertNull(store.load("abc123"))
    }
}
