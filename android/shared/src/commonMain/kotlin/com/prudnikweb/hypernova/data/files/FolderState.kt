package com.prudnikweb.hypernova.data.files

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/**
 * The folder browser's state. Starts loading [start] at once. A new [open] abandons any earlier one still under way:
 * its late answer is ignored.
 */
@Stable
class FolderState(
    val root: String,
    start: String,
    private val scope: CoroutineScope,
    private val list: suspend (String) -> Result<FolderPage>,
) {
    var path: String by mutableStateOf(start)
        private set
    var page: FolderPage? by mutableStateOf(null)
        private set
    var loading: Boolean by mutableStateOf(false)
        private set
    var trouble: Trouble? by mutableStateOf(null)
        private set

    /** Whether [path] is [root], ignoring any trailing `/`. */
    val atRoot: Boolean get() = samePath(path, root)

    private var job: Job? = null
    private var attempt = 0

    init { load(start) }

    fun open(path: String) {
        this.path = path
        load(path)
    }

    fun up() {
        if (atRoot) return
        open(parentPath(path))
    }

    fun retry() = load(path)

    private fun load(asked: String) {
        val mine = ++attempt
        job?.cancel()
        loading = true
        trouble = null
        job = scope.launch {
            val result = try {
                list(asked)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Throwable) {
                Result.failure(e)
            }
            if (mine != attempt) return@launch
            result.fold(
                onSuccess = {
                    page = it
                    path = it.path
                    trouble = null
                },
                onFailure = {
                    if (it is CancellationException && mine != attempt) return@launch
                    page = null
                    trouble = troubleOf(it)
                },
            )
            loading = false
        }
    }
}
