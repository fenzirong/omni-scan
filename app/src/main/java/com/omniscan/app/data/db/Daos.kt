package com.omniscan.app.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.omniscan.app.data.model.FilterType
import kotlinx.coroutines.flow.Flow

/**
 * Room DAO 统一约定：
 * - 列表类查询统一「置顶优先」（`isPinned DESC`），其余排序键见各方法注释；
 * - `@Insert` 使用 ABORT 冲突策略，避免 REPLACE 触发外键级联删除（删除文档会连带删页）；
 * - 文档的「按文件夹筛选 + 标题/标签/OCR 全文搜索」通过预编译的 LIKE 模式参数实现，
 *   模式由 [buildLikePattern] 生成，使用 `!` 作为 ESCAPE 字符。
 */

/** 置顶优先的排序序号，与 [com.omniscan.app.data.model.SortOrder] 一一对应。 */
internal const val SORT_RANK_UPDATED_DESC = 0
internal const val SORT_RANK_CREATED_DESC = 1
internal const val SORT_RANK_NAME_ASC = 2
internal const val SORT_RANK_PAGE_COUNT_DESC = 3

/**
 * 把用户输入的搜索词转换成 `LIKE ... ESCAPE '!'` 可用的子串匹配模式。
 *
 * 空查询返回 `"%"`（匹配所有非 NULL 文本）；`!`、`%`、`_` 会被转义为字面量，
 * 因此用户输入的 `%`/`_` 不会被当作通配符。
 */
internal fun buildLikePattern(query: String): String {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return "%"
    return buildString(trimmed.length + 8) {
        append('%')
        for (ch in trimmed) {
            when (ch) {
                '!', '%', '_' -> {
                    append('!')
                    append(ch)
                }
                else -> append(ch)
            }
        }
        append('%')
    }
}

// ---------------------------------------------------------------------------
// FolderDao
// ---------------------------------------------------------------------------

@Dao
interface FolderDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(folder: FolderEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(folders: List<FolderEntity>): List<Long>

    @Update
    suspend fun update(folder: FolderEntity): Int

    @Delete
    suspend fun delete(folder: FolderEntity): Int

    /** 删除文件夹；文档的 `folderId` 通过外键 SET_NULL 自动变为未分类。 */
    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("DELETE FROM folders WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>): Int

    @Query("SELECT * FROM folders WHERE id = :id")
    suspend fun getById(id: Long): FolderEntity?

    @Query("SELECT * FROM folders WHERE id = :id")
    fun observeById(id: Long): Flow<FolderEntity?>

    /** 按文件夹 id 升序（创建顺序）。 */
    @Query("SELECT * FROM folders ORDER BY id ASC")
    suspend fun getAll(): List<FolderEntity>

    @Query("SELECT * FROM folders ORDER BY id ASC")
    fun observeAll(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders ORDER BY name COLLATE NOCASE ASC, id ASC")
    suspend fun getAllSortedByName(): List<FolderEntity>

    @Query("SELECT * FROM folders ORDER BY name COLLATE NOCASE ASC, id ASC")
    fun observeAllSortedByName(): Flow<List<FolderEntity>>

    @Query(
        """
        SELECT folders.*,
               (SELECT COUNT(*) FROM documents WHERE documents.folderId = folders.id) AS documentCount
        FROM folders
        ORDER BY folders.name COLLATE NOCASE ASC, folders.id ASC
        """
    )
    suspend fun getAllWithCount(): List<FolderWithCount>

    @Query(
        """
        SELECT folders.*,
               (SELECT COUNT(*) FROM documents WHERE documents.folderId = folders.id) AS documentCount
        FROM folders
        ORDER BY folders.name COLLATE NOCASE ASC, folders.id ASC
        """
    )
    fun observeAllWithCount(): Flow<List<FolderWithCount>>

    @Query(
        """
        SELECT folders.*,
               (SELECT COUNT(*) FROM documents WHERE documents.folderId = folders.id) AS documentCount
        FROM folders
        WHERE folders.id = :id
        """
    )
    suspend fun getWithCount(id: Long): FolderWithCount?

    @Query(
        """
        SELECT folders.*,
               (SELECT COUNT(*) FROM documents WHERE documents.folderId = folders.id) AS documentCount
        FROM folders
        WHERE folders.id = :id
        """
    )
    fun observeWithCount(id: Long): Flow<FolderWithCount?>

    @Query("UPDATE folders SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String): Int

    @Query("UPDATE folders SET colorHex = :colorHex WHERE id = :id")
    suspend fun updateColor(id: Long, colorHex: Long): Int

    @Query("SELECT COUNT(*) FROM documents WHERE folderId = :folderId")
    suspend fun countDocuments(folderId: Long): Int
}

// ---------------------------------------------------------------------------
// DocumentDao
// ---------------------------------------------------------------------------

@Dao
interface DocumentDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(document: DocumentEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(documents: List<DocumentEntity>): List<Long>

    @Update
    suspend fun update(document: DocumentEntity): Int

    @Delete
    suspend fun delete(document: DocumentEntity): Int

    /** 删除文档；其页面通过外键 CASCADE 自动删除。 */
    @Query("DELETE FROM documents WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("DELETE FROM documents WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>): Int

    @Query("SELECT * FROM documents WHERE id = :id")
    suspend fun getById(id: Long): DocumentEntity?

    @Query("SELECT * FROM documents WHERE id = :id")
    fun observeById(id: Long): Flow<DocumentEntity?>

    @Query("SELECT * FROM documents WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<DocumentEntity>

    @Transaction
    @Query("SELECT * FROM documents WHERE id = :id")
    suspend fun getWithPages(id: Long): DocumentWithPages?

    @Transaction
    @Query("SELECT * FROM documents WHERE id = :id")
    fun observeWithPages(id: Long): Flow<DocumentWithPages?>

    /**
     * 列表查询（响应式）。
     *
     * @param folderId `null` 表示不按文件夹过滤（全部文档）；否则只返回该文件夹下的文档。
     * @param pattern 由 [buildLikePattern] 生成的 LIKE 模式，`!` 为转义符。
     * @param sortRank 0=最近修改 1=创建时间 2=名称 3=页数最多（均置顶优先）。
     *
     * 搜索命中范围：标题、标签、以及该文档任意页面的 OCR 文本（子查询 `pages` 表，
     * 因此 OCR 文本更新也会触发 Flow 重新发射）。
     */
    @Query(
        """
        SELECT * FROM documents
        WHERE (:folderId IS NULL OR folderId = :folderId)
          AND (
                title LIKE :pattern ESCAPE '!'
                OR tags LIKE :pattern ESCAPE '!'
                OR EXISTS (
                    SELECT 1 FROM pages
                    WHERE pages.documentId = documents.id
                      AND pages.ocrText LIKE :pattern ESCAPE '!'
                )
              )
        ORDER BY isPinned DESC,
                 CASE WHEN :sortRank = 0 THEN updatedAt END DESC,
                 CASE WHEN :sortRank = 1 THEN createdAt END DESC,
                 CASE WHEN :sortRank = 2 THEN title END COLLATE NOCASE ASC,
                 CASE WHEN :sortRank = 3 THEN pageCount END DESC,
                 id DESC
        """
    )
    fun observeDocuments(folderId: Long?, pattern: String, sortRank: Int): Flow<List<DocumentEntity>>

    /** 未分类文档列表（`folderId IS NULL`），响应式。 */
    @Query(
        """
        SELECT * FROM documents
        WHERE folderId IS NULL
          AND (
                title LIKE :pattern ESCAPE '!'
                OR tags LIKE :pattern ESCAPE '!'
                OR EXISTS (
                    SELECT 1 FROM pages
                    WHERE pages.documentId = documents.id
                      AND pages.ocrText LIKE :pattern ESCAPE '!'
                )
              )
        ORDER BY isPinned DESC,
                 CASE WHEN :sortRank = 0 THEN updatedAt END DESC,
                 CASE WHEN :sortRank = 1 THEN createdAt END DESC,
                 CASE WHEN :sortRank = 2 THEN title END COLLATE NOCASE ASC,
                 CASE WHEN :sortRank = 3 THEN pageCount END DESC,
                 id DESC
        """
    )
    fun observeUncategorizedDocuments(pattern: String, sortRank: Int): Flow<List<DocumentEntity>>

    /** 与 [observeDocuments] 相同条件的一次性（挂起）查询。 */
    @Query(
        """
        SELECT * FROM documents
        WHERE (:folderId IS NULL OR folderId = :folderId)
          AND (
                title LIKE :pattern ESCAPE '!'
                OR tags LIKE :pattern ESCAPE '!'
                OR EXISTS (
                    SELECT 1 FROM pages
                    WHERE pages.documentId = documents.id
                      AND pages.ocrText LIKE :pattern ESCAPE '!'
                )
              )
        ORDER BY isPinned DESC,
                 CASE WHEN :sortRank = 0 THEN updatedAt END DESC,
                 CASE WHEN :sortRank = 1 THEN createdAt END DESC,
                 CASE WHEN :sortRank = 2 THEN title END COLLATE NOCASE ASC,
                 CASE WHEN :sortRank = 3 THEN pageCount END DESC,
                 id DESC
        """
    )
    suspend fun getDocuments(folderId: Long?, pattern: String, sortRank: Int): List<DocumentEntity>

    /** 与 [observeUncategorizedDocuments] 相同条件的一次性（挂起）查询。 */
    @Query(
        """
        SELECT * FROM documents
        WHERE folderId IS NULL
          AND (
                title LIKE :pattern ESCAPE '!'
                OR tags LIKE :pattern ESCAPE '!'
                OR EXISTS (
                    SELECT 1 FROM pages
                    WHERE pages.documentId = documents.id
                      AND pages.ocrText LIKE :pattern ESCAPE '!'
                )
              )
        ORDER BY isPinned DESC,
                 CASE WHEN :sortRank = 0 THEN updatedAt END DESC,
                 CASE WHEN :sortRank = 1 THEN createdAt END DESC,
                 CASE WHEN :sortRank = 2 THEN title END COLLATE NOCASE ASC,
                 CASE WHEN :sortRank = 3 THEN pageCount END DESC,
                 id DESC
        """
    )
    suspend fun getUncategorizedDocuments(pattern: String, sortRank: Int): List<DocumentEntity>

    // ---- 定向更新（封面 / 页数 / 时间戳 / 元数据） ----

    @Query("UPDATE documents SET coverImagePath = :coverImagePath WHERE id = :documentId")
    suspend fun updateCover(documentId: Long, coverImagePath: String?): Int

    @Query("UPDATE documents SET pageCount = :pageCount WHERE id = :documentId")
    suspend fun updatePageCount(documentId: Long, pageCount: Int): Int

    @Query("UPDATE documents SET updatedAt = :timestamp WHERE id = :documentId")
    suspend fun updateUpdatedAt(documentId: Long, timestamp: Long): Int

    @Query("UPDATE documents SET title = :title, updatedAt = :timestamp WHERE id = :documentId")
    suspend fun updateTitle(documentId: Long, title: String, timestamp: Long): Int

    @Query("UPDATE documents SET folderId = :folderId, updatedAt = :timestamp WHERE id = :documentId")
    suspend fun updateFolder(documentId: Long, folderId: Long?, timestamp: Long): Int

    @Query("UPDATE documents SET tags = :tags, updatedAt = :timestamp WHERE id = :documentId")
    suspend fun updateTags(documentId: Long, tags: String, timestamp: Long): Int

    @Query("UPDATE documents SET isPinned = :isPinned, updatedAt = :timestamp WHERE id = :documentId")
    suspend fun updatePinned(documentId: Long, isPinned: Boolean, timestamp: Long): Int

    /**
     * 以 `pages` 表的实际行数刷新 `pageCount` 并同步 `updatedAt`。
     */
    @Query(
        """
        UPDATE documents
        SET pageCount = (SELECT COUNT(*) FROM pages WHERE pages.documentId = :documentId),
            updatedAt = :timestamp
        WHERE id = :documentId
        """
    )
    suspend fun refreshPageCount(documentId: Long, timestamp: Long): Int

    /** 仍有多少文档把该路径作为封面（用于删除文件前的引用检查）。 */
    @Query("SELECT COUNT(*) FROM documents WHERE coverImagePath = :path")
    suspend fun countByCoverPath(path: String): Int
}

// ---------------------------------------------------------------------------
// PageDao
// ---------------------------------------------------------------------------

@Dao
interface PageDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(page: PageEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(pages: List<PageEntity>): List<Long>

    @Update
    suspend fun update(page: PageEntity): Int

    @Update
    suspend fun updateAll(pages: List<PageEntity>): Int

    @Delete
    suspend fun delete(page: PageEntity): Int

    @Query("DELETE FROM pages WHERE id = :pageId")
    suspend fun deleteById(pageId: Long): Int

    @Query("DELETE FROM pages WHERE id IN (:pageIds)")
    suspend fun deleteByIds(pageIds: List<Long>): Int

    @Query("DELETE FROM pages WHERE documentId = :documentId")
    suspend fun deleteByDocument(documentId: Long): Int

    @Query("SELECT * FROM pages WHERE id = :pageId")
    suspend fun getById(pageId: Long): PageEntity?

    @Query("SELECT * FROM pages WHERE id = :pageId")
    fun observeById(pageId: Long): Flow<PageEntity?>

    @Query("SELECT * FROM pages WHERE id IN (:pageIds)")
    suspend fun getByIds(pageIds: List<Long>): List<PageEntity>

    /** 按 `pageIndex ASC, id ASC` 返回文档的全部页面。 */
    @Query("SELECT * FROM pages WHERE documentId = :documentId ORDER BY pageIndex ASC, id ASC")
    suspend fun getByDocument(documentId: Long): List<PageEntity>

    @Query("SELECT * FROM pages WHERE documentId = :documentId ORDER BY pageIndex ASC, id ASC")
    fun observeByDocument(documentId: Long): Flow<List<PageEntity>>

    @Query("SELECT * FROM pages WHERE documentId IN (:documentIds) ORDER BY documentId ASC, pageIndex ASC, id ASC")
    suspend fun getByDocuments(documentIds: List<Long>): List<PageEntity>

    /** 文档当前最大页序号；空文档返回 -1。 */
    @Query("SELECT COALESCE(MAX(pageIndex), -1) FROM pages WHERE documentId = :documentId")
    suspend fun getMaxPageIndex(documentId: Long): Int

    @Query("SELECT COUNT(*) FROM pages WHERE documentId = :documentId")
    suspend fun countByDocument(documentId: Long): Int

    /** 重排：只更新单页的 `pageIndex`。 */
    @Query("UPDATE pages SET pageIndex = :pageIndex WHERE id = :pageId")
    suspend fun updatePageIndex(pageId: Long, pageIndex: Int): Int

    /** 合并：把页面移动到另一文档并设置新页序号。 */
    @Query("UPDATE pages SET documentId = :documentId, pageIndex = :pageIndex WHERE id = :pageId")
    suspend fun movePage(pageId: Long, documentId: Long, pageIndex: Int): Int

    @Query("UPDATE pages SET ocrText = :ocrText WHERE id = :pageId")
    suspend fun updateOcrText(pageId: Long, ocrText: String): Int

    @Query("UPDATE pages SET processedImagePath = :processedImagePath WHERE id = :pageId")
    suspend fun updateProcessedImagePath(pageId: Long, processedImagePath: String): Int

    /** 编辑器保存：滤镜、旋转、亮度、对比度、裁剪四角与处理后图片路径一次写入。 */
    @Query(
        """
        UPDATE pages
        SET filterType = :filterType,
            rotationDeg = :rotationDeg,
            brightness = :brightness,
            contrast = :contrast,
            cornersJson = :cornersJson,
            processedImagePath = :processedImagePath
        WHERE id = :pageId
        """
    )
    suspend fun updateEdits(
        pageId: Long,
        processedImagePath: String,
        filterType: FilterType,
        rotationDeg: Int,
        brightness: Float,
        contrast: Float,
        cornersJson: String,
    ): Int

    /** 仍有多少页面引用该图片路径（用于删除文件前的引用检查）。 */
    @Query("SELECT COUNT(*) FROM pages WHERE originalImagePath = :path OR processedImagePath = :path")
    suspend fun countByImagePath(path: String): Int
}

// ---------------------------------------------------------------------------
// SignatureDao
// ---------------------------------------------------------------------------

@Dao
interface SignatureDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(signature: SignatureEntity): Long

    @Update
    suspend fun update(signature: SignatureEntity): Int

    @Delete
    suspend fun delete(signature: SignatureEntity): Int

    @Query("DELETE FROM signatures WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("SELECT * FROM signatures WHERE id = :id")
    suspend fun getById(id: Long): SignatureEntity?

    @Query("SELECT * FROM signatures WHERE id = :id")
    fun observeById(id: Long): Flow<SignatureEntity?>

    /** 按创建时间倒序（最新签名在前）。 */
    @Query("SELECT * FROM signatures ORDER BY createdAt DESC, id DESC")
    suspend fun getAll(): List<SignatureEntity>

    @Query("SELECT * FROM signatures ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<SignatureEntity>>

    @Query("UPDATE signatures SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String): Int

    @Query("SELECT COUNT(*) FROM signatures WHERE imagePath = :path")
    suspend fun countByImagePath(path: String): Int
}
