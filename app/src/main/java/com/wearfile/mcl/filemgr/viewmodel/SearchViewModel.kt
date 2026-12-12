package com.wearfile.mcl.filemgr.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.wearfile.mcl.filemgr.StorageAccess
import com.wearfile.mcl.filemgr.search.IndexSearcher
import com.wearfile.mcl.filemgr.search.SearchIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class SearchHitUi(
    val name: String,
    val path: String,
    val parentPath: String,
    val parentRel: String,
    val isDirectory: Boolean,
    val positions: IntArray,
    val size: Long,
    val lastModified: Long
)

data class SearchUiState(
    val query: String = "",
    val hits: List<SearchHitUi> = emptyList(),
    val searching: Boolean = false,
    val indexing: Boolean = false,
    val indexed: Int = 0,
    val truncated: Boolean = false,
    val scopeName: String = ""
)

@OptIn(FlowPreview::class)
class SearchViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {

    private val rootPath = StorageAccess.root(app).absolutePath
    val scopePath: String = handle.get<String>("path")?.takeIf { it.isNotBlank() } ?: rootPath

    private val query = MutableStateFlow("")
    private val _state = MutableStateFlow(
        SearchUiState(scopeName = if (scopePath == rootPath) "" else File(scopePath).name)
    )
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    init {
        SearchIndex.ensure(File(rootPath))

        viewModelScope.launch {
            SearchIndex.status.collect { st ->
                _state.update { it.copy(indexing = st.building, indexed = st.count, truncated = st.truncated) }
            }
        }
        viewModelScope.launch {
            combine(query.debounce(80), SearchIndex.snapshot) { q, snap -> q to snap }
                .collectLatest { (q, snap) ->
                    if (q.isBlank()) {
                        _state.update { it.copy(hits = emptyList(), searching = false) }
                        return@collectLatest
                    }
                    _state.update { it.copy(searching = true) }
                    val showHidden = getApplication<Application>()
                        .getSharedPreferences("wearfile_prefs", Context.MODE_PRIVATE)
                        .getBoolean("show_hidden", false)
                    val hits = withContext(Dispatchers.Default) {
                        IndexSearcher.search(snap, q, scopePath, showHidden, LIMIT) { !isActive }
                    }
                    if (hits != null) {
                        val ui = withContext(Dispatchers.IO) {
                            val searchContext = currentCoroutineContext()
                            hits.mapNotNull { h ->
                                searchContext.ensureActive()
                                val parent = snap.parentPath(h.index)
                                val name = snap.name(h.index)
                                val f = File(parent, name)
                                val attrs = try {
                                    java.nio.file.Files.readAttributes(f.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java)
                                } catch (_: java.io.IOException) { null } catch (_: SecurityException) { null }
                                if (attrs == null) null
                                else SearchHitUi(
                                    name = name,
                                    path = f.absolutePath,
                                    parentPath = parent,
                                    parentRel = parent.removePrefix(scopePath).trim('/'),
                                    isDirectory = attrs.isDirectory,
                                    positions = h.positions,
                                    size = if (attrs.isDirectory) 0L else attrs.size(),
                                    lastModified = attrs.lastModifiedTime().toMillis()
                                )
                            }
                        }
                        _state.update { it.copy(hits = ui, searching = false) }
                    }
                }
        }
    }

    fun setQuery(q: String) {
        query.value = q
        _state.update { it.copy(query = q) }
    }

    companion object {
        private const val LIMIT = 60
    }
}
