package com.omniscan.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.omniscan.app.data.model.Folder
import com.omniscan.app.data.model.ScanDocument
import com.omniscan.app.data.model.SortOrder
import com.omniscan.app.data.repository.ScanRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 文档管理首页的完整 UI 状态。
 *
 * [selectedFolderId] 为 null 表示“全部文档”；[selectedDocumentIds] 仅包含当前可见列表中的文档。
 */
data class HomeUiState(
    val folders: List<Folder> = emptyList(),
    val documents: List<ScanDocument> = emptyList(),
    val selectedFolderId: Long? = null,
    val searchQuery: String = "",
    val sortOrder: SortOrder = SortOrder.UPDATED_DESC,
    val isGridView: Boolean = true,
    val isLoading: Boolean = true,
    val isBusy: Boolean = false,
    val isSelectionMode: Boolean = false,
    val selectedDocumentIds: Set<Long> = emptySet(),
    val message: String? = null,
    val pendingOpenDocumentId: Long? = null,
) {
    val selectedCount: Int get() = selectedDocumentIds.size
    val allVisibleSelected: Boolean
        get() = documents.isNotEmpty() && documents.all { it.id in selectedDocumentIds }
    val isSearching: Boolean get() = searchQuery.isNotBlank()
    val selectedFolder: Folder? get() = folders.firstOrNull { it.id == selectedFolderId }
}

/**
 * 首页 ViewModel：负责文件夹/文档的响应式查询、搜索防抖、排序、视图切换与多选批量操作。
 *
 * 搜索词直接交给 [ScanRepository.observeDocuments]，由仓库按标题、标签与 OCR 全文过滤。
 */
class HomeViewModel(
    private val repository: ScanRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        observeFolders()
        observeDocuments()
    }

    private fun observeFolders() {
        viewModelScope.launch {
            flow { emitAll(repository.observeFolders()) }
                .catch { throwable ->
                    _uiState.update {
                        it.copy(message = "加载文件夹失败：${throwable.readableMessage()}")
                    }
                }
                .collect { folders ->
                    _uiState.update { it.copy(folders = folders) }
                }
        }
    }

    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    private fun observeDocuments() {
        viewModelScope.launch {
            val folderFlow = _uiState.map { it.selectedFolderId }.distinctUntilChanged()
            val queryFlow = _uiState.map { it.searchQuery }.debounce(SEARCH_DEBOUNCE_MS).distinctUntilChanged()
            val sortFlow = _uiState.map { it.sortOrder }.distinctUntilChanged()

            combine(folderFlow, queryFlow, sortFlow) { folderId, query, sortOrder ->
                DocumentQuery(folderId, query.trim(), sortOrder)
            }
                .flatMapLatest { query ->
                    repository.observeDocuments(
                        folderId = query.folderId,
                        query = query.query,
                        sortOrder = query.sortOrder,
                    )
                }
                .catch { throwable ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            message = "加载文档失败：${throwable.readableMessage()}",
                        )
                    }
                }
                .collect { documents ->
                    val visibleIds = documents.mapTo(HashSet(documents.size)) { it.id }
                    _uiState.update { state ->
                        val validSelection = state.selectedDocumentIds.intersect(visibleIds)
                        state.copy(
                            documents = documents,
                            isLoading = false,
                            selectedDocumentIds = validSelection,
                            isSelectionMode = state.isSelectionMode && validSelection.isNotEmpty(),
                        )
                    }
                }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 搜索 / 排序 / 视图 / 文件夹筛选
    // ---------------------------------------------------------------------------------------------

    fun onSearchQueryChange(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun clearSearch() {
        _uiState.update { it.copy(searchQuery = "") }
    }

    fun onSortOrderChange(sortOrder: SortOrder) {
        _uiState.update { it.copy(sortOrder = sortOrder) }
    }

    fun toggleViewMode() {
        _uiState.update { it.copy(isGridView = !it.isGridView) }
    }

    fun setGridView(grid: Boolean) {
        _uiState.update { it.copy(isGridView = grid) }
    }

    fun selectFolder(folderId: Long?) {
        if (_uiState.value.selectedFolderId == folderId) return
        _uiState.update {
            it.copy(
                selectedFolderId = folderId,
                selectedDocumentIds = emptySet(),
                isSelectionMode = false,
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 多选模式
    // ---------------------------------------------------------------------------------------------

    /** 长按文档卡片进入多选；已处于多选模式时等价于切换该文档的选中态。 */
    fun onDocumentLongPressed(documentId: Long) {
        _uiState.update { state ->
            if (state.isSelectionMode) {
                val updated = if (documentId in state.selectedDocumentIds) {
                    state.selectedDocumentIds - documentId
                } else {
                    state.selectedDocumentIds + documentId
                }
                state.copy(
                    selectedDocumentIds = updated,
                    isSelectionMode = updated.isNotEmpty(),
                )
            } else {
                state.copy(
                    isSelectionMode = true,
                    selectedDocumentIds = state.selectedDocumentIds + documentId,
                )
            }
        }
    }

    fun toggleDocumentSelection(documentId: Long) {
        val state = _uiState.value
        if (!state.isSelectionMode) return
        val updated = if (documentId in state.selectedDocumentIds) {
            state.selectedDocumentIds - documentId
        } else {
            state.selectedDocumentIds + documentId
        }
        _uiState.update {
            it.copy(
                selectedDocumentIds = updated,
                isSelectionMode = updated.isNotEmpty(),
            )
        }
    }

    fun toggleSelectAll() {
        _uiState.update { state ->
            if (state.documents.isEmpty()) {
                state.copy(selectedDocumentIds = emptySet(), isSelectionMode = false)
            } else if (state.allVisibleSelected) {
                state.copy(selectedDocumentIds = emptySet(), isSelectionMode = false)
            } else {
                state.copy(
                    isSelectionMode = true,
                    selectedDocumentIds = state.documents.mapTo(LinkedHashSet(state.documents.size)) { it.id },
                )
            }
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedDocumentIds = emptySet(), isSelectionMode = false) }
    }

    // ---------------------------------------------------------------------------------------------
    // 文件夹操作
    // ---------------------------------------------------------------------------------------------

    fun createFolder(name: String, colorHex: Long) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            showMessage("请输入文件夹名称")
            return
        }
        runOperation {
            val folderId = repository.createFolder(trimmed, colorHex).id
            _uiState.update { it.copy(selectedFolderId = folderId) }
            _uiState.update { it.copy(message = "文件夹「$trimmed」已创建") }
        }
    }

    fun renameFolder(folderId: Long, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) {
            showMessage("文件夹名称不能为空")
            return
        }
        runOperation {
            repository.renameFolder(folderId, trimmed)
            _uiState.update { it.copy(message = "文件夹已重命名为「$trimmed」") }
        }
    }

    fun deleteFolder(folderId: Long) {
        runOperation {
            repository.deleteFolder(folderId)
            _uiState.update { state ->
                state.copy(
                    selectedFolderId = if (state.selectedFolderId == folderId) null else state.selectedFolderId,
                    message = "文件夹已删除，其中的文档已移至未分类",
                )
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 文档批量操作与置顶
    // ---------------------------------------------------------------------------------------------

    fun togglePin(document: ScanDocument) {
        val pinned = !document.isPinned
        runOperation {
            repository.togglePinDocument(document.id, pinned)
            _uiState.update {
                it.copy(message = if (pinned) "已置顶「${document.title}」" else "已取消置顶")
            }
        }
    }

    fun moveSelectedDocuments(folderId: Long?) {
        val state = _uiState.value
        val ids = state.documents.filter { it.id in state.selectedDocumentIds }.map { it.id }
        if (ids.isEmpty()) return
        val targetName = state.folders.firstOrNull { it.id == folderId }?.name ?: "未分类"
        runOperation {
            repository.moveDocumentsToFolder(ids, folderId)
            _uiState.update {
                it.copy(
                    selectedDocumentIds = emptySet(),
                    isSelectionMode = false,
                    message = "已将 ${ids.size} 份文档移至「$targetName」",
                )
            }
        }
    }

    fun mergeSelectedDocuments(newTitle: String) {
        val title = newTitle.trim()
        if (title.isEmpty()) {
            showMessage("请输入新文档标题")
            return
        }
        val state = _uiState.value
        val ids = state.documents.filter { it.id in state.selectedDocumentIds }.map { it.id }
        if (ids.size < 2) {
            showMessage("请至少选择两份文档进行合并")
            return
        }
        runOperation {
            val mergedId = repository.mergeDocuments(ids, title).id
            _uiState.update {
                it.copy(
                    selectedDocumentIds = emptySet(),
                    isSelectionMode = false,
                    pendingOpenDocumentId = mergedId,
                    message = "已合并为「$title」",
                )
            }
        }
    }

    fun deleteSelectedDocuments() {
        val state = _uiState.value
        val ids = state.documents.filter { it.id in state.selectedDocumentIds }.map { it.id }
        if (ids.isEmpty()) return
        runOperation {
            repository.deleteDocuments(ids)
            _uiState.update {
                it.copy(
                    selectedDocumentIds = emptySet(),
                    isSelectionMode = false,
                    message = "已删除 ${ids.size} 份文档",
                )
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 一次性消息 / 导航
    // ---------------------------------------------------------------------------------------------

    fun showMessage(message: String) {
        _uiState.update { it.copy(message = message) }
    }

    fun consumeMessage(message: String) {
        _uiState.update { state ->
            if (state.message == message) state.copy(message = null) else state
        }
    }

    fun consumePendingOpenDocument() {
        _uiState.update { it.copy(pendingOpenDocumentId = null) }
    }

    // ---------------------------------------------------------------------------------------------
    // 内部工具
    // ---------------------------------------------------------------------------------------------

    private fun runOperation(block: suspend () -> Unit) {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(isBusy = true) }
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                _uiState.update {
                    it.copy(message = "操作失败：${throwable.readableMessage()}")
                }
            } finally {
                _uiState.update { it.copy(isBusy = false) }
            }
        }
    }

    private fun Throwable.readableMessage(): String =
        message?.takeIf { it.isNotBlank() } ?: "请稍后重试"

    private data class DocumentQuery(
        val folderId: Long?,
        val query: String,
        val sortOrder: SortOrder,
    )

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 220L

        fun factory(repository: ScanRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(HomeViewModel::class.java)) {
                        return HomeViewModel(repository) as T
                    }
                    throw IllegalArgumentException("未知的 ViewModel 类型：${modelClass.name}")
                }
            }
    }
}
