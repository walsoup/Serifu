package app.walsoup.serifu.book

import app.walsoup.serifu.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The one import that may be running. A long book takes minutes to copy in, so this belongs
 * to the app: leaving the library or turning the phone neither hides the import nor stops
 * the book from being translated once it is in.
 */
class BookImport(private val scope: CoroutineScope) {
    /** [notice] is the string resource to show after an import that needs the user's attention. */
    data class State(val running: Boolean = false, val notice: Int? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * [ingest] copies the book in and returns null when it cannot be read. [translate] starts
     * on the new book and returns false when Android refuses. Call from the main thread.
     */
    fun start(ingest: () -> BookJob?, translate: (String) -> Boolean) {
        if (_state.value.running) return
        _state.value = State(running = true)
        scope.launch(Dispatchers.IO) {
            val job = ingest()
            val notice = when {
                job == null -> R.string.book_import_failed
                !translate(job.id) -> R.string.book_start_refused
                else -> null
            }
            _state.value = State(notice = notice)
        }
    }

    fun clearNotice() {
        _state.update { it.copy(notice = null) }
    }
}
