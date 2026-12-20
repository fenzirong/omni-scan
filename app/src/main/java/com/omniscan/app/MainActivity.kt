package com.omniscan.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.omniscan.app.ui.navigation.OmniScanNavGraph
import com.omniscan.app.ui.theme.OmniScanTheme

/**
 * Single-activity host for OmniScan.
 *
 * The manifest exposes it to the launcher, the "scan to PDF" action and share
 * intents. Incoming intents are kept as Compose state so both cold starts and
 * `singleTop` redeliveries reach the navigation graph exactly once.
 */
class MainActivity : ComponentActivity() {

    private val incomingIntentState = mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incomingIntentState.value = if (savedInstanceState?.getBoolean(KEY_INTENT_CONSUMED) == true) {
            null
        } else {
            intent
        }
        enableEdgeToEdge()

        val container = (application as OmniScanApp).container

        setContent {
            OmniScanTheme {
                OmniScanNavGraph(
                    container = container,
                    incomingIntent = incomingIntentState.value,
                    onIncomingIntentConsumed = { incomingIntentState.value = null },
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_INTENT_CONSUMED, incomingIntentState.value == null)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingIntentState.value = intent
    }

    private companion object {
        const val KEY_INTENT_CONSUMED = "omniscan_incoming_intent_consumed"
    }
}
