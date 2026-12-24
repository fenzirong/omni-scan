package com.omniscan.app

import android.content.Context
import com.omniscan.app.data.db.OmniScanDatabase
import com.omniscan.app.data.prefs.AppSettingsManager
import com.omniscan.app.data.repository.ScanRepository
import com.omniscan.app.data.storage.FileStorageManager
import com.omniscan.app.engine.ocr.BarcodeEngine
import com.omniscan.app.engine.ocr.OcrEngine
import com.omniscan.app.engine.pdf.PdfAdvancedEngine
import com.omniscan.app.engine.pdf.PdfEngine

/**
 * 进程级依赖容器。
 *
 * 所有依赖均为懒加载：只有首次真正使用时才创建数据库、仓库或识别引擎。
 * [storage]、[database]、[repository] 以及各引擎都应在应用进程内复用，
 * 不应由 Composable 重复构造。
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    val storage: FileStorageManager by lazy { FileStorageManager(appContext) }

    val database: OmniScanDatabase by lazy { OmniScanDatabase.getInstance(appContext) }

    val repository: ScanRepository by lazy { ScanRepository(database, storage) }

    val ocrEngine: OcrEngine by lazy { OcrEngine() }

    val barcodeEngine: BarcodeEngine by lazy { BarcodeEngine() }

    val pdfEngine: PdfEngine by lazy { PdfEngine(appContext) }

    val pdfAdvancedEngine: PdfAdvancedEngine by lazy { PdfAdvancedEngine(appContext) }

    val settingsManager: AppSettingsManager by lazy { AppSettingsManager(appContext) }
}
