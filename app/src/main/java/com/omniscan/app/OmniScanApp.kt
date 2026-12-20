package com.omniscan.app

import android.app.Application
import android.util.Log
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import org.opencv.android.OpenCVLoader

/**
 * Application entry point.
 *
 * Initializes native/PDF resources before any screen runs, then creates the
 * process-wide [AppContainer]. OpenCV loading is best-effort: the image
 * pipeline has a Canvas/ColorMatrix fallback, so a missing native library
 * must never prevent the app from starting.
 */
class OmniScanApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()

        try {
            OpenCVLoader.initLocal()
        } catch (t: Throwable) {
            Log.w(TAG, "OpenCV native library unavailable; using fallback image pipeline", t)
        }

        // Makes PDFBox's bundled fonts and resources available on Android.
        PDFBoxResourceLoader.init(applicationContext)

        container = AppContainer(applicationContext)
    }

    private companion object {
        const val TAG = "OmniScanApp"
    }
}
