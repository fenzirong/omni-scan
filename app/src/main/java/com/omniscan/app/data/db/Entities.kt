package com.omniscan.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import androidx.room.TypeConverter
import com.google.gson.Gson
import com.omniscan.app.data.model.CornerPoints
import com.omniscan.app.data.model.FilterType
import com.omniscan.app.data.model.Folder
import com.omniscan.app.data.model.ScanDocument
import com.omniscan.app.data.model.ScanPage
import com.omniscan.app.data.model.SignatureItem

// ---------------------------------------------------------------------------
// JSON helpers
// ---------------------------------------------------------------------------

/** Shared Gson instance used for the JSON columns persisted by Room. */
internal val dbGson: Gson = Gson()

/** Serializes [CornerPoints] into the JSON blob stored in `pages.cornersJson`. */
fun cornerPointsToJson(corners: CornerPoints): String = dbGson.toJson(corners)

/**
 * Parses `pages.cornersJson` back into [CornerPoints].
 *
 * Any corrupt, empty or incomplete payload falls back to [CornerPoints.FULL]
 * so that a bad row can never crash the editor or an export.
 */
fun cornerPointsFromJson(json: String?): CornerPoints {
    if (json.isNullOrBlank()) return CornerPoints.FULL
    return try {
        val parsed = dbGson.fromJson(json, CornerPoints::class.java)
        if (parsed == null ||
            parsed.topLeft == null ||
            parsed.topRight == null ||
            parsed.bottomRight == null ||
            parsed.bottomLeft == null
        ) {
            CornerPoints.FULL
        } else {
            parsed
        }
    } catch (e: Exception) {
        CornerPoints.FULL
    }
}

// ---------------------------------------------------------------------------
// Type converters
// ---------------------------------------------------------------------------

/** Room converters for the domain enums that are persisted as TEXT. */
class Converters {

    @TypeConverter
    fun fromFilterType(value: FilterType): String = value.name

    @TypeConverter
    fun toFilterType(value: String): FilterType = try {
        FilterType.valueOf(value)
    } catch (e: IllegalArgumentException) {
        FilterType.MAGIC_COLOR
    }
}

// ---------------------------------------------------------------------------
// Entities
// ---------------------------------------------------------------------------

@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val colorHex: Long = 0xFF1A73E8,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "documents",
    foreignKeys = [
        ForeignKey(
            entity = FolderEntity::class,
            parentColumns = ["id"],
            childColumns = ["folderId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index(value = ["folderId"])],
)
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val folderId: Long? = null,
    val coverImagePath: String? = null,
    val pageCount: Int = 0,
    val tags: String = "",
    val isPinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "pages",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["documentId"])],
)
data class PageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val documentId: Long,
    val pageIndex: Int,
    val originalImagePath: String,
    val processedImagePath: String,
    val filterType: FilterType = FilterType.MAGIC_COLOR,
    val rotationDeg: Int = 0,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val cornersJson: String = cornerPointsToJson(CornerPoints.FULL),
    val ocrText: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "signatures")
data class SignatureEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val imagePath: String,
    val createdAt: Long = System.currentTimeMillis(),
)

// ---------------------------------------------------------------------------
// Relation / projection POJOs
// ---------------------------------------------------------------------------

/** A document together with all of its pages (unordered; sort by pageIndex). */
data class DocumentWithPages(
    @Embedded val document: DocumentEntity,
    @Relation(parentColumn = "id", entityColumn = "documentId")
    val pages: List<PageEntity>,
)

/** A folder together with the number of documents assigned to it. */
data class FolderWithCount(
    @Embedded val folder: FolderEntity,
    @ColumnInfo(name = "documentCount") val documentCount: Int,
)

// ---------------------------------------------------------------------------
// Entity <-> domain mapping
// ---------------------------------------------------------------------------

fun FolderEntity.toDomain(documentCount: Int = 0): Folder = Folder(
    id = id,
    name = name,
    colorHex = colorHex,
    createdAt = createdAt,
    documentCount = documentCount,
)

fun FolderWithCount.toDomain(): Folder = folder.toDomain(documentCount)

fun PageEntity.toDomain(): ScanPage = ScanPage(
    id = id,
    documentId = documentId,
    pageIndex = pageIndex,
    originalImagePath = originalImagePath,
    processedImagePath = processedImagePath,
    filterType = filterType,
    rotationDeg = rotationDeg,
    brightness = brightness,
    contrast = contrast,
    corners = cornerPointsFromJson(cornersJson),
    ocrText = ocrText,
    createdAt = createdAt,
)

fun ScanPage.toEntity(): PageEntity = PageEntity(
    id = id,
    documentId = documentId,
    pageIndex = pageIndex,
    originalImagePath = originalImagePath,
    processedImagePath = processedImagePath,
    filterType = filterType,
    rotationDeg = rotationDeg,
    brightness = brightness,
    contrast = contrast,
    cornersJson = cornerPointsToJson(corners),
    ocrText = ocrText,
    createdAt = createdAt,
)

fun DocumentEntity.toDomain(pages: List<ScanPage> = emptyList()): ScanDocument = ScanDocument(
    id = id,
    title = title,
    folderId = folderId,
    coverImagePath = coverImagePath,
    pageCount = pageCount,
    tags = tags,
    isPinned = isPinned,
    createdAt = createdAt,
    updatedAt = updatedAt,
    pages = pages,
)

/** Maps a document + its related pages, ordered by `pageIndex` then `id`. */
fun DocumentWithPages.toDomain(): ScanDocument {
    val orderedPages = pages
        .sortedWith(compareBy<PageEntity> { it.pageIndex }.thenBy { it.id })
        .map { it.toDomain() }
    return document.toDomain(orderedPages)
}

fun SignatureEntity.toDomain(): SignatureItem = SignatureItem(
    id = id,
    name = name,
    imagePath = imagePath,
    createdAt = createdAt,
)
