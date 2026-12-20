package com.omniscan.app.data.repository

import android.graphics.Bitmap
import androidx.room.withTransaction
import com.omniscan.app.data.db.DocumentDao
import com.omniscan.app.data.db.DocumentEntity
import com.omniscan.app.data.db.FolderDao
import com.omniscan.app.data.db.FolderEntity
import com.omniscan.app.data.db.OmniScanDatabase
import com.omniscan.app.data.db.PageDao
import com.omniscan.app.data.db.PageEntity
import com.omniscan.app.data.db.SignatureDao
import com.omniscan.app.data.db.SignatureEntity
import com.omniscan.app.data.db.buildLikePattern
import com.omniscan.app.data.db.cornerPointsToJson
import com.omniscan.app.data.db.toDomain
import com.omniscan.app.data.db.toEntity
import com.omniscan.app.data.model.CornerPoints
import com.omniscan.app.data.model.FilterType
import com.omniscan.app.data.model.Folder
import com.omniscan.app.data.model.ScanDocument
import com.omniscan.app.data.model.ScanPage
import com.omniscan.app.data.model.SignatureItem
import com.omniscan.app.data.model.SortOrder
import com.omniscan.app.data.storage.FileStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * OmniScan 数据仓库：Room DAO + 文件存储的统一门面。
 *
 * 设计要点：
 * - **响应式读取**：`observeXxx` 返回 Room 的 [Flow]，数据库任何相关变更都会自动重发；
 * - **挂起写入**：所有增删改方法均为 `suspend`，内部切到 [Dispatchers.IO]，
 *   多表操作在 `db.withTransaction { }` 中原子执行；
 * - **文件清理**：删除文档/页面/签名时先提交数据库事务，再删除「已无任何数据库行引用」的
 *   图片文件（同时检查 pages / documents.coverImagePath / signatures 三处引用），
 *   因此 [mergeDocuments] 共享同一图片路径时也不会误删仍在使用的文件；
 * - **排序/搜索**：排序与「置顶优先」由 DAO 的 SQL 完成；搜索为标题、标签、页面 OCR 文本的
 *   LIKE 子串匹配（`%`、`_` 按字面量处理），空查询等价于不过滤；
 * - **文件夹筛选**：`folderId = null` 表示全部文档；未分类文档用 `observeUncategorizedDocuments`。
 */
class ScanRepository(
    private val db: OmniScanDatabase,
    val storage: FileStorageManager,
) {

    private val folderDao: FolderDao = db.folderDao()
    private val documentDao: DocumentDao = db.documentDao()
    private val pageDao: PageDao = db.pageDao()
    private val signatureDao: SignatureDao = db.signatureDao()

    // =====================================================================
    // 响应式读取（Flow）
    // =====================================================================

    /** 全部文件夹（按名称排序），带每个文件夹下的文档数量。 */
    fun observeFolders(): Flow<List<Folder>> =
        folderDao.observeAllWithCount().map { rows -> rows.map { it.toDomain() } }

    /** 单个文件夹（带文档数量）；不存在时发射 `null`。 */
    fun observeFolder(folderId: Long): Flow<Folder?> =
        folderDao.observeWithCount(folderId).map { it?.toDomain() }

    /**
     * 文档列表（置顶优先），支持按文件夹筛选与标题/标签/OCR 全文搜索。
     *
     * @param folderId `null` = 全部文档；非 `null` = 仅该文件夹。
     * @param query 搜索词；空串/空白 = 不过滤。
     * @param sortOrder 排序方式（置顶始终优先）。
     */
    fun observeDocuments(
        folderId: Long? = null,
        query: String = "",
        sortOrder: SortOrder = SortOrder.UPDATED_DESC,
    ): Flow<List<ScanDocument>> =
        documentDao.observeDocuments(folderId, buildLikePattern(query), sortRank(sortOrder))
            .map { rows -> rows.map { it.toDomain() } }

    /** 某文件夹下的文档（[observeDocuments] 的具名别名）。 */
    fun observeFolderDocuments(
        folderId: Long,
        query: String = "",
        sortOrder: SortOrder = SortOrder.UPDATED_DESC,
    ): Flow<List<ScanDocument>> = observeDocuments(folderId, query, sortOrder)

    /** 未分类文档（`folderId IS NULL`），支持搜索与排序。 */
    fun observeUncategorizedDocuments(
        query: String = "",
        sortOrder: SortOrder = SortOrder.UPDATED_DESC,
    ): Flow<List<ScanDocument>> =
        documentDao.observeUncategorizedDocuments(buildLikePattern(query), sortRank(sortOrder))
            .map { rows -> rows.map { it.toDomain() } }

    /** 全部文档（置顶优先）。 */
    fun observeAllDocuments(
        sortOrder: SortOrder = SortOrder.UPDATED_DESC,
    ): Flow<List<ScanDocument>> = observeDocuments(null, "", sortOrder)

    /** 搜索文档（[observeDocuments] 的具名别名）：标题 / 标签 / OCR 全文 LIKE 匹配。 */
    fun searchDocuments(
        query: String,
        folderId: Long? = null,
        sortOrder: SortOrder = SortOrder.UPDATED_DESC,
    ): Flow<List<ScanDocument>> = observeDocuments(folderId, query, sortOrder)

    /** 单个文档及其按 `pageIndex` 排好序的页面；不存在时发射 `null`。 */
    fun observeDocument(documentId: Long): Flow<ScanDocument?> =
        documentDao.observeWithPages(documentId).map { it?.toDomain() }

    /**
     * [observeDocument] 的具名别名，供详情页与页面编辑器使用。
     * 返回带完整有序页面的文档；文档不存在时发射 `null`。
     */
    fun observeDocumentWithPages(documentId: Long): Flow<ScanDocument?> =
        observeDocument(documentId)

    /** 文档页面的响应式列表（按 `pageIndex ASC, id ASC`）。 */
    fun observePages(documentId: Long): Flow<List<ScanPage>> =
        pageDao.observeByDocument(documentId).map { rows -> rows.map { it.toDomain() } }

    /** 签名库（最新签名在前）。 */
    fun observeSignatures(): Flow<List<SignatureItem>> =
        signatureDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    // =====================================================================
    // 一次性读取（suspend）
    // =====================================================================

    suspend fun getFolders(): List<Folder> = withContext(Dispatchers.IO) {
        folderDao.getAllWithCount().map { it.toDomain() }
    }

    suspend fun getFolder(folderId: Long): Folder? = withContext(Dispatchers.IO) {
        folderDao.getWithCount(folderId)?.toDomain()
    }

    /** [observeDocuments] 的一次性版本。 */
    suspend fun getDocuments(
        folderId: Long? = null,
        query: String = "",
        sortOrder: SortOrder = SortOrder.UPDATED_DESC,
    ): List<ScanDocument> = withContext(Dispatchers.IO) {
        documentDao.getDocuments(folderId, buildLikePattern(query), sortRank(sortOrder))
            .map { it.toDomain() }
    }

    /** [observeUncategorizedDocuments] 的一次性版本。 */
    suspend fun getUncategorizedDocuments(
        query: String = "",
        sortOrder: SortOrder = SortOrder.UPDATED_DESC,
    ): List<ScanDocument> = withContext(Dispatchers.IO) {
        documentDao.getUncategorizedDocuments(buildLikePattern(query), sortRank(sortOrder))
            .map { it.toDomain() }
    }

    /** 单个文档（含按序页面）；不存在返回 `null`。 */
    suspend fun getDocument(documentId: Long): ScanDocument? = withContext(Dispatchers.IO) {
        documentDao.getWithPages(documentId)?.toDomain()
    }

    suspend fun getPages(documentId: Long): List<ScanPage> = withContext(Dispatchers.IO) {
        pageDao.getByDocument(documentId).map { it.toDomain() }
    }

    suspend fun getPage(pageId: Long): ScanPage? = withContext(Dispatchers.IO) {
        pageDao.getById(pageId)?.toDomain()
    }

    suspend fun getSignatures(): List<SignatureItem> = withContext(Dispatchers.IO) {
        signatureDao.getAll().map { it.toDomain() }
    }

    suspend fun getSignature(signatureId: Long): SignatureItem? = withContext(Dispatchers.IO) {
        signatureDao.getById(signatureId)?.toDomain()
    }

    // =====================================================================
    // 文件夹管理
    // =====================================================================

    /**
     * 新建文件夹。
     *
     * @throws IllegalArgumentException 名称为空白。
     */
    suspend fun createFolder(
        name: String,
        colorHex: Long = DEFAULT_FOLDER_COLOR,
    ): Folder = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "文件夹名称不能为空" }
        val entity = FolderEntity(
            name = cleanName,
            colorHex = colorHex,
            createdAt = System.currentTimeMillis(),
        )
        val id = folderDao.insert(entity)
        entity.copy(id = id).toDomain(documentCount = 0)
    }

    /** 更新文件夹名称/颜色（`createdAt` 保持不变）；文件夹不存在返回 `false`。 */
    suspend fun updateFolder(folder: Folder): Boolean = withContext(Dispatchers.IO) {
        val cleanName = folder.name.trim()
        require(cleanName.isNotEmpty()) { "文件夹名称不能为空" }
        val existing = folderDao.getById(folder.id) ?: return@withContext false
        folderDao.update(existing.copy(name = cleanName, colorHex = folder.colorHex)) > 0
    }

    suspend fun renameFolder(folderId: Long, name: String): Boolean = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "文件夹名称不能为空" }
        folderDao.rename(folderId, cleanName) > 0
    }

    suspend fun setFolderColor(folderId: Long, colorHex: Long): Boolean = withContext(Dispatchers.IO) {
        folderDao.updateColor(folderId, colorHex) > 0
    }

    /** 删除文件夹；其中的文档不会被删除，而是变为未分类（外键 SET_NULL）。 */
    suspend fun deleteFolder(folderId: Long): Boolean = withContext(Dispatchers.IO) {
        folderDao.deleteById(folderId) > 0
    }

    // =====================================================================
    // 文档 CRUD
    // =====================================================================

    /**
     * 新建文档，可同时写入一组初始页面（按给定顺序编号 0..n-1）；首图自动设为封面。
     * 空白标题回退为 [DEFAULT_DOCUMENT_TITLE]。
     *
     * @throws IllegalArgumentException 指定的文件夹不存在。
     */
    suspend fun createDocument(
        title: String,
        folderId: Long? = null,
        tags: String = "",
        isPinned: Boolean = false,
        pages: List<ScanPage> = emptyList(),
    ): ScanDocument = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim().ifEmpty { DEFAULT_DOCUMENT_TITLE }
        val cleanTags = normalizeTags(tags)
        val now = System.currentTimeMillis()
        val newId = db.withTransaction {
            if (folderId != null) requireFolderExists(folderId)
            val documentId = documentDao.insert(
                DocumentEntity(
                    title = cleanTitle,
                    folderId = folderId,
                    coverImagePath = null,
                    pageCount = 0,
                    tags = cleanTags,
                    isPinned = isPinned,
                    createdAt = now,
                    updatedAt = now,
                )
            )
            if (pages.isNotEmpty()) {
                val entities = pages.mapIndexed { index, page ->
                    page.toEntity().copy(
                        id = 0,
                        documentId = documentId,
                        pageIndex = index,
                        createdAt = if (page.createdAt > 0L) page.createdAt else now,
                    )
                }
                pageDao.insertAll(entities)
                documentDao.updateCover(documentId, firstPageCover(entities.first()))
                documentDao.updatePageCount(documentId, entities.size)
            }
            documentId
        }
        loadDocumentOrThrow(newId)
    }

    /**
     * 整行更新文档元数据（标题、文件夹、封面、页数、标签、置顶）；`createdAt` 保留原值，
     * `updatedAt` 刷新为当前时间。文档不存在返回 `false`。
     *
     * @throws IllegalArgumentException 目标文件夹不存在。
     */
    suspend fun updateDocument(document: ScanDocument): Boolean = withContext(Dispatchers.IO) {
        val existing = documentDao.getById(document.id) ?: return@withContext false
        val targetFolderId = document.folderId
        if (targetFolderId != null && targetFolderId != existing.folderId) {
            requireFolderExists(targetFolderId)
        }
        documentDao.update(
            existing.copy(
                title = document.title.trim().ifEmpty { existing.title },
                folderId = targetFolderId,
                coverImagePath = document.coverImagePath,
                pageCount = document.pageCount,
                tags = normalizeTags(document.tags),
                isPinned = document.isPinned,
                updatedAt = System.currentTimeMillis(),
            )
        ) > 0
    }

    suspend fun renameDocument(documentId: Long, title: String): Boolean = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        require(cleanTitle.isNotEmpty()) { "文档标题不能为空" }
        documentDao.updateTitle(documentId, cleanTitle, System.currentTimeMillis()) > 0
    }

    /** 设置标签；逗号（中英文均可）分隔，自动去空白、去重。 */
    suspend fun setDocumentTags(documentId: Long, tags: String): Boolean = withContext(Dispatchers.IO) {
        documentDao.updateTags(documentId, normalizeTags(tags), System.currentTimeMillis()) > 0
    }

    /** 移动文档到指定文件夹；[folderId] 为 `null` 表示移出文件夹（未分类）。 */
    suspend fun moveDocumentToFolder(documentId: Long, folderId: Long?): Boolean = withContext(Dispatchers.IO) {
        if (folderId != null) requireFolderExists(folderId)
        documentDao.updateFolder(documentId, folderId, System.currentTimeMillis()) > 0
    }

    /**
     * 批量移动文档到指定文件夹；[folderId] 为 `null` 表示移出文件夹（未分类）。
     *
     * 自动过滤无效 id 并去重；在同一事务中更新，返回实际移动的文档数。
     *
     * @throws IllegalArgumentException 目标文件夹不存在。
     */
    suspend fun moveDocumentsToFolder(
        documentIds: Collection<Long>,
        folderId: Long?,
    ): Int = withContext(Dispatchers.IO) {
        val ids = documentIds.filter { it > 0L }.distinct()
        if (ids.isEmpty()) return@withContext 0
        db.withTransaction {
            if (folderId != null) requireFolderExists(folderId)
            val now = System.currentTimeMillis()
            var moved = 0
            for (id in ids) {
                moved += documentDao.updateFolder(id, folderId, now)
            }
            moved
        }
    }

    suspend fun setDocumentPinned(documentId: Long, isPinned: Boolean): Boolean = withContext(Dispatchers.IO) {
        documentDao.updatePinned(documentId, isPinned, System.currentTimeMillis()) > 0
    }

    /**
     * 设置文档置顶状态（[setDocumentPinned] 的界面层别名）。
     * [isPinned] 为目标状态，而不是“是否切换”。
     */
    suspend fun togglePinDocument(documentId: Long, isPinned: Boolean): Boolean =
        setDocumentPinned(documentId, isPinned)

    /** 更新封面路径（`null`/空白表示清除封面覆盖）并刷新 `updatedAt`。 */
    suspend fun updateDocumentCover(documentId: Long, coverImagePath: String?): Boolean = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        db.withTransaction {
            val updated = documentDao.updateCover(documentId, coverImagePath?.takeIf { it.isNotBlank() })
            if (updated > 0) documentDao.updateUpdatedAt(documentId, now)
            updated > 0
        }
    }

    /** 删除单个文档（级联删除页面）并清理不再被引用的图片文件。 */
    suspend fun deleteDocument(documentId: Long): Boolean = deleteDocuments(listOf(documentId)) > 0

    /**
     * 批量删除文档（自动去重、按 500 个 id 分块避免 SQLite 绑定参数上限）。
     * 数据库事务提交后再清理图片文件；返回值是实际删除的文档行数。
     */
    suspend fun deleteDocuments(documentIds: Collection<Long>): Int = withContext(Dispatchers.IO) {
        val ids = documentIds.filter { it > 0L }.distinct()
        if (ids.isEmpty()) return@withContext 0
        val candidateFiles = ArrayList<String>()
        val deleted = db.withTransaction {
            var total = 0
            for (chunk in ids.chunked(SQLITE_BIND_CHUNK)) {
                val docs = documentDao.getByIds(chunk)
                if (docs.isEmpty()) continue
                val docIds = docs.map { it.id }
                docs.forEach { doc -> doc.coverImagePath?.takeIf { it.isNotBlank() }?.let { candidateFiles.add(it) } }
                pageDao.getByDocuments(docIds).forEach { page ->
                    candidateFiles.add(page.originalImagePath)
                    candidateFiles.add(page.processedImagePath)
                }
                total += documentDao.deleteByIds(docIds)
            }
            total
        }
        if (deleted > 0) cleanupUnreferencedFiles(candidateFiles)
        deleted
    }

    // =====================================================================
    // 页面 CRUD / 重排 / 文档合并
    // =====================================================================

    suspend fun addPage(documentId: Long, page: ScanPage): ScanPage = withContext(Dispatchers.IO) {
        addPages(documentId, listOf(page)).firstOrNull() ?: error("页面添加失败")
    }

    /** 向文档末尾追加单页（[addPage] 的具名别名），返回已带数据库 id 与页序的页面。 */
    suspend fun addPageToDocument(documentId: Long, page: ScanPage): ScanPage =
        addPage(documentId, page)

    /**
     * 向文档末尾追加一组页面（按给定顺序编号），返回已带数据库 id 与新 `pageIndex` 的页面。
     * 若文档原本没有封面，则把第一张新增页设为封面；同时刷新 `pageCount` 与 `updatedAt`。
     *
     * @throws IllegalArgumentException 文档不存在。
     */
    suspend fun addPages(documentId: Long, pages: List<ScanPage>): List<ScanPage> = withContext(Dispatchers.IO) {
        if (pages.isEmpty()) return@withContext emptyList()
        db.withTransaction {
            val document = documentDao.getById(documentId)
                ?: throw IllegalArgumentException("文档不存在: $documentId")
            val now = System.currentTimeMillis()
            var nextIndex = pageDao.getMaxPageIndex(documentId) + 1
            val entities = pages.map { page ->
                page.toEntity().copy(
                    id = 0,
                    documentId = documentId,
                    pageIndex = nextIndex++,
                    createdAt = if (page.createdAt > 0L) page.createdAt else now,
                )
            }
            val ids = pageDao.insertAll(entities)
            val cover = document.coverImagePath?.takeIf { it.isNotBlank() } ?: firstPageCover(entities.first())
            documentDao.updateCover(documentId, cover)
            documentDao.updatePageCount(documentId, pageDao.countByDocument(documentId))
            documentDao.updateUpdatedAt(documentId, now)
            entities.mapIndexed { index, entity -> entity.copy(id = ids[index]).toDomain() }
        }
    }

    /**
     * 更新整页记录（元数据、编辑参数、OCR 文本、图片路径、页序）。
     * `documentId` 与 `createdAt` 以数据库现有值为准，不能通过本方法把页面挪到别的文档；
     * 成功后刷新所属文档的 `updatedAt`。页面不存在返回 `false`。
     */
    suspend fun updatePage(page: ScanPage): Boolean = withContext(Dispatchers.IO) {
        if (page.id <= 0L) return@withContext false
        db.withTransaction {
            val existing = pageDao.getById(page.id) ?: return@withTransaction false
            val updated = pageDao.update(
                page.toEntity().copy(
                    documentId = existing.documentId,
                    createdAt = existing.createdAt,
                )
            )
            if (updated > 0) documentDao.updateUpdatedAt(existing.documentId, System.currentTimeMillis())
            updated > 0
        }
    }

    /**
     * 保存编辑器结果：处理后的图片路径、滤镜、旋转、亮度、对比度与裁剪四角。
     * 若该页的处理后图片正是文档封面，封面同步改为新路径；并刷新文档 `updatedAt`。
     */
    suspend fun updatePageEdits(
        pageId: Long,
        processedImagePath: String,
        filterType: FilterType,
        rotationDeg: Int,
        brightness: Float,
        contrast: Float,
        corners: CornerPoints = CornerPoints.FULL,
    ): Boolean = withContext(Dispatchers.IO) {
        require(processedImagePath.isNotBlank()) { "处理后图片路径不能为空" }
        val now = System.currentTimeMillis()
        db.withTransaction {
            val existing = pageDao.getById(pageId) ?: return@withTransaction false
            val updated = pageDao.updateEdits(
                pageId = pageId,
                processedImagePath = processedImagePath,
                filterType = filterType,
                rotationDeg = rotationDeg,
                brightness = brightness,
                contrast = contrast,
                cornersJson = cornerPointsToJson(corners),
            )
            if (updated > 0) {
                val document = documentDao.getById(existing.documentId)
                if (document != null &&
                    document.coverImagePath == existing.processedImagePath &&
                    existing.processedImagePath != processedImagePath
                ) {
                    documentDao.updateCover(existing.documentId, processedImagePath)
                }
                documentDao.updateUpdatedAt(existing.documentId, now)
            }
            updated > 0
        }
    }

    /** 写入单页 OCR 全文（同时让文档的 `updatedAt` 前进，使搜索/排序结果及时刷新）。 */
    suspend fun updatePageOcrText(pageId: Long, ocrText: String): Boolean = withContext(Dispatchers.IO) {
        db.withTransaction {
            val existing = pageDao.getById(pageId) ?: return@withTransaction false
            val updated = pageDao.updateOcrText(pageId, ocrText)
            if (updated > 0) documentDao.updateUpdatedAt(existing.documentId, System.currentTimeMillis())
            updated > 0
        }
    }

    /** 删除单个页面并清理不再被引用的图片文件。 */
    suspend fun deletePage(pageId: Long): Boolean = deletePages(listOf(pageId)) > 0

    /**
     * 批量删除页面：按所属文档分组删除，随后把每个受影响文档的剩余页面重新编号为 0..n-1、
     * 修正封面（若封面正是被删页的图片则回退到新的第一页）与 `pageCount`，并刷新 `updatedAt`。
     * 事务提交后清理不再被任何表引用的图片文件。返回实际删除的页面行数。
     */
    suspend fun deletePages(pageIds: Collection<Long>): Int = withContext(Dispatchers.IO) {
        val ids = pageIds.filter { it > 0L }.distinct()
        if (ids.isEmpty()) return@withContext 0
        val removedPaths = ArrayList<String>()
        val deleted = db.withTransaction {
            var total = 0
            for (chunk in ids.chunked(SQLITE_BIND_CHUNK)) {
                val pages = pageDao.getByIds(chunk)
                if (pages.isEmpty()) continue
                for ((documentId, docPages) in pages.groupBy { it.documentId }) {
                    val idsInDocument = docPages.map { it.id }
                    val paths = docPages
                        .flatMap { listOf(it.originalImagePath, it.processedImagePath) }
                        .filter { it.isNotBlank() }
                        .toSet()
                    val removed = pageDao.deleteByIds(idsInDocument)
                    if (removed <= 0) continue
                    total += removed
                    removedPaths.addAll(paths)
                    val remaining = pageDao.getByDocument(documentId)
                    remaining.forEachIndexed { index, page ->
                        if (page.pageIndex != index) pageDao.updatePageIndex(page.id, index)
                    }
                    refreshDocumentAfterPageRemoval(documentId, remaining, paths, System.currentTimeMillis())
                }
            }
            total
        }
        if (deleted > 0) cleanupUnreferencedFiles(removedPaths)
        deleted
    }

    /**
     * 页面重排：给定文档的完整页面 id 顺序（长度与集合必须与当前页面完全一致），
     * 按新顺序把 `pageIndex` 重写为 0..n-1，刷新文档 `updatedAt`，并返回重排后的页面列表。
     *
     * @throws IllegalArgumentException 列表与当前文档页面不一致（缺页/多页/重复/跨文档）。
     */
    suspend fun reorderPages(documentId: Long, orderedPageIds: List<Long>): List<ScanPage> = withContext(Dispatchers.IO) {
        db.withTransaction {
            val existing = pageDao.getByDocument(documentId)
            val existingIds = existing.map { it.id }
            val requested = orderedPageIds.toSet()
            if (orderedPageIds.size != existingIds.size || requested != existingIds.toSet()) {
                throw IllegalArgumentException("页面列表与文档当前页面不一致，请刷新后重试")
            }
            orderedPageIds.forEachIndexed { index, pageId ->
                pageDao.updatePageIndex(pageId, index)
            }
            documentDao.updateUpdatedAt(documentId, System.currentTimeMillis())
        }
        pageDao.getByDocument(documentId).map { it.toDomain() }
    }

    /**
     * 把页面从 [fromIndex] 移动到 [toIndex]（0 起算，移动后该页位于 `toIndex`）。
     * 索引越界抛 [IllegalArgumentException]；返回重排后的页面列表。
     */
    suspend fun movePage(documentId: Long, fromIndex: Int, toIndex: Int): List<ScanPage> = withContext(Dispatchers.IO) {
        val ids = pageDao.getByDocument(documentId).map { it.id }.toMutableList()
        if (ids.isEmpty()) return@withContext emptyList()
        if (fromIndex !in ids.indices) throw IllegalArgumentException("起始页序号越界: $fromIndex")
        if (toIndex !in ids.indices) throw IllegalArgumentException("目标页序号越界: $toIndex")
        if (fromIndex != toIndex) {
            val moved = ids.removeAt(fromIndex)
            ids.add(toIndex, moved)
        }
        reorderPages(documentId, ids)
    }

    /**
     * 合并多个文档为一个新文档。
     *
     * - 按 [documentIds] 给定顺序拼接每个文档的页面（各文档内部按 `pageIndex` 排序）；
     * - 新文档标题：显式 [title]，否则为第一个文档标题 + "（合并）"；
     * - 新文档文件夹：显式 [folderId]，否则沿用第一个文档的文件夹；
     * - 标签取各文档标签并集（去重），任一源文档置顶则新文档置顶；
     * - `deleteSourceDocuments = true`（默认）：页面行直接迁入新文档（保留页面 id 与 OCR 文本），
     *   随后删除源文档行；`false`：复制页面行，源文档保持不变（图片路径共享，后续删除有引用检查）；
     * - 封面对齐合并后第一页的图片；整个过程在单个事务中完成。
     *
     * @return 合并后重新读取的完整新文档（含有序页面）。
     * @throws IllegalArgumentException 去重后不足两个文档、文档不存在或文件夹不存在。
     */
    suspend fun mergeDocuments(
        documentIds: List<Long>,
        title: String? = null,
        folderId: Long? = null,
        deleteSourceDocuments: Boolean = true,
    ): ScanDocument = withContext(Dispatchers.IO) {
        val ids = documentIds.distinct()
        require(ids.size >= 2) { "至少选择两个文档进行合并" }
        val newId = db.withTransaction {
            val sources = ids.map { id ->
                documentDao.getWithPages(id)?.toDomain() ?: throw IllegalArgumentException("文档不存在: $id")
            }
            if (folderId != null) requireFolderExists(folderId)
            val now = System.currentTimeMillis()
            val mergedTitle = title?.trim()?.takeIf { it.isNotEmpty() }
                ?: (sources.first().title.trim().ifEmpty { DEFAULT_DOCUMENT_TITLE } + MERGED_TITLE_SUFFIX)
            val mergedFolderId = folderId ?: sources.first().folderId
            val mergedTags = normalizeTags(sources.joinToString(",") { it.tags })
            val mergedPinned = sources.any { it.isPinned }

            val createdId = documentDao.insert(
                DocumentEntity(
                    title = mergedTitle,
                    folderId = mergedFolderId,
                    coverImagePath = null,
                    pageCount = 0,
                    tags = mergedTags,
                    isPinned = mergedPinned,
                    createdAt = now,
                    updatedAt = now,
                )
            )

            var nextIndex = 0
            var cover: String? = null
            for (source in sources) {
                for (page in source.pages) {
                    if (deleteSourceDocuments) {
                        pageDao.movePage(page.id, createdId, nextIndex)
                    } else {
                        pageDao.insert(
                            page.toEntity().copy(
                                id = 0,
                                documentId = createdId,
                                pageIndex = nextIndex,
                            )
                        )
                    }
                    if (cover == null) {
                        cover = page.processedImagePath.ifBlank { page.originalImagePath }
                    }
                    nextIndex++
                }
            }
            if (cover == null) cover = sources.first().coverImagePath
            documentDao.updateCover(createdId, cover)
            documentDao.updatePageCount(createdId, nextIndex)

            if (deleteSourceDocuments) {
                sources.forEach { source -> documentDao.deleteById(source.id) }
            }
            createdId
        }
        loadDocumentOrThrow(newId)
    }

    /**
     * 把若干源文档的页面追加到已有目标文档末尾，并删除（默认）或保留源文档。
     * 目标文档原有的 `pageIndex` 保持不变，追加页从 `max(pageIndex)+1` 起编号；
     * 目标原本没有封面时用追加的第一页补上。返回更新后的目标文档。
     *
     * @throws IllegalArgumentException 没有可合并的源文档、目标/源文档或文件夹不存在。
     */
    suspend fun mergeIntoDocument(
        targetDocumentId: Long,
        sourceDocumentIds: List<Long>,
        deleteSourceDocuments: Boolean = true,
    ): ScanDocument = withContext(Dispatchers.IO) {
        val ids = sourceDocumentIds.filter { it != targetDocumentId }.distinct()
        require(ids.isNotEmpty()) { "请至少选择一个要合并进来的文档" }
        db.withTransaction {
            val target = documentDao.getById(targetDocumentId)
                ?: throw IllegalArgumentException("目标文档不存在: $targetDocumentId")
            val sources = ids.map { id ->
                documentDao.getWithPages(id)?.toDomain() ?: throw IllegalArgumentException("文档不存在: $id")
            }
            val now = System.currentTimeMillis()
            var nextIndex = pageDao.getMaxPageIndex(targetDocumentId) + 1
            var firstImage: String? = null
            for (source in sources) {
                for (page in source.pages) {
                    if (deleteSourceDocuments) {
                        pageDao.movePage(page.id, targetDocumentId, nextIndex)
                    } else {
                        pageDao.insert(
                            page.toEntity().copy(
                                id = 0,
                                documentId = targetDocumentId,
                                pageIndex = nextIndex,
                            )
                        )
                    }
                    if (firstImage == null) {
                        firstImage = page.processedImagePath.ifBlank { page.originalImagePath }
                    }
                    nextIndex++
                }
            }
            val existingCover = target.coverImagePath?.takeIf { it.isNotBlank() }
            val cover = existingCover ?: firstImage ?: sources.first().coverImagePath
            documentDao.updateCover(targetDocumentId, cover)
            documentDao.updatePageCount(targetDocumentId, pageDao.countByDocument(targetDocumentId))
            documentDao.updateUpdatedAt(targetDocumentId, now)
            if (deleteSourceDocuments) {
                ids.forEach { sourceId -> documentDao.deleteById(sourceId) }
            }
        }
        loadDocumentOrThrow(targetDocumentId)
    }

    // =====================================================================
    // 签名库管理
    // =====================================================================

    /**
     * 保存手绘签名的位图到签名库：先由 [FileStorageManager.saveSignatureBitmap] 落盘 PNG，
     * 再插入数据库；数据库写入失败时会回滚删除刚写出的文件。
     *
     * @throws java.io.IOException 位图保存失败。
     */
    suspend fun saveSignature(name: String, bitmap: Bitmap): SignatureItem = withContext(Dispatchers.IO) {
        val cleanName = name.trim().ifEmpty { DEFAULT_SIGNATURE_NAME }
        val imagePath = storage.saveSignatureBitmap(bitmap)
        try {
            val entity = SignatureEntity(
                name = cleanName,
                imagePath = imagePath,
                createdAt = System.currentTimeMillis(),
            )
            val id = signatureDao.insert(entity)
            entity.copy(id = id).toDomain()
        } catch (t: Throwable) {
            storage.deleteFileQuietly(imagePath)
            throw t
        }
    }

    /** 用已有图片路径新建签名记录（例如调用方已自行保存到 `signatures/` 目录）。 */
    suspend fun createSignature(name: String, imagePath: String): SignatureItem = withContext(Dispatchers.IO) {
        require(imagePath.isNotBlank()) { "签名图片路径不能为空" }
        val cleanName = name.trim().ifEmpty { DEFAULT_SIGNATURE_NAME }
        val entity = SignatureEntity(
            name = cleanName,
            imagePath = imagePath,
            createdAt = System.currentTimeMillis(),
        )
        val id = signatureDao.insert(entity)
        entity.copy(id = id).toDomain()
    }

    /**
     * 更新签名名称/图片路径；若图片路径发生变化，旧文件在不再被任何表引用时被删除。
     * 签名不存在返回 `false`。
     */
    suspend fun updateSignature(signature: SignatureItem): Boolean = withContext(Dispatchers.IO) {
        require(signature.imagePath.isNotBlank()) { "签名图片路径不能为空" }
        val existing = signatureDao.getById(signature.id) ?: return@withContext false
        val cleanName = signature.name.trim().ifEmpty { existing.name }
        val newPath = signature.imagePath.trim()
        val updated = signatureDao.update(
            existing.copy(name = cleanName, imagePath = newPath)
        ) > 0
        if (updated && existing.imagePath != newPath) {
            deleteSignatureFileIfUnreferenced(existing.imagePath)
        }
        updated
    }

    suspend fun renameSignature(signatureId: Long, name: String): Boolean = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "签名名称不能为空" }
        signatureDao.rename(signatureId, cleanName) > 0
    }

    /** 删除签名记录，并在图片不再被任何表引用时删除对应图片文件。 */
    suspend fun deleteSignature(signatureId: Long): Boolean = withContext(Dispatchers.IO) {
        val existing = signatureDao.getById(signatureId) ?: return@withContext false
        val deleted = signatureDao.deleteById(signatureId) > 0
        if (deleted) deleteSignatureFileIfUnreferenced(existing.imagePath)
        deleted
    }

    // =====================================================================
    // 内部辅助
    // =====================================================================

    /** [SortOrder] -> DAO 的 `sortRank`（0=最近修改 1=创建时间 2=名称 3=页数最多，均置顶优先）。 */
    private fun sortRank(sortOrder: SortOrder): Int = when (sortOrder) {
        SortOrder.UPDATED_DESC -> 0
        SortOrder.CREATED_DESC -> 1
        SortOrder.NAME_ASC -> 2
        SortOrder.PAGE_COUNT_DESC -> 3
    }

    /** 标签规范化：兼容中文逗号，去空白、去空项、去重后以英文逗号连接。 */
    private fun normalizeTags(raw: String): String =
        raw.replace('，', ',')
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(",")

    private fun firstPageCover(page: PageEntity): String =
        page.processedImagePath.ifBlank { page.originalImagePath }

    private suspend fun requireFolderExists(folderId: Long) {
        if (folderDao.getById(folderId) == null) {
            throw IllegalArgumentException("文件夹不存在: $folderId")
        }
    }

    private suspend fun loadDocumentOrThrow(documentId: Long): ScanDocument =
        documentDao.getWithPages(documentId)?.toDomain() ?: error("文档不存在: $documentId")

    /**
     * 删除若干页面后修正所属文档：剩余页重新连续编号由调用方完成；这里只处理空文档、
     * 封面回退、`pageCount` 与 `updatedAt`。必须在事务内调用。
     */
    private suspend fun refreshDocumentAfterPageRemoval(
        documentId: Long,
        remaining: List<PageEntity>,
        removedPaths: Set<String>,
        now: Long,
    ) {
        val document = documentDao.getById(documentId) ?: return
        if (remaining.isEmpty()) {
            documentDao.updateCover(documentId, null)
            documentDao.updatePageCount(documentId, 0)
        } else {
            val currentCover = document.coverImagePath
            val cover = if (currentCover == null || currentCover.isBlank() || currentCover in removedPaths) {
                firstPageCover(remaining.first())
            } else {
                currentCover
            }
            documentDao.updateCover(documentId, cover)
            documentDao.updatePageCount(documentId, remaining.size)
        }
        documentDao.updateUpdatedAt(documentId, now)
    }

    /**
     * 仅当图片路径在 pages / documents.coverImagePath / signatures 三张表中都不再被引用时，
     * 才交给 [FileStorageManager.deleteFileQuietly] 删除。须在数据库事务提交后调用。
     */
    private suspend fun cleanupUnreferencedFiles(paths: Collection<String?>) {
        val uniquePaths = paths.filterNotNull().filter { it.isNotBlank() }.distinct()
        for (path in uniquePaths) {
            val references = pageDao.countByImagePath(path) +
                documentDao.countByCoverPath(path) +
                signatureDao.countByImagePath(path)
            if (references == 0) {
                storage.deleteFileQuietly(path)
            }
        }
    }

    private suspend fun deleteSignatureFileIfUnreferenced(path: String) {
        if (path.isBlank()) return
        val references = signatureDao.countByImagePath(path) +
            pageDao.countByImagePath(path) +
            documentDao.countByCoverPath(path)
        if (references == 0) {
            storage.deleteFileQuietly(path)
        }
    }

    companion object {
        /** 默认文件夹颜色（ARGB）。 */
        const val DEFAULT_FOLDER_COLOR: Long = 0xFF1A73E8

        /** 新建文档时标题为空白的回退值。 */
        const val DEFAULT_DOCUMENT_TITLE: String = "未命名扫描"

        /** 新建签名时名称为空白的回退值。 */
        const val DEFAULT_SIGNATURE_NAME: String = "未命名签名"

        private const val MERGED_TITLE_SUFFIX: String = "（合并）"

        /** 单条 SQL 中 `IN (:ids)` 的最大绑定参数个数，避免超过 SQLite 的 999 上限。 */
        private const val SQLITE_BIND_CHUNK: Int = 500
    }
}
