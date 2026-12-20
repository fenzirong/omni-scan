package com.omniscan.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

/**
 * OmniScan 本地 Room 数据库。
 *
 * - 版本：`version = 1`，`exportSchema = false`（不导出 schema JSON）；
 * - 表：`folders`、`documents`、`pages`、`signatures`，关系与外键见 [Entities.kt]；
 * - 类型转换：仅 [Converters]（`FilterType` 枚举 <-> TEXT）；
 * - 访问：通过 [getInstance] 获取进程级单例，线程安全（双重检查锁）。
 *
 * 注意：这里刻意不使用 `fallbackToDestructiveMigration()`。升级数据库版本时必须提供
 * 显式 `Migration`，否则会抛 `IllegalStateException`，以避免静默清空用户的扫描件。
 */
@Database(
    entities = [
        FolderEntity::class,
        DocumentEntity::class,
        PageEntity::class,
        SignatureEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class OmniScanDatabase : RoomDatabase() {

    abstract fun folderDao(): FolderDao

    abstract fun documentDao(): DocumentDao

    abstract fun pageDao(): PageDao

    abstract fun signatureDao(): SignatureDao

    companion object {
        const val DATABASE_NAME = "omniscan.db"

        @Volatile
        private var instance: OmniScanDatabase? = null

        private val instanceLock = Any()

        /**
         * 获取（必要时创建）进程级数据库单例。
         *
         * 传入的 [Context] 会被转为 `applicationContext`，不会泄漏 Activity。
         */
        fun getInstance(context: Context): OmniScanDatabase {
            instance?.let { return it }
            return synchronized(instanceLock) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    OmniScanDatabase::class.java,
                    DATABASE_NAME,
                )
                    .build()
                    .also { instance = it }
            }
        }
    }
}
