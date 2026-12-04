package app.walsoup.serifu.book

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
enum class BookSourceKind {
    IMAGES,
    FOLDER,
    CBZ,
    PDF,
}

@Serializable
enum class BookJobStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    COMPLETED,
    CANCELLED,
    FAILED,
}

@Serializable
data class BookJob(
    val id: String,
    val title: String,
    val sourceKind: BookSourceKind,
    val sourceUri: String,
    val pageNames: List<String>,
    val completedPages: Set<Int> = emptySet(),
    val status: BookJobStatus = BookJobStatus.QUEUED,
    val errorMessage: String? = null,
    val createdAtMs: Long,
    val updatedAtMs: Long,
) {
    val totalPages: Int get() = pageNames.size
    val completedCount: Int get() = completedPages.size
    val isDone: Boolean get() = status == BookJobStatus.COMPLETED
    val canResume: Boolean
        get() = status == BookJobStatus.PAUSED ||
            status == BookJobStatus.CANCELLED ||
            status == BookJobStatus.FAILED ||
            status == BookJobStatus.QUEUED

    fun nextPendingPageIndex(): Int? = pageNames.indices.firstOrNull { it !in completedPages }
}

/**
 * Persists [BookJob] state in `<booksRoot>/<id>/job.json` along with
 * `in/` (original decoded/extracted pages) and `out/` (translated pages).
 */
class BookJobStore(private val booksRoot: File) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    fun jobDir(id: String): File = File(booksRoot, id)
    fun inDir(id: String): File = File(jobDir(id), "in")
    fun outDir(id: String): File = File(jobDir(id), "out")
    fun jobFile(id: String): File = File(jobDir(id), "job.json")

    fun save(job: BookJob) {
        val dir = jobDir(job.id)
        if (!dir.exists()) dir.mkdirs()
        val target = jobFile(job.id)
        val tmp = File(dir, "job.json.tmp")
        tmp.writeText(json.encodeToString(job))
        if (!tmp.renameTo(target)) {
            target.writeText(tmp.readText())
            tmp.delete()
        }
    }

    fun load(id: String): BookJob? {
        val file = jobFile(id)
        if (!file.exists()) return null
        return runCatching { json.decodeFromString<BookJob>(file.readText()) }.getOrNull()
    }

    fun listAll(): List<BookJob> {
        if (!booksRoot.exists()) return emptyList()
        return booksRoot.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { load(it.name) }
            ?.sortedByDescending { it.createdAtMs }
            ?: emptyList()
    }

    fun delete(id: String): Boolean {
        val dir = jobDir(id)
        return if (dir.exists()) dir.deleteRecursively() else true
    }
}
